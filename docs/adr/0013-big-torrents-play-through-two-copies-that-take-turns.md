# Big torrents play through two copies that take turns

_Superseded by ADR 0014. This was never built._

A torrent bigger than the room on the box can't play today (ADR 0012): libtorrent has no call to drop a verified piece, so the chosen file has to fit under `TorrentEngineConfig.pieceCacheCapBytes` (4 GiB) and the free space less `keepFreeBytes` (`TorrentCache.room()`). On the Stick, with about 3 GB free, that rules out most 1080p films and nearly every 4K one. The 4 GiB cap rules out most 4K films even on a box with plenty of room.

We hold only a **window** of the file, and we hold it in **two copies of the torrent that take turns**, each in a libtorrent session of its own. One copy fetches the stretch being watched. A few minutes before playback reaches the end of that stretch, the other copy starts empty and fetches from there on. Reads move over to it at the switch point, and the first copy is deleted with its file once playback is far enough past. libtorrent never has to forget a piece: each copy only ever holds pieces really on disk. Everything is done from Kotlin with jlibtorrent 2.1.2.1 as it ships, and nothing outside `LibtorrentEngine` changes (ADR 0012's promise holds).

A **copy** here is one libtorrent torrent of the chosen file in one session. It's not a Version (`GLOSSARY.md`): both copies are the same file of the same stream.

_Contradicts ADR 0012's "one session per torrent"_: a torrent that doesn't fit runs in two sessions for as long as it plays, because one session can't hold the same torrent twice. A torrent that fits keeps to one. This was decided in #686 and measured there on the Stick, with a throwaway prototype (branch `prototype/686-torrent-window`). Until a build ticket lands, ADR 0012 stands and the whole file has to fit.

## What jlibtorrent 2.1.2.1 can and can't do

These facts come from reading the AAR's bindings (`javap`), jlibtorrent's SWIG sources at `release/2.1.2.1`, and libtorrent at the commit it pins (`2fdc8769`, RC_2_1).

- **No custom storage from Java.** libtorrent 2's `disk_interface` (`session_params::disk_io_constructor`) is `%ignore`d by the bindings. Java can only pick one of the four built-in backends: posix, pread (2.1's default), mmap, or default. SWIG directors exist only for alert listeners, plugins and `posix_wrapper`. `posix_wrapper` lets Java override `open`, `stat`, `mkdir`, `rename` and `remove`, but not reads or writes.
- **No way to make libtorrent forget a verified piece.** There's no `clear_piece` or `remap_files` on a torrent handle. `disk_interface::async_clear_piece` only tidies up after a hash failure. Setting a piece's priority to 0 doesn't drop a piece libtorrent already has.
- **libtorrent never hashes what it reads back.** Bytes freed under a running torrent read back as zeros. libtorrent would send those zeros to peers as good data, and `read` would hand them to the player.
- **`force_recheck` is a full stop.** It disconnects every peer, stops announcing, forgets every piece and hashes the whole file again.
- **One session holds a torrent once.** Adding an info hash the session already has is refused as a duplicate, so two copies need two sessions. A second session can't share the first one's listen port; it listens on any free one.
- **`TorrentHandle.torrentFile()` isn't a copy.** It wraps `torrent_file_ptr()`, a pointer into the torrent. Once that torrent is removed, adding from it fails with "torrent has no metadata"; take a copy (`torrent_info(info.swig())`) first.
- **`fallocate(PUNCH_HOLE)` would work on the Stick but isn't needed.** It's not in `android.system.Os`, so it needs JNI. The Stick runs kernel 4.4.162+ with `/data` on ext4, which supports it. The two copies never free part of a file, so nothing has to be punched.

## Approaches weighed

| Approach | From Kotlin? | Why not |
|---|---|---|
| **Our own storage**: a fixed ring behind `disk_interface`, as Elementum (an open-source libtorrent streamer) keeps pieces in memory | No: needs a fork of jlibtorrent's native build and C++ against libtorrent's private piece picker | The fork ADR 0012 chose jlibtorrent to avoid. |
| **Punching holes under a running torrent** | Through JNI | Punched pieces are still claimed (above). `force_recheck` fixes that by dropping every peer each time. |
| **Copying the window and re-adding** | Yes | Built and measured first (below). Works, but each re-add stopped the download for 25–40 s. |
| **Two copies taking turns (chosen)** | Yes | Below. |

Beyond Elementum's in-memory storage, we didn't look at how other streamers do it.

### Why not copying the window and re-adding

The first prototype held one copy. When its file outgrew the room, it copied the pieces around the play position into a fresh sparse file, removed the torrent and added it back with `have_pieces` naming the copied pieces. On the Stick that worked through 10 re-adds in 36 minutes, but each one cost:

- 11–33 s copying 250–455 MiB (14–21 MB/s), with every piece that arrived meanwhile thrown away;
- under 1 s removing and adding back;
- 11–24 s before the first new piece, while peers reconnected (from 15–39 down to 9–16).

25–40 s with nothing arriving, on a line that only just kept up with the film, meant a pause at every re-add. Copying also wrote a window of flash each time.

## How the two copies work

