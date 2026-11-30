# Streaming a torrent bigger than the device's free space

Research notes, 2026-11-30. Question: how do apps that play torrents as video let a viewer watch a whole
film on a device that can't hold the whole torrent?

Every claim links to the code or document it comes from. Code links are pinned to the commit that was
read. Where something couldn't be traced to a primary source, the notes say so. This page describes how
these projects work. No code from them has been copied into Settee (clean-room rule).

## Short answer

As a rule, **most of them don't solve it.** The Node engines (torrent-stream/peerflix, WebTorrent and so
the legacy Popcorn Time) and Stremio's server write the selected file to disk and keep it until the
torrent is removed. Their limits are on how much they *keep afterwards*, not on how much space one title
needs while it plays. Stremio's own help article says that when a video is bigger than the cache setting,
the server "has to allocate enough storage"
([Stremio help](https://stremio.zendesk.com/hc/en-us/articles/360000281632-Why-is-Stremio-taking-disk-space)).

The apps that **do** solve it (**TorrServer** and **Elementum's memory mode**) all use the same design:

1. **Bounded piece storage.** Swap the torrent library's storage backend for one with a fixed budget
   (TorrServer: 64 MB per torrent by default; Elementum: by default 8% of RAM, capped at 400 MB when sized
   automatically). Pieces live in RAM buffers, or in one small file per piece.
2. **A window around the playhead.** Only pieces inside a window around each active reader are wanted,
   mostly ahead of the playhead (TorrServer: 95% ahead, 5% behind). The window is driven through
   piece priorities. Pieces outside it get priority 0 / "none".
3. **Eviction.** When the budget is full, evict pieces that are outside every reader's window and aren't
   reserved, least recently used first. The library is told the piece is now *incomplete*, so it will be
   downloaded again if the viewer seeks back to it.
4. **The first and last few MB of the file are never evicted** (TorrServer always keeps at least 8 MB at
   each end; Elementum reserves its start and end buffers).
5. **Playback runs through a local HTTP server that supports Range requests.** Each request opens a
   reader at the requested offset, and a read blocks until the piece it needs has arrived and passed its
   hash check.
6. **Peers aren't told about evicted pieces.** BitTorrent's core protocol can't take back a `have`
   ([BEP 3](https://www.bittorrent.org/beps/bep_0003.html)). The fix, `lt_donthave`
   ([BEP 54](https://www.bittorrent.org/beps/bep_0054.html)), isn't used by either app's eviction path.
   anacrolix/torrent (which TorrServer uses) deliberately leaves the stale `have` in place.

The cost is that the device stops being a useful seeder for anything behind the playhead, and every
backward seek past the window downloads that data again.

## Techniques

### Download only the selected file in a multi-file torrent

- **libtorrent**: file and piece priority 0 (`dont_download`) means "don't download"
  ([download_priority_t](https://www.libtorrent.org/reference-Core.html#download-priority-t);
  [piece_priority()](https://www.libtorrent.org/reference-Torrent_Handle.html#piece-priority-get-piece-priorities-prioritize-pieces)).
  Pieces that straddle a wanted file and an unwanted one are still downloaded. They go in a *part file*,
  because they're needed to check hashes and to seed
  ([part_file_dir](https://www.libtorrent.org/reference-Add_Torrent.html)). The docs add that "Partial
  pieces may still be downloaded" when file priorities are set
  ([download_priority_t](https://www.libtorrent.org/reference-Core.html#download-priority-t)).
- **torrent-stream** downloads nothing until a file is streamed or `select()`ed
  ([README](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/README.md)).
  `createReadStream` selects only that stream's piece range
  ([index.js L172-182](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L172-L182)).
- **WebTorrent** is the opposite: by default it selects *every* piece once the metadata arrives, unless
  the `deselect` option or BEP 53 file selection says otherwise
  ([torrent.js L615-624](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L615-L624);
  [api.md L138](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/docs/api.md?plain=1#L138)).
- This caps the space at **one file**, not at a budget. Elementum's own setting text for file storage
  says it "Needs selected file's full size to be available on the disk!"
  ([strings.po #30348](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/language/resource.language.en_gb/strings.po#L920)).

### Sparse files

- libtorrent's default storage mode is sparse. On filesystems that support it, this "will only use as
  much space as has been downloaded"
  ([manual: storage allocation](https://www.libtorrent.org/manual-ref.html#storage-allocation);
  [storage_mode_t](https://www.libtorrent.org/reference-Storage.html)). qBittorrent uses sparse unless
  pre-allocation is turned on
  ([sessionimpl.cpp L3102](https://github.com/qbittorrent/qBittorrent/blob/7502f6cfa6d62579a8ec372d068bde0b947a28c8/src/base/bittorrent/sessionimpl.cpp#L3102)).
- Sparse files postpone the space cost. They don't cap it: once every piece has been played, the whole
  file is on disk. Nothing found here deletes regions behind the playhead. The bounded designs below
  use their own piece stores instead.

### Bounded or in-memory piece storage, with eviction

- **libtorrent** makes the disk subsystem a pluggable `disk_interface`, set once per session. The docs
  include a worked in-memory example (`temp_storage`, a `std::map` of pieces)
  ([Custom storage](https://www.libtorrent.org/reference-Custom_Storage.html#disk-interface)). That
  example has no budget. Eviction is left to whoever writes the storage.
- **anacrolix/torrent** (Go) takes a `storage.ClientImpl`. Each piece answers `Completion()` and can be
  marked not complete
  ([storage/interface.go L50-65](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/storage/interface.go#L50-L65)).
  There is also an optional `Capacity` hook that feeds piece request order
  ([L22-25, L39](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/storage/interface.go#L22-L39)).
  TorrServer's `Cache` is one of these storages (details below).
- **Chunk stores (Node)**: torrent-stream and WebTorrent take an `abstract-chunk-store`
  ([torrent-stream index.js L130-139](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L130-L139);
  [WebTorrent api.md L127-161](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/docs/api.md?plain=1#L127-L161)).
  The stock `memory-chunk-store` is an unbounded array of chunks with no eviction
  ([index.js L12-33](https://github.com/mafintosh/memory-chunk-store/blob/8192aab9f572f793d97caeda1607f7261440a039/index.js#L12-L33)),
  so it needs RAM for the whole torrent. WebTorrent's `storeCacheSlots` (default 20) is an LRU *read cache*
  in front of the store, not a limit on the store
  ([torrent.js L132, L603-608](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L603-L608)).

### Priority window around the playhead (readahead)

- **Sequential download vs. deadlines (libtorrent).** libtorrent's own docs say `sequential_download`
  "is not ideal for streaming media" and point to `set_piece_deadline()` instead
  ([torrent_flags_t::sequential_download](https://www.libtorrent.org/reference-Core.html#torrent-flags-t)).
  The [streaming design doc](https://www.libtorrent.org/streaming.html) explains why. Sequential mode
  just fills free request slots with the next index, so piece 0 can end up stuck on a slow peer.
  The time-critical logic keeps pieces sorted by deadline and sends each block request to the peer with
  the lowest estimated queue time. It skips the slowest 10% of peers, and allows duplicate ("busy")
  requests once a piece takes longer than the running average.
  `set_piece_deadline(index, ms)` means pieces with an earlier deadline "will always be prioritized"
  ([set_piece_deadline()](https://www.libtorrent.org/reference-Torrent_Handle.html#set-piece-deadline-clear-piece-deadlines-reset-piece-deadline)).
  Piece priorities 1–7 outrank piece availability (rarest-first). 0 means don't download
  ([piece_priority()](https://www.libtorrent.org/reference-Torrent_Handle.html#piece-priority-get-piece-priorities-prioritize-pieces)).
- **Rarest-first is the BitTorrent default.** BEP 3 notes that downloaders "generally download pieces in
  random order" to avoid holding a strict subset of a peer's pieces
  ([BEP 3](https://www.bittorrent.org/beps/bep_0003.html)). libtorrent's default priority 4 means
  "random rarest first" ([piece_priority()](https://www.libtorrent.org/reference-Torrent_Handle.html#piece-priority-get-piece-priorities-prioritize-pieces)).
  Streaming apps override this inside the window.
- **anacrolix/torrent readers** carry a readahead length (`SetReadahead`), and they drive which pieces
  the client wants ([reader.go L15-17, L106-112](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/reader.go#L15-L17)).
- **torrent-stream / WebTorrent** have no readahead size. A stream selects its whole range
  `[startPiece, endPiece]` at high priority, and requests start at the lowest missing index in that range
  ([torrent-stream index.js L390-412](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L390-L412)).
  The piece the reader is blocked on is marked *critical*, along with at most 2 pieces after it
  (`Math.min(1024*1024/pieceLength, 2)`). Critical pieces may be requested from several peers at once
  ([torrent-stream lib/file-stream.js L24, L38](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/lib/file-stream.js#L24-L38);
  [WebTorrent lib/file-iterator.js L30, L47-60](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/file-iterator.js#L30-L60)).
  WebTorrent's default strategy is `sequential`, and `rarest` is optional
  ([torrent.js L143](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L143)).

### Serving playback: local HTTP server with Range requests, blocking reads

Every app read here hands the player a `http://localhost/...` URL:

- peerflix parses `Range`, replies `206` with `Content-Range`, and pipes
  `file.createReadStream({start,end})`
  ([index.js L151-168](https://github.com/mafintosh/peerflix/blob/1b580420671677650ce4fd7d37daeddb58350b22/index.js#L151-L168)).
  The stream waits on the piece bitfield before reading the store
  ([file-stream.js L36-44](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/lib/file-stream.js#L36-L44)).
- WebTorrent's `createServer` supports Range requests (first range only)
  ([api.md L284-286](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/docs/api.md?plain=1#L284-L286);
  [server.js L116-141](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/server.js#L116-L141)).
  Its iterator waits for the piece's `verified` event
  ([file-iterator.js L47-61](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/file-iterator.js#L47-L61)).
- Stremio's EngineFS does the same over torrent-stream-style engines
  ([enginefs.js L495-529](https://github.com/Stremio/enginefs/blob/912cc73a52a8a776ef27fea4b40b015115869524/enginefs.js#L495-L529)).
- TorrServer wraps an anacrolix reader in Go's `http.ServeContent`, which handles Range
  ([stream.go L181](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/stream.go#L181)).
  anacrolix readers "block until the data is available"
  ([reader.go L15](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/reader.go#L15)).
  In *responsive* mode a read may return chunks that have arrived before the whole piece is hash-checked
  ([reader.go L95-98, L122-134](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/reader.go#L122-L134)).
  TorrServer turns this on by default (`ResponsiveMode = true`,
  [btsets.go L95, L210](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/settings/btsets.go#L210)).

A seek in the player becomes a new Range request. That opens a new reader at the new offset, which
moves the priority window there.

### Eviction vs. seeding and `have` messages

- **Protocol.** `have` announces a piece "that downloader just completed and checked the hash of". The
  core protocol has no way to take it back ([BEP 3](https://www.bittorrent.org/beps/bep_0003.html)).
  BEP 54 says that without `lt_donthave`, closing peer connections is "the only way" to resync after
  dropping a piece, for example on "expiry of a LRU cache". It adds the `DontHave` message
  ([BEP 54](https://www.bittorrent.org/beps/bep_0054.html)).
- **libtorrent** implements `lt_donthave`
  ([bt_peer_connection.cpp L2634-2648](https://github.com/arvidn/libtorrent/blob/12048d6c7032dcf56e6604849c9d4961fb4f7624/src/bt_peer_connection.cpp#L2634-L2648)).
  It sends `DontHave` plus a reject when a disk read for a peer's request *fails*
  ([peer_connection.cpp L5603-5612](https://github.com/arvidn/libtorrent/blob/12048d6c7032dcf56e6604849c9d4961fb4f7624/src/peer_connection.cpp#L5603-L5612);
  same in RC_1_1, [L5333-5342](https://github.com/arvidn/libtorrent/blob/760f94862ef6b76a13bba0a68d55ca6507aef7c2/src/peer_connection.cpp#L5333-L5342)).
  It also sends one for "predictive pieces" that then fail their hash check
  ([torrent.cpp L4702-4719](https://github.com/arvidn/libtorrent/blob/12048d6c7032dcf56e6604849c9d4961fb4f7624/src/torrent.cpp#L4702-L4719)).
- **anacrolix/torrent** (TorrServer's engine): when a piece turns incomplete, it deliberately does
  *not* drop or notify peers it had told it has the piece. The code comment reasons that clients don't
  seem to mind requesting pieces "you already claim to have"
  ([torrent.go L2974-2993](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/torrent.go#L2974-L2993)).
  A later peer request for that piece is refused with an error ("peer requested piece we don't have"),
  next to a TODO to reject it properly
  ([peerconn.go L770-774](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/peerconn.go#L770-L774)).
  So evicted pieces simply stop being served.
- **Elementum's memory storage** only updates libtorrent's *local* piece picker when it evicts
  (`we_dont_have`, priority 0)
  ([memory_storage.hpp L572-585](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L572-L585)).
  A peer read of an evicted piece returns 0 bytes without setting an error
  ([L280-285](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L280-L285)).
  libtorrent RC_1_1 sends `DontHave` only when `ret < 0`. A short read goes to `handle_disk_error`
  instead ([peer_connection.cpp L5378](https://github.com/arvidn/libtorrent/blob/760f94862ef6b76a13bba0a68d55ca6507aef7c2/src/peer_connection.cpp#L5378)).
  **I didn't trace what `handle_disk_error` then does for this case**, so whether peers get a
  `DontHave` from Elementum is unconfirmed.
- Both bounded apps keep upload low by configuration as well. In memory mode, Elementum sets the share
  ratio and seed-time limits to 0
  ([service.go L528-540](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/service.go#L528-L540)).
  TorrServer only turns on anacrolix's `Seed` when an upload rate limit is set, and has a `DisableUpload`
  switch ([btserver.go L117, L137-139](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/btserver.go#L117-L139)).

### Seeking backwards

- **Bounded stores**: an evicted piece is marked incomplete, so the engine downloads it again when a
  reader's window covers it. In TorrServer, `Piece.Release()` drops the bytes, sets `Complete = false`
  and calls anacrolix's `UpdateCompletion()`
  ([piece.go L83-93](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/piece.go#L83-L93);
  [mempiece.go L70-78](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/mempiece.go#L70-L78)).
  In Elementum, `restore_piece` calls `we_dont_have` so the picker treats the piece as missing
  ([memory_storage.hpp L572-585](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L572-L585)).
  TorrServer keeps a small window *behind* the playhead (5% of the budget by default) to absorb short
  rewinds ([reader.go L169-187](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/reader.go#L169-L187)).
- **Disk-backed engines** (torrent-stream, WebTorrent, Stremio): nothing is evicted while the torrent is
  open, so a backward seek reads from disk.

## Per-app notes

### TorrServer (Go, on anacrolix/torrent): bounded RAM or per-piece disk cache, with eviction

Pinned at [`cfefc6c`](https://github.com/YouROK/TorrServer/tree/cfefc6c99699471d96d781fe3a3e30f300fc56a5).

- **Budget.** `CacheSize` defaults to 64 MB
  ([btsets.go L38, L146-147, L202](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/settings/btsets.go#L202)).
  Every torrent gets its own `Cache` with that capacity
  ([storage.go L36](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/storage.go#L36)),
  installed as anacrolix's `DefaultStorage`
  ([btserver.go L99-100](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/btserver.go#L99-L100)).
  A capacity of 0 falls back to 4 pieces
  ([cache.go L68-70](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L68-L70)).
- **Backends.** RAM by default: each piece is one buffer, allocated whole on its first write
  ([mempiece.go L20-35](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/mempiece.go#L20-L35)).
  With `UseDisk`, each piece is its own file under `TorrentsSavePath/<infohash>`, deleted on eviction
  ([diskpiece.go L77-85](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/diskpiece.go#L77-L85)).
  The same budget applies to both
  ([piece.go L56-64](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/piece.go#L56-L64)).
  `RemoveCacheOnDrop` deletes the folder when the torrent closes
  ([cache.go L155-165](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L155-L165)).
- **Window.** Each reader's window runs from `offset − (capacity/readers)·(100−RA)%` to
  `offset + (capacity/readers)·RA%`, with `ReaderReadAHead` defaulting to 95%
  ([reader.go L169-187](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/reader.go#L169-L187);
  [btsets.go L39, L156-160, L209](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/settings/btsets.go#L209)).
  The anacrolix readahead is fixed at 16 MB
  ([torrent.go L277-293](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/torrent.go#L277-L293)).
- **Priorities.** Inside the window, the piece being read is set to `Now`, the next piece to `Next`,
  pieces up to the readahead point to `Readahead`, then 5 pieces to `High`, then `Normal`. At most
  `ConnectionsLimit / readers` pieces are set at once
  ([cache.go L318-355](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L318-L355)).
  Everything outside all windows is set to `None`
  ([cache.go L419-451](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L419-L451)).
  A watchdog re-applies priorities every 5 s, because a cleared priority could otherwise stall the
  torrent ([cache.go L91-113](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L91-L113)).
- **Eviction.** Cleanup is triggered by piece writes and reads. When the cache is over capacity, it
  evicts pieces outside every reader's window, complete and oldest-accessed first. It never evicts the
  first or last `max(pieceLength, 8 MB)` of a file being read
  ([cache.go L238-316](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L238-L316),
  [L357-376](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L357-L376)).
  The code doesn't say why it protects the ends. Keeping container headers and indexes available is my
  inference.
- **Self-stated caveat.** A comment notes that anacrolix "never re-requests chunks it has received". That
  is why pieces still downloading are evicted last: otherwise a responsive reader returning to them
  would "read zeros"
  ([cache.go L304-306](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L304-L306)).

### Elementum (Kodi add-on, Go, on a libtorrent RC_1_1 fork): "memory" storage

Pinned at [`elementum@a6f100a`](https://github.com/elgatito/elementum/tree/a6f100a0419498e910185da7da41242f0bc75f73),
[`libtorrent-go@9bc4688`](https://github.com/ElementumOrg/libtorrent-go/tree/9bc4688d65605b5ea42bca2c638619d3452b4160),
[`plugin.video.elementum@3cf7100`](https://github.com/elgatito/plugin.video.elementum/tree/3cf710075732bd2a919dae25b9b339b272ccb63a).

- **Memory is the default.** `download_storage` defaults to `1`, which is `StorageMemory`
  ([settings.xml L21](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/settings.xml#L21);
  [config/types.go L30-33](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/config/types.go#L30-L33)).
  The setting's own help says memory mode uses disk only for the `.torrent` file, and suggests 100 MB
  for 1 GB devices and 200–250 MB for bigger ones
  ([strings.po #30349-30350](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/language/resource.language.en_gb/strings.po#L924-L931)).
- **Size.** Automatic sizing is on by default with strategy "Default". That means 8% of physical RAM
  ("Maximum" is 15%, "Minimum" a flat 40 MB), capped at 400 MB
  ([config.go L38-43, L941-963](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/config/config.go#L941-L963);
  [settings.xml L22-29](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/settings.xml#L22-L29)).
  The manual default is 100 MB. The size is raised so the start buffer (default 20 MB), the end buffer
  (default 4 MB) and 8 MB more all fit, and to at least 10 pieces
  ([service.go L528-534](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/service.go#L528-L534);
  [torrent.go L155-167](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/torrent.go#L155-L167);
  [settings.xml L159-160](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/settings.xml#L159-L160)).
- **Store.** A custom libtorrent `storage_interface` with a fixed pool of
  `ceil(capacity / pieceLength) + 2` piece buffers
  ([memory_storage.hpp L171](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L171)).
  It won't allocate a buffer for a write to a piece outside the readers' ranges, meaning a piece whose
  priority is 0 ([L455-458](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L455-L458),
  [L623-630](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L623-L630)).
  When the pool is full, `trim` evicts the least recently accessed buffer that isn't reserved. It first
  tries pieces outside reader ranges, then any piece
  ([L492-558](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/memory_storage.hpp#L492-L558)).
  libtorrent-go pins libtorrent RC_1_1
  ([Makefile](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/Makefile)),
  because `storage_interface` was replaced by `disk_interface` in 2.0.
- **Piece picking.** Memory mode turns sequential download *off*, and file mode turns it on
  ([service.go L1009-1010](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/service.go#L1009-L1010)).
  Start and end buffers get priority 7 at startup. In file mode they also get deadline 0
  ([torrent.go L475-526](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/torrent.go#L475-L526)).
  During playback the piece a read needs and the 2 after it get rising deadlines
  ([L580-601](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/torrent.go#L580-L601)).
  In memory mode, a reader's readahead is the memory size minus reserved pieces minus 2
  ([L1311-1329](https://github.com/elgatito/elementum/blob/a6f100a0419498e910185da7da41242f0bc75f73/bittorrent/torrent.go#L1311-L1329)).
- **File mode** needs the full file's size free on disk (setting text above).

### torrent-stream + peerflix (Node): disk, whole selected file, no eviction

Pinned at [`torrent-stream@adc53d6`](https://github.com/mafintosh/torrent-stream/tree/adc53d6ced42959ae37553e9f11aa6372e485ca0),
[`peerflix@1b58042`](https://github.com/mafintosh/peerflix/tree/1b580420671677650ce4fd7d37daeddb58350b22).

- Default storage is `fs-chunk-store` under `/tmp/torrent-stream/<infohash>`
  ([index.js L36, L65-75, L130-139](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L130-L139)).
  A custom `storage` can be passed in
  ([README](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/README.md)).
- A completed piece is written to the store, and `have` is sent to every peer
  ([index.js L221-235](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L221-L235)).
  Peer requests are served from the store
  ([L453-460](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L453-L460)).
  Nothing evicts pieces. `engine.remove()` deletes everything when you're done
  ([L736-747](https://github.com/mafintosh/torrent-stream/blob/adc53d6ced42959ae37553e9f11aa6372e485ca0/index.js#L736-L747)).
- peerflix picks the largest file and `select()`s it, so the whole file is downloaded
  ([index.js L36-45](https://github.com/mafintosh/peerflix/blob/1b580420671677650ce4fd7d37daeddb58350b22/index.js#L36-L45)).
  `--remove` deletes the files on exit
  ([app.js L43, L479-488](https://github.com/mafintosh/peerflix/blob/1b580420671677650ce4fd7d37daeddb58350b22/app.js#L479-L488)).

### WebTorrent (Node/browser): disk, or unbounded memory in some browsers

Pinned at [`dd9f8ae`](https://github.com/webtorrent/webtorrent/tree/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d).

- Fallback store: `FSChunkStore` on Node, or in browsers with the File System Access API. Otherwise
  `MemoryChunkStore`
  ([torrent.js L94-98](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L94-L98)),
  which has no budget (see above).
- All pieces are selected by default
  ([torrent.js L615-624](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L615-L624)).
  `destroyStoreOnDestroy` deletes the store when the torrent is destroyed
  ([api.md L128, L234-235](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/docs/api.md?plain=1#L128)).
- A piece can be marked unverified, which clears its bitfield bit and selects it again
  ([torrent.js L884-892](https://github.com/webtorrent/webtorrent/blob/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d/lib/torrent.js#L884-L892)).
  That's the building block a bounded store would need. I found no eviction path in WebTorrent that uses
  it.

### Stremio streaming server: disk cache; enforcement not in public source

- The server is a prebuilt `server.js` that the desktop service downloads from `dl.strem.io` at build
  time ([stremio-service build.rs L13, L63-73](https://github.com/Stremio/stremio-service/blob/1891799734acba88904f9f62cb8ca491873b36fb/build.rs#L13-L73)).
  Its source isn't in Stremio's public GitHub org. The public piece is
  [EngineFS](https://github.com/Stremio/enginefs/tree/912cc73a52a8a776ef27fea4b40b015115869524),
  "simple layer to use and manage torrent-stream engines"
  ([README](https://github.com/Stremio/enginefs/blob/912cc73a52a8a776ef27fea4b40b015115869524/README.md)).
  It serves Range requests, defaults each engine's path to `os.tmpdir()/<infohash>`, and `select()`s the
  file it opens
  ([enginefs.js L83-85, L106, L286, L495-529](https://github.com/Stremio/enginefs/blob/912cc73a52a8a776ef27fea4b40b015115869524/enginefs.js#L83-L106)).
- Cache size options in the web client: 0, 2, 5, 10, 50, 100, 200 GiB, or Infinite
  ([useStreamingOptions.ts L9](https://github.com/Stremio/stremio-web/blob/51ae1eb7859a334bb73a71d4aba69eefd9362abe/src/routes/Settings/Streaming/useStreamingOptions.ts#L9);
  `cache_size: Option<f64>` in [stremio-core settings.rs L19](https://github.com/Stremio/stremio-core/blob/117443ddd5b00b84fd6756f2d25509b1b22847e0/src/types/streaming_server/settings.rs#L19)).
  The server-side default and what `0` does **couldn't be traced to source**.
- Stremio's help article says the cache keeps up to the set amount, but a video bigger than that needs
  enough storage for itself, kept until you finish it
  ([help article](https://stremio.zendesk.com/hc/en-us/articles/360000281632-Why-is-Stremio-taking-disk-space)).
  So by Stremio's own account, its cache does **not** let a device play a file bigger than its free disk.

### Popcorn Time: WebTorrent to a temp folder, wiped on close (legacy)

- The current `popcorn-official/popcorn-desktop` is "a complete rebuild" in Rust/Tauri
  ([README](https://github.com/popcorn-official/popcorn-desktop/blob/f977253cba74832e6db478f56771a29dc2b20e78/README.md)),
  and its tree had no torrent engine that I could find. The torrent-era code read here is
  [`popcorn-desktop-legacy@adcbbcc`](https://github.com/popcorn-official/popcorn-desktop-legacy/tree/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5)
  (last pushed 2018). The later community forks weren't read.
- It adds the torrent to WebTorrent with `path` set to a temp folder and serves it with
  `torrent.createServer()`
  ([streamer.js L81-96, L262](https://github.com/popcorn-official/popcorn-desktop-legacy/blob/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5/src/app/lib/streamer.js#L81-L96)).
  It plays the largest file
  ([stream_info.js L27-31](https://github.com/popcorn-official/popcorn-desktop-legacy/blob/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5/src/app/lib/models/stream_info.js#L27-L31)).
  `deleteTmpOnClose` defaults to true and wipes the folder when the app closes
  ([settings.js L104-106](https://github.com/popcorn-official/popcorn-desktop-legacy/blob/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5/src/app/settings.js#L104-L106);
  [app.js L265-269](https://github.com/popcorn-official/popcorn-desktop-legacy/blob/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5/src/app/app.js#L265-L269)).
  There's no bound while playing.

### qBittorrent: sequential mode is a downloader feature, not bounded streaming

- "Sequential download" just sets libtorrent's `sequential_download` flag
  ([torrentimpl.cpp L1752-1763](https://github.com/qbittorrent/qBittorrent/blob/7502f6cfa6d62579a8ec372d068bde0b947a28c8/src/base/bittorrent/torrentimpl.cpp#L1752-L1763)).
  "First and last pieces first" gives each wanted file's first and last ~1% of pieces maximum priority.
  The source comment's reason is the worst case of an AVI index at the end of the file
  ([L1783-1817](https://github.com/qbittorrent/qBittorrent/blob/7502f6cfa6d62579a8ec372d068bde0b947a28c8/src/base/bittorrent/torrentimpl.cpp#L1783-L1817)).
  It keeps everything it downloads. It's bounded only by which files you choose.

### libtorrent (as a library)

It gives you all the parts and no policy. There are deadlines, priorities, sequential mode, sparse files,
part files for unwanted boundary pieces, a pluggable `disk_interface` (only an unbounded in-memory
example in the docs) and `lt_donthave` (links above). Eviction and the window are up to the app.
Elementum is the worked example read here.

## Trade-offs the sources themselves state

- **Sequential download is a poor fit for streaming.** It can leave the next-needed piece on a slow
  peer ([libtorrent streaming doc](https://www.libtorrent.org/streaming.html);
  [sequential_download](https://www.libtorrent.org/reference-Core.html#torrent-flags-t)).
- **Duplicate requests waste bandwidth.** Requesting late blocks twice speeds up critical pieces, but
  "a significant amount of bandwidth may be lost" if it's too aggressive. Download capacity is a
  zero-sum game between urgent and non-urgent requests
  ([streaming doc](https://www.libtorrent.org/streaming.html)).
- **Sparse files** may be "heavily fragmented"
  ([manual](https://www.libtorrent.org/manual-ref.html#storage-allocation)).
- **Dropping advertised pieces confuses peers.** Without BEP 54, the only way to resync after a cache
  eviction is to close connections ([BEP 54](https://www.bittorrent.org/beps/bep_0054.html)).
  anacrolix chooses to keep the stale `have` and fail requests instead
  ([torrent.go L2983-2993](https://github.com/anacrolix/torrent/blob/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f/torrent.go#L2983-L2993)).
- **Eviction interacts badly with partly received pieces.** Evicting a partly received piece can make a
  responsive reader return zeros ([TorrServer cache.go L304-306](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L304-L306)).
- **Priorities can stall.** Lost priorities can stall a torrent with peers connected, hence TorrServer's
  watchdog ([cache.go L91-99](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor/cache.go#L91-L99)).
- **Stremio's disk cache doesn't cover big files.** A file bigger than the cache still needs the space
  ([Stremio help](https://stremio.zendesk.com/hc/en-us/articles/360000281632-Why-is-Stremio-taking-disk-space)).
- **Elementum's file mode** needs the full file's size on disk. Memory mode needs RAM sized to the device
  ([strings.po](https://github.com/elgatito/plugin.video.elementum/blob/3cf710075732bd2a919dae25b9b339b272ccb63a/resources/language/resource.language.en_gb/strings.po#L920-L931)).
- **Not stated by any source, but follows from the code above:** with a bounded store, a backward seek
  past the window downloads that data again. The device also seeds only what's in its window.

## Not established

- Stremio server's real eviction behaviour, its default `cacheSize`, and what `cacheSize: 0` does: the
  server source isn't public.
- Whether Elementum's memory storage ends up sending `DontHave` to peers (see the eviction section).
- Popcorn Time community forks after 2018, and any Stremio "memory" mode: not read.

## Sources

Specs and libtorrent docs
- BEP 3, The BitTorrent Protocol Specification: https://www.bittorrent.org/beps/bep_0003.html
- BEP 54, The lt_donthave extension: https://www.bittorrent.org/beps/bep_0054.html
- libtorrent streaming design: https://www.libtorrent.org/streaming.html
- libtorrent torrent_handle (set_piece_deadline, piece/file priority): https://www.libtorrent.org/reference-Torrent_Handle.html
- libtorrent torrent_flags_t / download_priority_t: https://www.libtorrent.org/reference-Core.html
- libtorrent storage allocation: https://www.libtorrent.org/manual-ref.html#storage-allocation
- libtorrent storage_mode_t: https://www.libtorrent.org/reference-Storage.html
- libtorrent custom storage / disk_interface: https://www.libtorrent.org/reference-Custom_Storage.html
- libtorrent add_torrent_params (part_file_dir): https://www.libtorrent.org/reference-Add_Torrent.html

Source code (pinned commits)
- libtorrent RC_2_0 `12048d6`: https://github.com/arvidn/libtorrent/tree/12048d6c7032dcf56e6604849c9d4961fb4f7624
- libtorrent RC_1_1 `760f948`: https://github.com/arvidn/libtorrent/tree/760f94862ef6b76a13bba0a68d55ca6507aef7c2
- anacrolix/torrent `01a9bdc`: https://github.com/anacrolix/torrent/tree/01a9bdc3d896bd11e6a9b39fc3896a80c5c49e4f
- TorrServer `cfefc6c`: https://github.com/YouROK/TorrServer/tree/cfefc6c99699471d96d781fe3a3e30f300fc56a5
- Elementum `a6f100a`: https://github.com/elgatito/elementum/tree/a6f100a0419498e910185da7da41242f0bc75f73
- Elementum libtorrent-go `9bc4688`: https://github.com/ElementumOrg/libtorrent-go/tree/9bc4688d65605b5ea42bca2c638619d3452b4160
- plugin.video.elementum `3cf7100`: https://github.com/elgatito/plugin.video.elementum/tree/3cf710075732bd2a919dae25b9b339b272ccb63a
- torrent-stream `adc53d6`: https://github.com/mafintosh/torrent-stream/tree/adc53d6ced42959ae37553e9f11aa6372e485ca0
- peerflix `1b58042`: https://github.com/mafintosh/peerflix/tree/1b580420671677650ce4fd7d37daeddb58350b22
- memory-chunk-store `8192aab`: https://github.com/mafintosh/memory-chunk-store/tree/8192aab9f572f793d97caeda1607f7261440a039
- WebTorrent `dd9f8ae`: https://github.com/webtorrent/webtorrent/tree/dd9f8ae030e392ee6dcd79b6f53b38d8622a647d
- Stremio EngineFS `912cc73`: https://github.com/Stremio/enginefs/tree/912cc73a52a8a776ef27fea4b40b015115869524
- stremio-web `51ae1eb`: https://github.com/Stremio/stremio-web/tree/51ae1eb7859a334bb73a71d4aba69eefd9362abe
- stremio-core `117443d`: https://github.com/Stremio/stremio-core/tree/117443ddd5b00b84fd6756f2d25509b1b22847e0
- stremio-service `1891799`: https://github.com/Stremio/stremio-service/tree/1891799734acba88904f9f62cb8ca491873b36fb
- Popcorn Time legacy `adcbbcc`: https://github.com/popcorn-official/popcorn-desktop-legacy/tree/adcbbcc4d284def8c7635cd2e1e7663b8af9c2e5
- Popcorn Time current `f977253`: https://github.com/popcorn-official/popcorn-desktop/tree/f977253cba74832e6db478f56771a29dc2b20e78
- qBittorrent `7502f6c`: https://github.com/qbittorrent/qBittorrent/tree/7502f6cfa6d62579a8ec372d068bde0b947a28c8

Official help
- Stremio, "Why is Stremio taking disk space": https://stremio.zendesk.com/hc/en-us/articles/360000281632-Why-is-Stremio-taking-disk-space
