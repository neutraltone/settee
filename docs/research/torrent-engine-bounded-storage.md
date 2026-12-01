# Which torrent engine could hold a bounded window and evict played pieces?

Research notes, 2026-11-30 (finished 2026-12-01). The question: is there an engine, or a change of engine,
that lets Settee keep only a **bounded window** of a torrent (on disk or in RAM), **evict played pieces**,
keep **one swarm** for the whole film, and **seek anywhere by fetching again**? It would replace ADR 0013's
two copies that take turns. It would sit behind `TorrentEngine` (`app/src/main/java/app/opentv/player/torrent/TorrentEngine.kt`)
on a Fire TV Stick (AFTSS: Fire OS 7 / API 28, 32-bit `armeabi-v7a` userland, 1 GB RAM) and on `arm64-v8a` phones.

Background this builds on: ADR 0012, ADR 0013 and `docs/research/torrent-streaming-storage.md`. Every claim
below links to the code or page it comes from. Code links are pinned to a commit or tag. Anything I couldn't
confirm is marked **unconfirmed**. Reading another project's code is fine. Copying it isn't: TorrServer,
TorrServer-LT, Elementum and Opal are streaming apps, so the clean-room rule forbids taking code from them.
Depending on a general torrent library is allowed.

## Short answer

- **anacrolix/torrent (Go)** is the only maintained engine where evicting a verified piece is a **public,
  supported operation**. A custom `storage.PieceImpl` answers `Completion()` and can be marked not complete.
  `Piece.UpdateCompletion()` then makes the client want the piece again. A blocking `Reader` with readahead
  and per-piece priorities covers the rest of `TorrentEngine`. The costs: peers are never told about
  evicted pieces (no `lt_donthave`), the Go runtime has to run inside the app through gomobile, and Settee
  would leave libtorrent's deadline-based streaming picker behind.
- **librqbit (Rust)** has pluggable storage and a streaming reader, but **no way to evict**. A patch that adds
  eviction was proposed upstream on 2026-11-27 and hasn't been merged. Settee would also have to write and
  maintain its own JNI bindings.
- **A fork of jlibtorrent with a C++ `disk_interface`** keeps libtorrent. The storage side is moderate:
  19 pure virtuals, and the 436-line POSIX backend is a model to follow. But "forget this piece" isn't in
  libtorrent's public API. It needs the internal `aux::torrent` / `piece_picker` through `native_handle()`,
  or a libtorrent patch to do it properly. On top of that comes a Docker/x86_64 native build, carried
  across every jlibtorrent release. Two small 2026 projects show it can be done (details below).
- **libtorrent4j** has the same `%ignore` as jlibtorrent, so it gains nothing. **rain** (Go) can't download
  part of a torrent, so it's ruled out.
- **Recommendation:** build ADR 0013 as decided. It's measured on the Stick and uses stock dependencies.
  If one swarm becomes a must, the next step is a **throwaway anacrolix + gomobile spike measured on the
  Stick**: APK size, memory, and a weak swarm compared with the two copies. Fork jlibtorrent only if
  anacrolix streams worse than libtorrent. See the end of this page for why.

**What Settee decided (2026-12-01):** spike anacrolix first, in #701, and build #698 on whichever engine
wins, rather than build ADR 0013 straight away.

## What "solving it" needs from an engine

1. A storage hook the app controls, with a byte budget.
2. A way to make the engine **forget** a verified piece, so it fetches the piece again on a seek back and
   stops serving it.