1. **One copy, at first.** A torrent that fits plays as today, whole, in one session. One that doesn't fit plays the same way at first, and a second session is started straight away, so its DHT has warmed up by the first switch.
2. **Fetch only inside the window.** As the play position moves, each copy is given priority 0 for every piece outside its part of `aheadBytes` from the play position (`prioritizePieces`). Otherwise sequential download races to the end and fills the disk. Deadlines go on the pieces just ahead, on whichever copy fetches each.
3. **Start the next copy.** Once playback is `stepBytes` into the current copy, the next one is added to the other session, empty, at a switch point `aheadBytes` past the play position: the far edge of the window. It gets the current copy's peers and the add-on's trackers. The current copy now fetches only up to the switch point, the new one only from it. Until the window reaches the new copy's stretch, it fetches only its first two pieces, enough to have peers without taking the line from the copy being watched.
4. **Hand the peers over.** When the current copy holds every piece from the play position to the switch point, it's paused, and its peers are connected to the new copy, which asks the trackers and DHT again. Left running, it kept them, and peers that refuse a second connection from the same address left the new copy with a handful. Reads still come straight from the paused copy's file.
5. **Switch.** Reads before the switch point come from the old copy's file and reads from it on from the new one's. Nothing is copied.
6. **Delete the old copy** with its file once playback is `backBytes` past the switch point. Its session is then free for the copy after next.

## The questions in #686

- **Which approach jlibtorrent can do, armeabi-v7a at API 26+:** two copies taking turns, or copying and re-adding. Anything finer needs a native fork.
- **Skipping back into a freed part:** up to `backBytes` before the switch is still in the old copy's file. A paused copy resumes to fetch a piece it doesn't have. A piece from before the oldest copy's stretch is fetched again by that copy, and `read` waits as it does after any seek. The waiting screen needs to say it's fetching again: `TorrentStatus.Ready` gains a flag for "fetching again what you've already watched", shown as a sentence of its own beside the peer count. Wording to be settled in the build ticket. The prototype handles all of this, but no skip back was tried on the Stick.
- **How much room to keep:** around a switch, the old copy holds its stretch (about `stepBytes + aheadBytes`) and the new one up to `backBytes + aheadBytes`, plus libtorrent's in-flight pieces and `keepFreeBytes`. The prototype used `aheadBytes` and `backBytes` of 256 MiB and `stepBytes` of 320 MiB, and peaked at about 1 GiB in the torrent folder. In the build, `stepBytes` should come from the room (as big as fits), so a roomy box switches rarely. With these numbers the least that plays at all is about 1.06 GiB of `room()`, which is about 1.6 GiB of free space once `keepFreeBytes` is added. That's worked out from the window sizes, not measured: the prototype's own gate (`windowNeedBytes`) was sized for copying the window. Byte sizes, not minutes, because the engine doesn't know the duration. Provisional like the rest of `TorrentEngineConfig`.
- **The picker and `NOT_ENOUGH_SPACE`:** file size no longer decides whether a torrent plays; free space does. `roomFor(size)` becomes true for any size once the room covers the window, and below that nothing can play. The picker line stops counting torrents too big for the device. When there's room for no torrent at all, it says "This device needs %s free to play torrents." `NOT_ENOUGH_SPACE` then means the box is too full for any torrent, with a new sentence in `PlaybackErrors`, `docs/ERRORS.md` and the 30 translations.
- **The 4 GiB cap:** it stops being the biggest file that can play. It becomes the line between playing the whole file in one copy and playing through two. Keep it, measured on the Stick as planned (docs/PERFORMANCE.md, "Torrent engine").
- **Seeding while playing:** still worth it, capped as now. Each copy seeds only what's in its file; a paused copy seeds nothing.

## Measured on the Stick

Fire TV Stick (AFTSS, Fire OS 7, 1 GB), about 2.5 GB room, 1080p films of 7.7–8.6 GB. The readings are the prototype's own log lines (`adb logcat`, tag `TorrentWindow`): every switch, each copy's first piece and peers, disk use every 10 s, and every read that waited half a second or more. `tools/perf/stick_baseline.py` wasn't used: a read that waited is where the player would have stalled.

- **A healthy swarm (25–35 peers), with the handover:** 20 minutes and two switches without a single read waiting once the film had started. That run reached about 1.4 GB of the film, short of the 2.4 GB room, so it didn't get past where a whole file would have run out. Each new copy had its first piece 22–34 s after being added, 27–29 pieces before playback reached it. Its peers went from 6–8 to 21–23 within 10 s of the handover, then 31–35.
- **A weak swarm (7–12 peers), before the handover existed:** the whole 8.6 GB film played to the end, well past the room, through 14 switches, every new copy ready before playback reached it (first piece after 7–68 s). But the line couldn't keep up all evening, before the first switch too: reads waited 665 times, 3.4 hours in all, so the film took four hours. Each new copy stayed on 1–6 peers. That run is what led to step 4.
- **Copying and re-adding** also played past the room, through 10 re-adds (above).
- **Not yet tried:** a weak swarm with the handover in, a skip back past what the old copy holds, and the memory of the second session.

## Costs

- **Code:** about 300–400 lines in `LibtorrentEngine` and `RunningTorrent` (the copies and their stretches, priorities across them, the handover, the switch; the throwaway prototype took about 420), plus a pure-Kotlin plan to test without the library: when to start a copy, where to switch, what to delete. `TorrentEngine` is unchanged apart from the new `Ready` flag. `TorrentCache.roomFor` changes meaning.
- **Memory:** a second libtorrent session, with its own DHT and sockets. Not measured by the prototype; the build ticket measures it with #669's readings, and the second session is only made for a torrent that doesn't fit.
- **Disk:** two copies around a switch, as above. No copying, so no extra flash writes.

## What it gives up

- **The line is shared around a switch.** Both copies fetch at once, and the new one starts with few peers. On a line barely faster than the film, that overlap is when a pause is likeliest, and it's the case the Stick hasn't been tested in with the handover.
- **Peers that refuse a second connection** from the same address don't reach the new copy until the old one is paused.
- **Skipping back costs a download** past what the old copy still holds.
- **Two listening sessions** for the length of a big torrent.
