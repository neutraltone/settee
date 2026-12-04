# Torrents play through anacrolix, which can forget the parts already watched

A torrent bigger than the free space on the box can't play in the engine Settee ships today (ADR 0012). ADR 0013 planned to fix that with two libtorrent copies that take turns. We will instead use **anacrolix/torrent** (Go, MPL-2.0, v1.64.0 when measured), because it can delete a piece that has been watched and fetch it again if the viewer skips back. One torrent and one set of peers then last for the whole film.

This **replaces ADR 0012's choice of library and all of ADR 0013**. ADR 0012's other decisions stay: the `TorrentEngine` interface, Android 8.0 and up, ARM only, compressed native libraries, and nothing running between plays. Until #713, the app still ships libtorrent as well, which only a test build can switch to.

## How it works

- **Our own storage.** Each piece is a file. Settee keeps a window around the play position: 256 MiB ahead and 128 MiB behind (256 when measured). A film that fits is kept whole, and fetched to the end.
- **Deleted only when over the space needed.** That space is 256 + 128 MiB plus `max(64 MiB, 2 × end + 2 × pieceLength)`, where `end = max(pieceLength, 8 MiB)`: 448 MiB for pieces up to 16 MiB. Over it, parts of pieces outside the window that have had no write for a minute go first, then complete pieces outside it, farthest first, until it's back under. Deleting sooner made the player's index reads fetch the same pieces twice. The file's first and last `end` are never deleted.
- **Seeders that hang up are dialled again.** One that has been told of every piece drops us, and nothing tells it which have been deleted since. So while a deleted piece is being fetched again, peers that left are tried again every 5 seconds.
- **A whole piece is deleted only once anacrolix has finished with it.** Our storage marks a piece whole a moment before anacrolix does. Deleted in between, anacrolix would believe it still has it.
- **A deleted part never reads as zeros.** anacrolix still counts its chunks as fetched, so once the rest came the hash would fail and ban the peers. Our storage reports an error for a missing chunk instead, and anacrolix fetches the piece afresh with nobody banned.
- **Three levels of priority.** The next 16 MiB is fetched first (anacrolix's readahead priority), then the rest of the window (high). In a film that fits, the rest of the film comes last (normal), so once it has arrived, skipping back never waits. Nothing outside the window is fetched for a bigger film.
- **No uploading** (`NoUpload`). anacrolix disconnects a peer that asks for a deleted piece, so Settee doesn't offer any.
- **In the app's own process.** gomobile builds the Go code into an AAR, which a new `TorrentEngine` calls. There's no local web server.

## Measured on the Stick

Fire TV Stick (AFTSS, Fire OS 7, 1 GB), 2–3 December 2026. The film was 2,801 MiB and the room about 2.4 GiB. #701 set four limits before any testing:

| #701's limit | Result | Met? |
|---|---|---|
| A file bigger than the room plays to the end | The 2 h film did: 1,113 pieces deleted, 576 MiB held at most, no crash | Yes |
| Waits no longer than the two copies in a weak swarm | 1,033 s on average, against 1,068 s | Yes, but a tie |
| Within 50 MB of one libtorrent session's memory | 8 and 18 MB more | Yes |
| Adds at most 11 MiB to the APK | Native libraries 9.6 MiB compressed (libtorrent's are 11.0); dex growth not measured | Yes |

Waits in the slow-connection runs, two each:

| Engine | Runs | Average |
|---|---|---:|
| Two copies | 978 s, 1,158 s | 1,068 s |
| anacrolix | 1,082 s, 984 s | 1,033 s |
| anacrolix, next pieces only | 560 s, 643 s | 602 s |

The first pair alone missed the second limit by 11%, so we repeated it. Before that repeat we decided to compare averages and call anything within 10% a tie. Since it's a tie, waiting isn't why we chose anacrolix. We chose it for one set of peers, a window of 576 MiB instead of 1,088 MiB, and less code to keep two sessions in step.

**"Next pieces only"** leaves out the normal-priority band. It waited 44% less, but on the whole film it waited 2,996 s against 53 s, the picture froze for about three minutes, and its memory was up to 46 MB over. The Wi-Fi may have caused some of that. So the band stays, and its size is worth tuning.

## What the tests don't show

- **No real swarm.** One seeder on a Mac, over weak Wi-Fi, stood in for both swarms. #701 asked for about 10 peers and 25–35.
- **What not uploading costs.** Other peers may slow down or drop someone who never uploads. One seeder can't show that.
- **Frozen picture.** Waiting means a read waited for data. The player's buffer hides some of it, and freezing wasn't measured in the slow runs.
- **One invalid run.** Settee's 15-second first-picture limit spoiled one test; it isn't counted.

#698 must try both swarm sizes on the Stick before release. If not uploading costs too much there, reopen this decision.

## Costs

- **Build tools.** Building the AAR needs Go, gomobile and the Android NDK. GitHub builds it once per change to `torrentlib/` and attaches it to a pre-release. The app's build downloads it and checks its SHA-256 (#711, `docs/RELEASING.md`), so nobody else needs those tools.
- **Our own bindings.** There's no maintained Java API for anacrolix, which is why ADR 0012 rejected it. Settee now maintains a small Go wrapper (about 700 lines in the spike).
- **Build flags.** `-checklinkname=0` is needed to link. `nosqlite,nowebtorrent,noboltdb` keeps the size under the limit; without the last two it was 13.0 MiB. `purego_utp` is needed too: without it the library needs a C++ library the APK doesn't carry, and fails to load.
- **32-bit is lightly tested upstream.** anacrolix's CI only compiles it. The Stick is 32-bit, and played a whole film twice without crashing.
- **libtorrent's piece deadlines go.** anacrolix uses priorities instead.
- **Partly fetched pieces** weren't deleted in the spike. #698 deletes old ones outside the window. If one is wanted again, some of it is fetched twice: anacrolix still counts the deleted blocks as here, so it fetches only the others, finds the hole when it checks the piece, and fetches all of it again. anacrolix has no safe public call that makes it forget a piece's blocks.

## Consequences

- jlibtorrent is removed once anacrolix does everything it did, including torrents that fit.
- Free space, not file size, decides whether a torrent plays (#698).
- The throwaway code is on `prototype/701-anacrolix`. It has no tests, so #698 doesn't copy it as it stands.