3. Ideally, telling peers with BEP 54 `lt_donthave`. Without it, the only clean resync is to drop connections
   ([BEP 54](https://www.bittorrent.org/beps/bep_0054.html)).
4. Reads that block until a piece is verified, plus priorities or deadlines near the read position (the
   `TorrentEngine.read` contract).

Point 2 is what libtorrent lacks. Its author described the missing call in 2020: a
`torrent_handle::remove_piece()` would have to "update all the accounting in the piece picker", call
`write_dont_have()` to every peer, and possibly move the torrent from finished back to downloading. As things
stand, a store that drops a piece will "send corrupt data (i.e. zeros) to other peers"
([arvidn/libtorrent#5086](https://github.com/arvidn/libtorrent/issues/5086)). The feature request
[#5260](https://github.com/arvidn/libtorrent/issues/5260) went stale without it.

## 1. anacrolix/torrent (Go) via gomobile

**Status, licence.** MPL-2.0 ([repo](https://github.com/anacrolix/torrent)). Releases v1.62.0 and v1.63.0
came out on 2026-11-17 and v1.64.0 on 2026-11-30
([releases](https://github.com/anacrolix/torrent/releases)). There were about 300 commits on the default
branch in 2026 (GitHub commits API, `since=2026-01-01`). v1.64.0 requires **Go 1.27**
([go.mod L3](https://github.com/anacrolix/torrent/blob/v1.64.0/go.mod#L3)).

**MPL-2.0 alongside GPL-3.0.** This is allowed unless the code is marked "Incompatible With Secondary
Licenses". When combining, you make the MPL code available under both licences
([MPL 2.0 FAQ Q14, Q25](https://www.mozilla.org/en-US/MPL/2.0/FAQ/)). The only "Incompatible With
Secondary Licenses" text in the v1.64.0 tree is the stock Exhibit B template inside `LICENSE` (checked
with `grep`). Nothing marks the code with it. GopeedLab/gopeed (GPL-3.0, about 28k stars) ships
anacrolix/torrent in its Android app ([go.mod](https://github.com/GopeedLab/gopeed/blob/96732b5725e2b3c45b1bcb49a024b08a8c0bd9c2/go.mod)).

**Bounded store with eviction: yes, through public API.**
- `storage.ClientImpl` → `TorrentImpl{PieceWithHash, Capacity, …}` → `PieceImpl` with `ReadAt`/`WriteAt`,
  `MarkComplete`, `MarkNotComplete` and `Completion()`
  ([storage/interface.go L17-74](https://github.com/anacrolix/torrent/blob/v1.64.0/storage/interface.go#L17-L74)).
- `Piece.UpdateCompletion()` "Tells the Client to refetch the completion status from storage, updating
  priority etc." ([piece.go L440-448](https://github.com/anacrolix/torrent/blob/v1.64.0/piece.go#L440-L448)).
  When a piece turns incomplete, the client asks connected peers that have it for it again
  ([torrent.go L2964-2994](https://github.com/anacrolix/torrent/blob/v1.64.0/torrent.go#L2964-L2994)).
  Eviction is therefore: drop the bytes, have `Completion()` answer not complete, call `UpdateCompletion()`.
- `Piece.SetPriority`, `Torrent.DownloadPieces`/`CancelPieces`
  ([piece.go L385](https://github.com/anacrolix/torrent/blob/v1.64.0/piece.go#L385);
  [t.go L190-215](https://github.com/anacrolix/torrent/blob/v1.64.0/t.go#L190-L215)).
- `Reader`: "Reads block until the data is available. Seeks and readahead also drive Client behaviour".
  It has `SetReadahead`, `SetReadaheadFunc` and an optional `SetResponsive` (return data before it's
  verified, which Settee wouldn't want)
  ([reader.go L14-38](https://github.com/anacrolix/torrent/blob/v1.64.0/reader.go#L14-L38)).
- anacrolix also ships a SQLite storage with a capacity
  ([storage/sqlite/direct.go L1-73](https://github.com/anacrolix/torrent/blob/v1.64.0/storage/sqlite/direct.go#L1-L73)).
  It needs cgo, and whether its trimming makes the client fetch pieces again is **unconfirmed**. A small
  storage of our own is the safer plan.

**How much code.** TorrServer's bounded store (`torrstor`: RAM or per-piece files, the reader windows,
priorities and eviction) is about 1,240 lines of Go
([torrstor @ cfefc6c](https://github.com/YouROK/TorrServer/tree/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/torr/storage/torrstor);
`wc -l` of its .go files). Its open bugs show where the traps are:
- cleanup walks every piece and overshoots `CacheSize` on huge torrents
  ([#968](https://github.com/YouROK/TorrServer/issues/968));
- partly filled RAM buffers are under-counted ([#953](https://github.com/YouROK/TorrServer/issues/953));
- cleanup deadlocks on the client lock ([#832](https://github.com/YouROK/TorrServer/issues/832)).

Settee needs only one torrent, one reader and per-piece files, so its own store could be a fraction of that.
My estimate is a few hundred lines of Go plus a thin gomobile-facing API (**an estimate, not measured**).
That's comparable to ADR 0013's 300–400 lines of Kotlin.

**Peers.** anacrolix never sends `DontHave`. The code chose to keep the stale `have`
([torrent.go L2973-2983](https://github.com/anacrolix/torrent/blob/v1.64.0/torrent.go#L2973-L2983)). A peer
that then asks for an evicted piece gets `"peer requested piece we don't have"`, next to a TODO to reject it
properly ([peerconn.go L752-756](https://github.com/anacrolix/torrent/blob/v1.64.0/peerconn.go#L752-L756)).
The error ends that connection's read loop and the peer is reported disconnected
([peerconn.go L1110-1114](https://github.com/anacrolix/torrent/blob/v1.64.0/peerconn.go#L1110-L1114);
[client.go L1326-1338](https://github.com/anacrolix/torrent/blob/v1.64.0/client.go#L1326-L1338)).
So eviction costs peers that leech from us. `ClientConfig.NoUpload` avoids it completely
([config.go L119](https://github.com/anacrolix/torrent/blob/v1.64.0/config.go#L119)). Whether a choked peer
can still reach that code path is **unconfirmed**.

**Android / gomobile.**
- gomobile builds `armeabi-v7a` with `GOARM=7`, and its default minimum is API 16
  ([env.go L194-196, L289-290](https://github.com/golang/mobile/blob/47699113848a04683c3cfbb7d60fec5e30bff5f1/cmd/gomobile/env.go#L194-L196);
  [bind_androidapp.go L248](https://github.com/golang/mobile/blob/47699113848a04683c3cfbb7d60fec5e30bff5f1/cmd/gomobile/bind_androidapp.go#L248)).
  API 26 is no problem.
- Gopeed builds anacrolix for Android with
  `gomobile bind -tags nosqlite -ldflags="-w -s -checklinkname=0" -androidapi 21`
  ([README L152](https://github.com/GopeedLab/gopeed/blob/96732b5725e2b3c45b1bcb49a024b08a8c0bd9c2/README.md?plain=1#L152)).
  It ships separate `armeabi-v7a` and `arm64-v8a` APKs of about 36 MB each, Flutter included
  ([v2.0.0 assets](https://github.com/GopeedLab/gopeed/releases/tag/v2.0.0)).
- anacrolix's CI only *compiles* the tests for 386, "for atomic alignment and other bad 64-bit
  assumptions" ([go.yml L95-97](https://github.com/anacrolix/torrent/blob/v1.64.0/.github/workflows/go.yml#L95-L97)).
  32-bit ARM isn't tested at run time. A 2021 crash on unaligned 64-bit atomics shows the risk is real
  ([#483](https://github.com/anacrolix/torrent/issues/483)).
- **APK size: unconfirmed.** The TorrServer `android-arm7` executable is 35.8 MB uncompressed, but it carries
  a web UI, DLNA and more ([Silo.3 assets](https://github.com/YouROK/TorrServer/releases/tag/Silo.3)).
  A stripped gomobile `.so` with only the engine would be smaller. Measure it against jlibtorrent's
  5.3 MB compressed / 14.2 MB extracted for `armeabi-v7a` (ADR 0012).
- **Memory: unconfirmed.** Go's heap and GC run beside ART's. `GOMEMLIMIT` sets a soft limit
  ([Go GC guide](https://go.dev/doc/gc-guide#Memory_limit)). No source reports gomobile + anacrolix memory
  on a 1 GB TV box.

**Who ships it, and how.**
- **TorrServer** doesn't use current anacrolix. Its `go.mod` replaces it with `YouROK/torrent` or
  `tsynik/torrent` ([master go.mod](https://github.com/YouROK/TorrServer/blob/cfefc6c99699471d96d781fe3a3e30f300fc56a5/server/go.mod)).
  GitHub's compare puts those forks' merge base with upstream at 2019-04-23
  ([compare](https://github.com/anacrolix/torrent/compare/master...YouROK:torrent:master)). The fork's
  October 2026 commits add reader-tiered priorities and "fetch the piece under a reader from several peers"
  ([commits](https://github.com/YouROK/torrent/commits/8d6d7bdb61208af69a156e44509234948001fd20)).
  That suggests stock anacrolix needed help to keep up while streaming. That's my inference; I didn't find
  a stated reason.
- **TorrServe**, the Android client, runs the server as a separate executable downloaded into `filesDir`
  ([ServerFile.kt L12, L42](https://github.com/YouROK/TorrServe/blob/6b2f8d40230ec06b738d7fa070726a43e069ae2a/app/src/main/java/ru/yourok/torrserve/server/local/ServerFile.kt#L12-L42)),
  behind a local HTTP server. Apps targeting API 29+ can't `exec()` from their data directory
  ([Android 10 behaviour changes](https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission)).
  Settee should bind in-process with gomobile, not copy this model.
- Its rewrite, "Silo", says it doesn't work yet and shouldn't be used
  ([README @ Silo.3](https://github.com/YouROK/TorrServer/blob/5e9eb50daf1d4ff01ab02e132ccd4f99a98dc09a/README.md)).

**Integration in Settee.** A new `TorrentEngine` implementation that calls a gomobile AAR. `read()` maps onto
`Reader.Seek` + `Read`, and the status onto torrent stats. No HTTP server is needed. CI gains a Go toolchain,
gomobile and the NDK. ADR 0012's promise holds: nothing outside the engine class changes. One thing is
genuinely lost: libtorrent's time-critical piece picker (`set_piece_deadline`,
[streaming design](https://www.libtorrent.org/streaming.html)), which ADR 0012 chose libtorrent for.

## 2. librqbit (Rust) via JNI / uniffi

**Status, licence.** Apache-2.0
([Cargo.toml](https://github.com/ikatson/rqbit/blob/v9.1.0/crates/librqbit/Cargo.toml)), which is GPL-3.0
compatible. v9.1.0 came out on 2026-10-29, and there were four releases in 2026
([releases](https://github.com/ikatson/rqbit/releases)). Nearly all commits are by one maintainer
([contributors](https://github.com/ikatson/rqbit/graphs/contributors)). The last commit before this research
was 2026-11-03.

**Storage: pluggable.** `TorrentStorage` has `pread_exact`/`pwrite_all`/`on_piece_completed` and more
([storage/mod.rs L132-183](https://github.com/ikatson/rqbit/blob/v9.1.0/crates/librqbit/src/storage/mod.rs#L132-L183)).
An in-memory example stores a buffer for every piece and has no budget
([inmemory.rs](https://github.com/ikatson/rqbit/blob/v9.1.0/crates/librqbit/src/storage/examples/inmemory.rs)).

**Eviction: no.**
- Nothing lets a storage give back a verified piece. The chunk tracker only re-queues pieces it doesn't
  have ([chunk_tracker.rs L255](https://github.com/ikatson/rqbit/blob/v9.1.0/crates/librqbit/src/chunk_tracker.rs#L255)).
- [ikatson/rqbit#778](https://github.com/ikatson/rqbit/issues/778) (opened 2026-11-27) proposes exactly this.
  It would add RAM storage, `TorrentStorage::discard_piece`, and `evict_unneeded_stream_pieces(behind,
  edge, target)`, where "An evicted piece is no longer 'have', so it isn't uploaded". The author runs it
  patched in an Android TV app. It's open, with no maintainer reply yet.
- rqbit has no `lt_donthave` (`grep` of v9.1.0).

**Streaming.** `ManagedTorrent::stream(file_id)` returns an async `FileStream` with seek. Its lookahead is a
fixed 32 MB per stream
([streaming.rs L27-28, L337](https://github.com/ikatson/rqbit/blob/v9.1.0/crates/librqbit/src/torrent_state/streaming.rs#L27-L28)).
There are no per-piece deadlines.

**Android arm32.**
- The Rust targets `armv7-linux-androideabi` and `aarch64-linux-android` are Tier 2 with `std`
  ([platform support](https://doc.rust-lang.org/rustc/platform-support.html)).
- The maintainer said "I ran rqbit on Android fully with no major issues"
  ([#518](https://github.com/ikatson/rqbit/issues/518)).
- v9.1.0 fixed writes past 2 GiB where `pwritev` takes a 32-bit `off_t`
  ([release notes](https://github.com/ikatson/rqbit/releases/tag/v9.1.0)). The 32-bit paths were broken
  for big files until a month ago.
- The `rqbit-linux-arm-v7` CLI is 21.6 MB (same assets). The size of a library-only `.so` is
  **unconfirmed**.

**Integration.** There are no official Android or Java bindings. Settee would write JNI or uniffi bindings
and drive Tokio from blocking reads, and would carry #778's patch (or its own) until upstream takes one.
Of the options, this one builds the most of its own on the least proven base.

## 3. Own jlibtorrent build with a bounded C++ `disk_interface`

**What's exposed today.** jlibtorrent 2.1.3.0 (2026-11-28, libtorrent `f29e8b5`,
[release](https://github.com/frostwire/frostwire-jlibtorrent/releases/tag/release/2.1.3.0)) still
`%ignore`s `session_params::disk_io_constructor` and `default_disk_io_constructor`
([ignores.i L77, L251](https://github.com/frostwire/frostwire-jlibtorrent/blob/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445/swig/includes/ignores.i#L77)).
It offers only `set_{posix,pread,mmap,default}_disk_io_constructor()`
([libtorrent_session_params.i L45-66](https://github.com/frostwire/frostwire-jlibtorrent/blob/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445/swig/includes/libtorrent_session_params.i#L45-L66)).
A fork would add one more such setter that installs its own constructor. That's a few lines of SWIG plus
the C++ class.

**Size of `disk_interface` (libtorrent `f29e8b5`).**
- 19 pure virtuals in a 446-line header: `new_torrent`, `async_read`, `async_write`, `async_hash`,
  `async_hash2`, `async_check_files`, `async_clear_piece` and so on
  ([disk_interface.hpp L195-375](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/include/libtorrent/disk_interface.hpp#L195-L375)).
- Models to follow: `posix_disk_io.cpp` is 436 lines
  ([src](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/src/posix_disk_io.cpp)).
  The official `examples/custom_storage.cpp` is a 313-line unbounded `std::map` store
  ([src](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/examples/custom_storage.cpp)).

**Forgetting a piece is the hard part.**
- A failed disk read for a peer's request makes libtorrent send that peer `DontHave` plus a reject. It
  posts `file_error_alert` and only disconnects after 100 failures in a row
  ([peer_connection.cpp L5706-5723](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/src/peer_connection.cpp#L5706-L5723)).
  So peers can be told, one at a time, by returning an error. But libtorrent still believes it has the
  piece, and won't fetch it again for a seek back.
- Un-having needs `piece_picker::we_dont_have`, which is in the internal `aux_` headers
  ([piece_picker.hpp L255](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/include/libtorrent/aux_/piece_picker.hpp#L255)).
  The only way in is `torrent_handle::native_handle()`, whose `aux::torrent` "is not only eligible for
  changing ABI across minor versions … its layout is also dependent on build configuration"
  ([torrent_handle.hpp L1466-1473](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/include/libtorrent/torrent_handle.hpp#L1466-L1473)).
  A fork builds libtorrent and the glue together, so the ABI is fine. The API can still change under it
  from one release to the next.
- `we_dont_have` alone doesn't undo everything `torrent::we_have` did. Per-file progress has no per-piece
  undo (`file_progress` only has `init`/`clear`/`update`,
  [file_progress.hpp L41-58](https://github.com/arvidn/libtorrent/blob/f29e8b53368ea475a36d9d293d063b61f82bfb59/include/libtorrent/aux_/file_progress.hpp#L41-L58)),
  and finished/seeding state isn't reversed either. That's the accounting arvidn listed in #5086. Doing it
  properly means a libtorrent patch, plus `write_dont_have` to every peer.

**Examples found (2026, both GPL-3.0 streaming apps, read only):**
- **TorrServer-LT** puts TorrServer on libtorrent. It has a 500-line `disk_interface`
  ([lt_disk_io.cpp](https://github.com/trinity-aml/TorrServer-LT/blob/60b14010ca56371c266fbd8fd63a85fd069b070c/server/lt/lt_disk_io.cpp)).
  On eviction it posts `set_piece_priority` + `picker().we_dont_have()` to the network thread through
  `native_handle()`, which needs a static libtorrent built with internals
  ([lt_shim.cpp L31-47, L1053-1090](https://github.com/trinity-aml/TorrServer-LT/blob/60b14010ca56371c266fbd8fd63a85fd069b070c/server/lt/lt_shim.cpp#L1053-L1090)).
  For the race window it zero-fills peer reads rather than return an error, because an error "makes
  libtorrent treat it as disk corruption and pause playback"
  ([lt_disk_io.cpp L225-238](https://github.com/trinity-aml/TorrServer-LT/blob/60b14010ca56371c266fbd8fd63a85fd069b070c/server/lt/lt_disk_io.cpp#L225-L238)).
  That would mean sending peers bad data, which arvidn warns gets you banned. The 2.1 code above only
  pauses on errors from writes and from other jobs, not peer reads, so I couldn't confirm their reason.
  The README says it runs on `armeabi-v7a` and `arm64-v8a` "(Termux or similar shell)", and that seeking
  back into evicted regions is verified. Six stars.
- **Opal** keeps a 313-line memory store in front of the default disk I/O. It returns an error for a
  missing read, and uses `force_recheck` to discard abandoned partial pieces
  ([torrent_memory.hpp L67-86, L225-238](https://github.com/debpalash/Opal/blob/b107cba8a102d8e13e539d3ea3d4bd8c6db7513e/src/torrent_memory.hpp#L67-L86)).
  How it fetches again after a seek back is **unconfirmed**.
- Elementum's memory storage is still libtorrent RC_1_1 only
  ([Makefile L46](https://github.com/ElementumOrg/libtorrent-go/blob/9bc4688d65605b5ea42bca2c638619d3452b4160/Makefile#L46)).

**A smaller variant (my inference, not tried).** Keep libtorrent's POSIX storage and add only a patched
`torrent_handle::forget_piece()`: picker un-have, `DontHave` to peers, file progress, state. Free the bytes
with `fallocate(PUNCH_HOLE)`. ADR 0013 found punching holes failed only because pieces stayed claimed, and
says the Stick's ext4 supports it. This replaces the custom `disk_interface` with a libtorrent patch of
perhaps 50–150 lines (**estimate**). It's also the shape arvidn sketched, so it might be accepted upstream.

**Build and maintenance.**
- jlibtorrent builds Android inside Docker: NDK r27d, API 26, Boost and OpenSSL from source, SWIG 4.3.1,
  libdatachannel for WebTorrent
  ([build-android-arm.sh](https://github.com/frostwire/frostwire-jlibtorrent/blob/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445/swig/build-android-arm.sh);
  [BUILD_MANUAL.md L113-130](https://github.com/frostwire/frostwire-jlibtorrent/blob/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445/BUILD_MANUAL.md#L113-L130)).
  It needs an x86_64 host ("Android NDK tools are x86_64 only",
  [L212, L243](https://github.com/frostwire/frostwire-jlibtorrent/blob/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445/BUILD_MANUAL.md#L212)).
  The owner's Apple-silicon Mac would build through emulation, or in GitHub Actions.
- FrostWire released four times between 2026-10-31 and 2026-11-28. A fork either rebases on each release
  (CVE fixes included) or falls behind.
- Settee would publish its own AAR, so ADR 0012's "from FrostWire's Maven" goes. The APK size stays about
  the same.

## 4. libtorrent4j

It's the same SWIG approach: `%ignore libtorrent::session_params::disk_io_constructor`, offering only the
posix/default setters, and directors only for alert/listener callbacks
([session_params.i L7, L39-46](https://github.com/aldenml/libtorrent4j/blob/da7d2403f06a0939bc2c51a88e67a6c4a85512ef/swig/libtorrent/session_params.i#L7);
[libtorrent.i L275-278](https://github.com/aldenml/libtorrent4j/blob/da7d2403f06a0939bc2c51a88e67a6c4a85512ef/swig/libtorrent.i#L275-L278)).
Its last release was v2.1.0-39 on 2026-02-07 ([releases](https://github.com/aldenml/libtorrent4j/releases)).
It offers nothing jlibtorrent doesn't.

## 5. Others checked

- **cenkalti/rain** (Go, MIT, v2.5.2 on 2026-11-28): "Sequential downloading for streaming", but
  "Selective downloading" (and uTP) are intentionally missing
  ([README L30, L203-216](https://github.com/cenkalti/rain/blob/v2.5.2/README.md?plain=1#L203-L216)).
  Its storage is file-level (`Open(name, size)`) with no piece completion hook
  ([storage.go](https://github.com/cenkalti/rain/blob/v2.5.2/storage/storage.go)). Ruled out.
- **Bt** (pure JVM): no release since 2021 (ADR 0012). Not re-checked.
- I found no maintained JVM-native engine with pluggable piece storage.

## Comparison

| | anacrolix + gomobile | librqbit + JNI | jlibtorrent fork | ADR 0013 (stay) |
|---|---|---|---|---|
| Evict a verified piece | **Yes, public API** | No (patch proposed, #778) | Internal API, or a libtorrent patch | Never needed: delete a whole copy |
| One swarm for the film | Yes | Yes, once patched | Yes | No: two sessions around each switch |
| Peers told | No `DontHave`; requesters get disconnected (use `NoUpload`) | No | `DontHave` per failed read; to every peer only with a patch | A paused or deleted copy simply leaves |
| Seek back anywhere | Fetches again | Fetches again, once patched | Fetches again | Fetches again past `backBytes` |
| Room needed | Budget only (hundreds of MB) | Same | Same | ~1.6 GiB free (ADR 0013) |
| Streaming picker | Readahead + priorities | 32 MB lookahead | libtorrent deadlines | libtorrent deadlines |
| armeabi-v7a confidence | 386 compile-only in CI; Gopeed ships v7a | Tier 2; 32-bit `off_t` bug fixed Oct 2026 | Same libtorrent as today | Shipping today |
| APK / memory | Unmeasured; Go GC beside ART | Unmeasured | ≈ today | Today, plus a 2nd session (unmeasured) |
| New build tooling | Go 1.27, gomobile, NDK | Rust, cargo-ndk, own bindings | Docker x86_64, Boost, OpenSSL, SWIG | None |
| Ongoing cost | Bump a Go module | Carry a patch to a one-maintainer crate | Rebase a native fork on each release | None beyond ADR 0013's code |
| Licence | MPL-2.0 (GPL-compatible) | Apache-2.0 | MIT / BSD-3 | Unchanged |

## Recommendation

1. **Build ADR 0013 now.** It's the only option measured on the Stick: 20 minutes with two switches and no
   waits in a healthy swarm, and a whole 8.6 GB film in a weak one. It needs no new toolchain or fork. Its
   costs are known: about 1.6 GiB free, shared bandwidth around a switch, and a second session.
2. **If one swarm and a small footprint become worth a dependency change, spike anacrolix first.** It's the
   only engine where eviction is designed in and needs no fork. Budget a throwaway gomobile shim with a
   per-piece-file store and `NoUpload`, and measure on the Stick:
   - APK and extracted `.so` size per ABI;
   - RSS during playback;
   - the weak-swarm stall count against the two copies.

   The open question is whether anacrolix streams as well as libtorrent's deadline picker on a line that
   barely keeps up. TorrServer's patched 2019-era fork hints it may not.
3. **Fork jlibtorrent only if anacrolix streams worse.** If so, prefer the smaller variant: a
   `forget_piece()` patch over POSIX storage plus hole punching. Offer it upstream, since arvidn has
   described the same call. That's less custom C++ than a whole `disk_interface`, but it's still a native
   fork rebuilt on every jlibtorrent release.
4. **Don't pick librqbit yet.** Look again if #778 or something like it is merged.

## Not established

- APK size and memory of a gomobile anacrolix build on `armeabi-v7a`, and of a librqbit `.so`.
- Whether anacrolix's choke logic keeps a peer from requesting an evicted piece under `NoUpload`.
- How anacrolix's streaming compares with libtorrent deadlines in a weak swarm. No published measurement found.
- TorrServer-LT's claim that a peer-read error pauses the torrent, which the 2.1 code read here doesn't show.
- Opal's path for fetching again after a seek back.

## Sources

Specs and docs: [BEP 54](https://www.bittorrent.org/beps/bep_0054.html) ·
[libtorrent streaming](https://www.libtorrent.org/streaming.html) ·
[MPL 2.0 FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/) ·
[Rust platform support](https://doc.rust-lang.org/rustc/platform-support.html) ·
[Go GC guide](https://go.dev/doc/gc-guide) ·
[Android 10 exec restriction](https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission)

Code (pinned): [anacrolix/torrent v1.64.0](https://github.com/anacrolix/torrent/tree/v1.64.0) ·
[rqbit v9.1.0](https://github.com/ikatson/rqbit/tree/v9.1.0) ·
[libtorrent f29e8b5](https://github.com/arvidn/libtorrent/tree/f29e8b53368ea475a36d9d293d063b61f82bfb59) ·
[jlibtorrent release/2.1.3.0](https://github.com/frostwire/frostwire-jlibtorrent/tree/7244c7f4f5d9e3a0e1dc2ee47cd5b2b605256445) ·
[libtorrent4j da7d240](https://github.com/aldenml/libtorrent4j/tree/da7d2403f06a0939bc2c51a88e67a6c4a85512ef) ·
[golang/mobile 4769911](https://github.com/golang/mobile/tree/47699113848a04683c3cfbb7d60fec5e30bff5f1) ·
[TorrServer cfefc6c](https://github.com/YouROK/TorrServer/tree/cfefc6c99699471d96d781fe3a3e30f300fc56a5) ·
[TorrServe 6b2f8d4](https://github.com/YouROK/TorrServe/tree/6b2f8d40230ec06b738d7fa070726a43e069ae2a) ·
[TorrServer-LT 60b1401](https://github.com/trinity-aml/TorrServer-LT/tree/60b14010ca56371c266fbd8fd63a85fd069b070c) ·
[Opal b107cba](https://github.com/debpalash/Opal/tree/b107cba8a102d8e13e539d3ea3d4bd8c6db7513e) ·
[Gopeed 96732b5](https://github.com/GopeedLab/gopeed/tree/96732b5725e2b3c45b1bcb49a024b08a8c0bd9c2) ·
[rain v2.5.2](https://github.com/cenkalti/rain/tree/v2.5.2) ·
[Elementum libtorrent-go 9bc4688](https://github.com/ElementumOrg/libtorrent-go/tree/9bc4688d65605b5ea42bca2c638619d3452b4160)

Issues: [libtorrent#5086](https://github.com/arvidn/libtorrent/issues/5086) ·
[libtorrent#5260](https://github.com/arvidn/libtorrent/issues/5260) ·
[rqbit#778](https://github.com/ikatson/rqbit/issues/778) · [rqbit#518](https://github.com/ikatson/rqbit/issues/518) ·
[TorrServer#968](https://github.com/YouROK/TorrServer/issues/968) · [#953](https://github.com/YouROK/TorrServer/issues/953) ·
[#832](https://github.com/YouROK/TorrServer/issues/832) · [anacrolix#483](https://github.com/anacrolix/torrent/issues/483)
