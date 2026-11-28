# Big torrents play through a window, re-added from the play position

**Accepted (#686).** Feasibility and the window sizes still wait on the prototype on the Stick; until a build ticket lands, ADR 0012 stands and the whole file has to fit.

A torrent bigger than the room on the box can't play today (ADR 0012): libtorrent has no call to drop a verified piece, so the chosen file has to fit under `TorrentEngineConfig.pieceCacheCapBytes` (4 GiB) and the free space less `keepFreeBytes` (`TorrentCache.room()`). On the Stick, with about 3 GB free, that rules out most 1080p films and nearly every 4K one. The 4 GiB cap rules out most 4K films even on a box with plenty of room.

We hold only a **window** of the file: up to `backBytes` behind the play position and `aheadBytes` in front of it. When the file on disk outgrows that, the engine removes the torrent from its session and adds it again. Before adding it back, it moves the window into a fresh sparse file and claims only the pieces in it (`add_torrent_params.have_pieces`). libtorrent's view of what it has always matches what's on disk. Everything is done from Kotlin with jlibtorrent 2.1.2.1 as it ships, and nothing outside `LibtorrentEngine` changes (ADR 0012's promise holds).

## What jlibtorrent 2.1.2.1 can and can't do

These facts come from reading the AAR's bindings (`javap`), jlibtorrent's SWIG sources at `release/2.1.2.1`, and libtorrent at the commit it pins (`2fdc8769`, RC_2_1).

- **No custom storage from Java.** libtorrent 2's `disk_interface` (`session_params::disk_io_constructor`) is `%ignore`d by the bindings. Java can only pick one of the four built-in backends: posix, pread (2.1's default), mmap, or default. SWIG directors exist only for alert listeners, plugins and `posix_wrapper`. `posix_wrapper` lets Java override `open`, `stat`, `mkdir`, `rename` and `remove`, but not reads or writes.
- **No way to make libtorrent forget a verified piece.** There's no `clear_piece` or `remap_files` on a torrent handle. `disk_interface::async_clear_piece` only tidies up after a hash failure. Setting a piece's priority to 0 doesn't drop a piece libtorrent already has. The internal `piece_picker::we_dont_have` is reached only on hash failure and resume.
- **libtorrent never hashes what it reads back.** Bytes freed under a running torrent read back as zeros. libtorrent would send those zeros to peers as good data, and `read` would hand them to the player.
- **`force_recheck` is a full stop.** It disconnects every peer, stops announcing, forgets every piece and hashes the whole file again.
- **Resume data is trusted.** Adding a torrent whose `have_pieces` lists only some pieces hashes nothing. libtorrent only checks that the files holding those pieces exist. A file shorter than full size fails that check only when every piece is claimed, or in seed mode. `have_pieces`, `verified_pieces`, `unfinished_pieces` and `peers` can all be set from Java.
- **`fallocate(PUNCH_HOLE)` isn't in `android.system.Os`.** Only `posix_fallocate` is there, with no mode flags, so punching holes needs JNI. Kernels older than 4.1 turned off ext4 hole punching (CVE-2015-8839). Not yet checked: the Stick's kernel version and `/data` filesystem. Settee's torrent cache is under `cacheDir`, on `/data` itself rather than behind sdcardfs.
- **libtorrent can send BEP 54 dont-haves (`lt_donthave`), but only after a failed read.** It never sends one for a piece dropped on purpose.

## Approaches weighed

| Approach | From Kotlin? | What it costs | Why not |
|---|---|---|---|
| **Our own storage**: a fixed ring behind `disk_interface`, or Elementum-style memory storage | No. Needs a fork of jlibtorrent's native build (NDK, Boost, OpenSSL, both ABIs) and C++ against libtorrent's private piece picker to forget pieces | A maintained native fork | The finest-grained result, but it's the fork ADR 0012 chose jlibtorrent to avoid. Peers wouldn't be told about dropped pieces either. |
| **Punching holes under a running torrent** | Through a small JNI helper | An NDK step in the build | libtorrent still claims the punched pieces: it serves zeros to peers, and a skip back reads zeros. Following it with `force_recheck` makes it correct but drops every peer and rehashes the file each time. |
| **Truncating, or upload mode plus a failing read** | Yes | Little | It works against libtorrent's error handling: a failed `read_piece` pauses the torrent with an error. Skipping back still believes the piece is there. |
| **Re-adding from the play position (proposed)** | Yes | One remove and add per window, and copying the window | Below. |

## How the proposed window works

1. **Fetch only inside the window.** As the play position moves, pieces after `aheadBytes` get priority 0 (`prioritizePieces`). Otherwise sequential download races to the end on a fast line and fills the disk with data that can't be dropped. Deadlines inside the window stay as they are now (`raise`).
2. **Re-add when the file outgrows the window.** When the bytes held (`have_pieces` × piece length) reach `room − windowBytes`, the engine first saves the peers it's connected to (`get_peer_info`). It then copies the whole pieces from `position − backBytes` up to what has arrived into a new file at the same offsets: `RandomAccessFile.seek` past the end makes a sparse file on ext4 and f2fs. Next it removes the torrent, keeping the session so the DHT stays warm, and deletes the old file. Finally it adds the torrent back with `have_pieces` set to the copied pieces, `peers` set to the saved ones, and the chosen file renamed to the new path. The copy runs while the torrent still plays, and reads keep coming from the old file until it's swapped, so the player only stops if the re-add takes longer than its buffer.
3. **A file that fits plays as today.** A torrent no bigger than `room()` never re-adds, keeps the whole file and seeds as now.

With hole punching (JNI) there'd be nothing to copy, and peak disk use would be one window instead of two. Re-adding is still needed either way, so that libtorrent forgets the freed pieces. That makes punching an optimisation to measure for, not a different design. We start without it.

## The questions in #686

- **Which approach jlibtorrent can do, armeabi-v7a at API 26+:** only re-adding, and anything built on it. Everything finer needs a native fork.
- **Skipping back into a freed part:** those pieces aren't claimed, so `read` waits for them as it does after any seek, and they're fetched again. Pieces from there up to the old window count against the same window, so a skip back far enough triggers a re-add of its own. The waiting screen needs to say so: `TorrentStatus.Ready` gains a flag for "fetching again what you've already watched". The player shows it as a sentence of its own on the waiting screen, beside the peer count. Wording to be settled in the build ticket.
- **How much room to keep:** `aheadBytes` and `backBytes` start at 256 MiB each, provisional like the rest of `TorrentEngineConfig`. At 1080p (about 8 Mbit/s) that's about four minutes each way; at 4K (25 Mbit/s), about 85 seconds. `windowBytes = aheadBytes + backBytes`. During a re-add the old file and the copied window are both on disk, so a windowed torrent needs `2 × windowBytes` plus libtorrent's in-flight pieces (a few piece lengths, at most 16 MiB pieces) plus `keepFreeBytes`. That's about 1.6 GiB with today's numbers. Window sizes in bytes, not minutes, because the engine doesn't know the duration. Tune them on the Stick against the measured re-add gap.
- **The picker and `NOT_ENOUGH_SPACE`:** with the window, file size no longer decides whether a torrent plays; free space does. `roomFor(size)` becomes true for any size once `room() ≥ 2 × windowBytes + margin`, and below that nothing can play. So the picker line stops counting torrents too big for the device. When there's room for no torrent at all, it says "This device needs %s free to play torrents." `NOT_ENOUGH_SPACE` then means the box is too full for any torrent, with a new sentence in `PlaybackErrors`, `docs/ERRORS.md` and the 30 translations.
- **The 4 GiB cap:** it stops being the biggest file that can play. It becomes the most a torrent may hold on disk at once: the line between playing the whole file and playing through a window. Keep it, measured on the Stick as planned (docs/PERFORMANCE.md, "Torrent engine").
- **Seeding while playing:** still worth it, capped as now. After each re-add libtorrent claims only pieces really on disk, so it never serves freed bytes. Peers see a reconnect with a smaller bitfield, which the protocol already handles.

## Costs

- **Code:** about 200–300 lines in `LibtorrentEngine` and `RunningTorrent` (window priorities, the re-add, saving peers, the copy), plus a pure-Kotlin window plan to test without the library: what to keep, when to re-add. `TorrentEngine` is unchanged apart from the new `Ready` flag. `TorrentCache.roomFor` changes meaning.
- **Memory:** negligible. A bitfield and a peer list per re-add; the copy streams through one buffer.
- **Disk:** two windows at the peak of a re-add. The copy is up to `windowBytes` of flash writes each time, on a 1080p film about once every `room − windowBytes` of playback. With the Stick's ~2.8 GB that's roughly every 40 minutes at 1080p and every 15 minutes at 4K.

## What it gives up

- **A gap at each re-add.** Peers are reconnected from the saved list, and trackers and DHT are announced to again. #670 saw slow re-announces on replay, but that was a new session each time; this keeps the session. The gap is the number the prototype has to measure. If it's longer than the read-ahead, playback pauses briefly at each re-add.
- **Skipping back costs a download.** Anything more than `backBytes` behind the play position is fetched again.
- **Flash wear** from copying the window, up to `windowBytes` per re-add.

## The prototype (owner, on the Stick)

A throwaway build with steps 1 and 2 hard-wired, playing a well-shared 1080p film bigger than the Stick's free space. Readings: `adb shell df /data` before and during; the re-add gap (log timestamps from remove to the first piece after re-adding) and whether the player stalled (`tools/perf/stick_baseline.py`); how long a 512 MiB window copy takes; and, read-only, `uname -r` and `mount` for `/data` to settle whether hole punching is an option. If the gap or the copy is too long, try punching holes with a JNI helper before calling it not feasible.
