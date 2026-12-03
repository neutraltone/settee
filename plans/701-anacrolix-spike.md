# #701 spike: build plan for anacrolix/torrent behind `TorrentEngine`

Throwaway. It lives on `prototype/701-anacrolix` and is never merged. The ticket says "no tests", so there's no
TDD here. There are two smoke checks (step 2 and step 4) so the Stick evening isn't spent finding crashes.
The verdict comes from the four marks in #701, measured on the Stick.

## Decisions the plan rests on

1. **Branch off `prototype/686-torrent-window`, not `main`.** One APK then carries both engines: the two
   copies (jlibtorrent) and anacrolix. On the evening you switch engines with a property, and nothing gets
   reinstalled. That matters because the `.pr` slot is shared (one install at a time), and because "same
   swarm, same evening" means switching quickly between runs.
2. **Choose the engine with a `debug.` system property** that the shell can set without root:
   `adb shell setprop debug.settee.torrent anacrolix`, then force-stop. `ServiceLocator.torrentEngine` reads
   it once, through `android.os.SystemProperties.get` by reflection (a greylisted hidden API, allowed on API
   28). Unset means jlibtorrent. Fallback if Fire OS refuses the property: a hidden row in Settings › Torrents.
3. **Bind the engine in-process with gomobile.** No exec'd binary (Android 10+ forbids it) and no local HTTP
   port (ADR 0012).
4. **The bounded storage is ours, kept small.** It keeps one file per piece under
   `cacheDir/torrents/<infohash>/`. Completion is held in memory only, because everything is deleted on
   `stop()`. Nothing in it comes from TorrServer or any other player (clean-room rule). Only anacrolix's own
   docs and source are read.
5. **One anacrolix `Client` per torrent**, made in `start()` and closed in `stop()`. This mirrors ADR 0012's
   "one session per torrent", so nothing listens between plays.
6. **The AAR isn't committed.** `tools/anacrolix-spike/build.sh` writes it to `app/libs/anacrolix.aar`, and
   that path is git-ignored on the branch. A binary that size shouldn't sit in history, even on a branch.

## Step 0: toolchain (asks before installing anything)

None of this is on the Mac yet:

- Go **1.27 or later**, because anacrolix v1.64.0's `go.mod` asks for 1.27 (`brew install go`; check `go version`).
- gomobile, pinned:
  `go install golang.org/x/mobile/cmd/gomobile@<commit> && go install golang.org/x/mobile/cmd/gobind@<commit> && gomobile init`.
- The Android NDK. jlibtorrent builds with r27d, so use the same: `sdkmanager "ndk;27.3.13750724"` (check the
  exact r27d build number in `sdkmanager --list`). Set `ANDROID_NDK_HOME`.

None of it goes into CI: the branch never opens a PR.

**Installed 2026-12-01:**

- Go 1.27.4 (Homebrew).
- gomobile and gobind at `golang.org/x/mobile v0.0.0-20261117202452-47699113848a`, in `$(go env GOPATH)/bin`.
  That's the same commit the research doc read.
- NDK r27d (`27.3.13750724`), in `/opt/homebrew/share/android-commandlinetools/ndk/`. The SDK is Homebrew's
  (`local.properties` `sdk.dir`), not `~/Library/Android/sdk`.

None of the three is on the shell's path or environment by default, so `build.sh` sets them:

```bash
export PATH="$(go env GOPATH)/bin:$PATH"
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.3.13750724
```

A test bind of a one-function package (`-androidapi 26`, both ARM targets) took 12 s. Its `libgojni.so`
was about 750 KB compressed per ABI: the Go runtime's floor, before anacrolix.

## Step 1: the Go wrapper (`tools/anacrolix-spike/`, a Go module)

`go.mod` pins `github.com/anacrolix/torrent v1.64.0`. Package `spike` (gomobile names the Java class after it).
gomobile only bridges basic types, `string`, `[]byte`, and structs or interfaces made of those, so the API is
flat:

```go
type Config struct {
    Dir            string // cacheDir/torrents
    AheadBytes     int64  // window ahead of the read position (start: 256 MiB, as #686)
    BehindBytes    int64  // kept behind it, for a short skip back (start: 64 MiB)
    UrgentBytes    int64  // reader readahead, fetched first (start: 16 MiB)
    MaxConns       int    // TorrentEngineConfig.connectionsLimit (40)
    MemoryLimitMiB int    // debug.SetMemoryLimit (GOMEMLIMIT); start 48
}

type Status struct {
    State          int    // 0 idle, 1 connecting, 2 ready, 3 failed
    Peers          int
    FileSize       int64
    BytesPerSecond int64  // -1 until measured
    Failure        string // TorrentFailure name when failed
    Detail         string
    HeldBytes      int64  // what the store holds on disk now
    GoHeapBytes    int64  // runtime.MemStats.HeapInuse, for the log
    GoSysBytes     int64  // runtime.MemStats.Sys
}

func NewEngine(c *Config) *Engine
func (e *Engine) Start(infoHash string, fileIndex int /* -1 = largest */, trackers string /* \n-separated */) error
func (e *Engine) Status() *Status
// Blocks at most timeoutMillis. Returns the bytes read (empty at the end of the file) or ErrNotYet when the
// time ran out first. Kotlin loops on ErrNotYet, so Thread.interrupt and stop() are noticed between tries.
func (e *Engine) Read(position int64, max int, timeoutMillis int) ([]byte, error)
func (e *Engine) Stop()
```

- **Reads.** One `File.NewReader()` for the chosen file, behind a mutex. It seeks only when `position`
  differs from where the reader is, then calls `ReadContext` with a deadline context. Returning a new slice
  costs one copy. That's cheaper than finding out how gomobile handles writes into a Java `byte[]` passed
  in. **Check:** whether gomobile copies `[]byte` results or hands them over, in `golang.org/x/mobile/bind/seq`.
- **Interrupts.** A Java thread blocked inside Go can't be interrupted, hence the short timeout loop rather
  than one long blocking call.
- **Client config.** `NoUpload = true` (a peer asking for an evicted piece gets disconnected, as the
  research found). `Seed = false`. DHT on. `ListenPort = 0`. `EstablishedConnsPerTorrent = MaxConns`.
  WebTorrent and webseeds off. No UPnP, to match ADR 0012. `DefaultStorage` = our store.
- **Which file.** Wait for `t.GotInfo()`. Take `fileIndex`, or else the largest file, and leave every other
  file unwanted. Never call `DownloadAll`: only the reader and our priorities make anything wanted.
- **Failures, as `LibtorrentEngine` words them:**
  - no info within 60 s → `START_TIMED_OUT` if any peer was seen, `NOBODY_SHARING` if none;
  - the room (`TorrentCache.room()`, passed in by Kotlin) below `AheadBytes + BehindBytes + 64 MiB` →
    `NOT_ENOUGH_SPACE`. File size no longer matters: that's the point;
  - anything else → `ENGINE_ERROR` with the error text as the detail.
- **Rate.** `BytesReadUsefulData` from `t.Stats()`, sampled every second, averaged over 5 s.

### The store (`storage.ClientImpl` → `TorrentImpl` → `PieceImpl`)

- `WriteAt` and `ReadAt` go to the piece's file, `<dir>/<infohash>/<index>`, created on first write.
- `MarkComplete` and `MarkNotComplete` flip an in-memory bit. `Completion()` answers from that bit,
  `Ok: true`.
- **Evicting a piece:** delete its file, clear its bit, then `t.Piece(i).UpdateCompletion()`, so the client
  wants it again if the reader comes back.
- **Eviction runs on its own goroutine** every 500 ms, never inside `WriteAt` or `MarkComplete`.
  `UpdateCompletion` takes the client lock, and calling it from a storage callback is where a deadlock waits.
  TorrServer's open issue #832 shows that trap. Read the issue for the symptom; don't read its code.
- **Policy:** with `r` as the reader's piece,
  1. evict every complete piece before `r - behind`;
  2. if `HeldBytes` is still over `AheadBytes + BehindBytes + slack`, evict complete pieces after
     `r + ahead`, farthest first;
  3. never evict `[r, r + ahead]`, and never a piece a read is waiting on.

  Incomplete pieces' partial files count towards `HeldBytes` too.
- **Logging:** every eviction is logged with when and where, so a refetch can be matched against it:
  `Evicted piece N (read piece R)` and `Refetching piece N, evicted M s ago`.

### Priorities

- The reader's readahead is `UrgentBytes`. anacrolix gives those pieces its top priorities.
- Every 500 ms, from the eviction goroutine: give `PiecePriorityNormal` to pieces from the urgent edge to
  `r + ahead`, and `PiecePriorityNone` to every other piece the window has moved past.
- **Check in anacrolix's source:** how the reader-derived priority and `Piece.SetPriority` combine. The
  expectation is the higher of the two (`torrent.piecePriority` / `reader.go`). If not, set the urgent
  pieces by hand too.
- **Record whether stock anacrolix needed help** (#701 asks). Run once with readahead alone and no Normal
  band, and compare the read waits.

## Step 2: smoke check on the Mac (half an hour, before any Android work)

`tools/anacrolix-spike/cmd/smoke`: a `main` that uses the same `Engine` on a legal public torrent, such as one
of the Blender Foundation's open films. It reads the largest file sequentially at about 1 MB/s with a small
window (`Ahead` 32 MiB, `Behind` 8 MiB), then seeks back 200 MiB. It should show:

- `HeldBytes` levelling off near the window rather than climbing;
- evictions behind the read position;
- the seek back logging refetches and then reading on.

Then compile-check 32-bit: `GOOS=linux GOARCH=arm GOARM=7 go build ./...` and `GOARCH=386 go vet ./...`.

### Result (2026-12-01): passed

Ubuntu 24.04.4 live server ISO (3,247 MiB, 256 KiB pieces) instead of a Blender film: Sintel is 129 MB,
too short for a 200 MiB seek back, and the films are thinly seeded. `go run ./cmd/smoke -torrent … -dir …`
with the defaults above (Ahead 32, Behind 8, Urgent 4 MiB, 1 MB/s, read 400 MiB, back 200, read 100).

- **Ready in 10 s**, 8 peers at first, 50 (the cap) within a minute.
- **The store held 39 MiB for the whole forward read**, Ahead plus Behind, against a budget of 104 MiB
  (window + 64 MiB slack). It never climbed.
- **1,932 pieces evicted** behind the read position, each 32 pieces (8 MiB) back.
- **Seeking back 200 MiB refetched every piece** it then read (526 after the seek, the first 1 s after it)
  and read on. Held rose to 79–80 MiB: the old window ahead stays until the store is over budget, as
  designed.
- **Waits:** 5.0 s before the seek (most of it the first second), 2.0 s after it, at a pace that left the
  swarm idle most of the time. Not mark 2's weak swarm, just proof that waits are counted.
- **Go heap 14–33 MiB, Go sys 30–47 MiB** on the Mac (arm64, 64-bit). Mark 3 is measured on the Stick.
- 32-bit ARM build and 386 vet pass.

**Found: stray refetches behind the read position.** Three times in the forward read, a piece came back
9–23 s after it was evicted, while the reader was 30+ MiB past it (piece 393 evicted at read piece 427,
written again at 511). Nothing asks for those pieces (no reader, no band, priority none), so it is most
likely a late chunk from a peer that was asked for it earlier: once the piece is evicted it isn't complete
any more, so anacrolix writes the chunk instead of dropping it. The store then holds a partial piece it
never evicts, because it only evicts complete ones. Held didn't move (one 16 KiB chunk each), so it doesn't
matter for the spike, but #698 built on anacrolix would also evict partial pieces outside the window that
haven't been written to for a minute.

## Step 3: AAR and Kotlin

**Build:** `tools/anacrolix-spike/build.sh`. It passes `-tags nosqlite,nowebtorrent,noboltdb`,
`-ldflags="-w -s -checklinkname=0"` and `-javapkg app.opentv` to `gomobile bind`, for `android/arm` and
`android/arm64` at API 26, and writes `app/libs/anacrolix.aar`. Why each flag is there: see "Found while
building step 1".

**`app/build.gradle.kts`:**

- add `implementation(files("libs/anacrolix.aar"))`;
- `useLegacyPackaging` is already on, so `libgojni.so` is compressed and only the box's ABI is extracted;
- add `lib/x86*/libgojni.so` to the `jniLibs.excludes` beside jlibtorrent's;
- R8: `-keep class go.** { *; }` and `-keep class app.opentv.spike.** { *; }`, because gomobile's glue is
  found by name from JNI.

**`player/torrent/AnacrolixEngine.kt` (about 200 lines, GPL header):**

- `start` → `Engine.start` on a single-thread executor. A coroutine polls `Status()` every 500 ms into the
  `StateFlow<TorrentStatus>`.
- `read` loops `Engine.read(position, length, 250)`. On `ErrNotYet` it checks `Thread.interrupted()`
  (throwing `InterruptedIOException`) and a failed or idle status (throwing `TorrentReadException`). It copies
  the slice into `buffer`. An empty slice at the end of the file returns -1.
- `stop` → `Engine.stop()`, then `TorrentCache.clearLeftovers()`.
- Below API 26 → `Failed(UNSUPPORTED_DEVICE)`, as `LibtorrentEngine` does. For parity only: gomobile itself
  could go lower.

**Logging, tag `TorrentSpike` for both engines, in the #686 log's format so one script reads both runs:**

- `Read waited N ms at piece P`: every wait of 500 ms or more, timed in Kotlin around `read`. Add the same
  line to the #686 engine, logged whether or not it's windowed.
- Every 10 s: `Disk: held X MiB, free Y MiB, peers N, rate R KiB/s, read piece P`. For anacrolix, also
  `go heap H MiB, go sys S MiB`.
- `Evicted …` and `Refetching …` from the Go side. gomobile sends Go's stderr to logcat as `GoLog`; route
  the wrapper's log through it, or through a Kotlin callback interface if `GoLog` is awkward to filter.

**`ServiceLocator.torrentEngine`:** read `debug.settee.torrent`. `anacrolix` gives `AnacrolixEngine(torrentCache)`,
anything else `LibtorrentEngine`. Log which one it picked at start-up.

**`TorrentCache.roomFor`:** under anacrolix, true for any size once the room covers the window, so the picker
offers films bigger than the room. The #686 branch already relaxes this for the two copies; check that it
keys off the right engine.

### As built (2026-12-01)

- `AnacrolixEngine` passes the #686 window, Ahead 256 MiB and Behind 256 MiB (`windowAheadBytes`,
  `windowBackBytes`), so both engines keep the same stretch; Urgent (the reader's readahead) is 16 MiB and
  connections are `connectionsLimit` (40). No Go memory limit: mark 3 measures Go's default.
- Two property values: `anacrolix`, and `anacrolix-readahead` for run 6. Anything else, or unset, is the two
  copies. `ServiceLocator` logs `TorrentSpike: Engine: …` when it picks.
- The Disk line comes from Go only (`GoLog`, prefixed `TorrentSpike:`); Kotlin logs `Read waited N ms at
  M MiB` under `TorrentSpike`. The #686 engine keeps its `TorrentWindow` tag and now logs `Read waited`
  windowed or not, so run 5 is measured too. The logcat filter in step 5 already takes both tags.
- `TorrentCache.roomForWindow` under anacrolix needs one window plus slack (576 MiB), not two (1,088 MiB).
- gomobile may hand back null for Go's nil slice; Kotlin treats null and empty the same.

## Step 4: smoke check on the emulator

An arm64 TV emulator on Apple silicon: play a big public torrent for 5 minutes, seek forward, seek back, then
leave the player. Check that:

- the cache folder empties on leaving;
- `Read waited` lines and evictions appear;
- nothing crashes in `GoLog`.

That's 64-bit only. The 32-bit run is the Stick's.

### Result (2026-12-01): partly run; the Mac was too short of memory to finish

**Setup.** No legal public video torrent has peers without web seeds (archive.org's Tears of Steel found
nobody in 60 s with web seeds off), so the Mac shares its own: `cmd/seed` seeds a synthetic 30-minute
1080p H.264 test video (ffmpeg `testsrc2`, 1,316 MiB, 1 MiB pieces) at about 3 MB/s, and the magnet
names it as `tr=peer:10.0.2.2:42069`, which the Go `Start` now adds as a known peer. A debug hook opens
the player on a magnet: `adb shell am start -n uk.neutraltone.settee.debug/app.opentv.MainActivity --es
spike_magnet '<magnet>'`. It turns Torrents on and plays it as the made-up film -701 ("Spike test"),
since the emulator's catalogue has no films. Debug build, so R8's keep rules aren't tested yet.

**What ran (about 30 s of playback before the emulator froze):**

- `debug.settee.torrent` works: `Engine: anacrolix` at start-up, no root needed (emulator; Fire OS still
  to see).
- File list from the seeder in 0.02 s and reads under way within 3 s; the picture, its timer and the 30:00 duration drew.
- Go heap 3–4 MiB, Go sys 17 MiB on arm64 at 4 MB/s. No panic, no `AndroidRuntime` error.

**Found:**

- **`libgojni.so` needed `libc++_shared.so`,** which the APK doesn't carry: `dlopen failed`, so the engine
  reported `UNSUPPORTED_DEVICE`. The cause was anacrolix's uTP: `go-utp` uses C++ libutp through cgo by
  default. `build.sh` now adds `purego_utp` for the pure-Go uTP; the library then needs only liblog,
  libandroid, libdl and libc. Size barely moved: 5,425,162 + 5,183,040 B, **10.1 MiB** compressed. (Had
  we shipped libc++ instead, mark 4 would have had about 1 MiB more against it per ABI.)
- **The AAR declared API 26 and the app's minSdk is 24,** so the manifest merge refused it. `build.sh`
  builds at API 24; `AnacrolixEngine` still refuses below 26, as `LibtorrentEngine` does.
- **Deleting everything behind the read position fights the player's probe.** This MP4 keeps its index at
  the end: the player read at 1,315 MiB, the engine deleted piece 0 because it was now behind, and the
  player came straight back to 0 and fetched it again. Eviction now deletes outside the window only while
  the store is over budget, farthest first, so a probe's pieces stay until room is needed. The store
  levels off at the budget (Ahead + Behind + 64 MiB, 576 MiB on the Stick) rather than the window.
  Re-run of the Mac smoke check with it: held climbs to the budget (104 MiB) and stays there, 1,826
  evictions, 517 refetches after the seek back, waits 1.0 s before and 2.0 s after. It peaked at 106 MiB
  just after the seek, because eviction runs every 500 ms and the refetch burst lands between runs; the
  check now allows one tick (8 MiB) over.

**Not yet seen on the emulator:** eviction under the budget, a seek forward and back, and the cache
folder emptying on leaving. The emulator froze twice (`detected a hanging thread 'QEMU2 main loop'`)
with swap at 11 of 12 GB from other sessions' builds. To finish: boot `settee_tv` when the Mac is
quieter, `cmd/seed` the test video, open it with the hook above, seek to about 20:00 and back to 5:00,
then Back out and `run-as uk.neutraltone.settee.debug ls cache/torrents`.

**Retry (2026-12-01, evening):** swap was down to 7.6 of 9.2 GB, but the emulator hung at boot four
times running, each time straight after `Vulkan emulation initialized`. qemu's resident memory stayed
at about 110 MB, so Android itself never started, and the app wasn't involved. It hung the same with
the default graphics, `-gpu swiftshader_indirect`, `-gpu swangle_indirect`, and with a cold boot
(`-no-snapshot`). Given up on the emulator. The three unchecked behaviours move to the Stick
evening, where the first film checks them before any measuring: held levels off at 576 MiB in the
`Disk` lines, a seek forward and back plays, and `cache/torrents` is empty after Back.

**Last try (2026-12-02), passed.** After a Mac restart the emulator booted in 14 s (headless,
`-no-window -no-snapshot -gpu swiftshader_indirect`, 2 GB). The test video was regenerated (same
recipe, 1,288 MiB) and shared at about 3.7 MB/s.

- **Playing forward:** the store grew to 540 MiB, then the download paused (rate 0) with 256 MiB held
  ahead of the read position, as the window says. Reads waited 1–6 s each early on: ExoPlayer reads
  faster than the 3.7 MB/s seeder, so it keeps catching up with the download. That's the seeder's
  cap, not the engine.
- **Seek forward, 1:15 → about 21:00 (56 fast-forward presses):** the picture played at 21:23. The
  first read waited 3.8 s. Held stayed at 575 MiB against a budget of 576, evicting from piece 0
  upward (farthest first): 127 pieces by 45 s after the seek. No refetches.
- **Seek back to about 5:00 (68 rewind presses):** the picture played at 5:17. Only 2 refetches
  (pieces 193–194, evicted 7 s before), because most of that stretch was still held from the first
  play. One read waited 1 s, then the download paused again with the window full.
- **Back:** "Torrent stopping" from both sides, and `cache/torrents` was empty straight away.
- Go heap 3–5 MiB and Go sys 17 MiB throughout.

So the earlier hangs were the Mac's state, not the emulator setup. Nothing is left from step 4. The
Stick evening still starts with a quick look at the same three things, since this was the debug build
and R8's keep rules are untested.

## Step 5: the evening on the Stick

**Run it with the wizard:** `~/Projects/opentv-701-anacrolix/tools/anacrolix-spike/evening.sh`. It asks for the
three magnet links once, then does each run's adb work (engine, log, memory readings, timing, the cache
check) and tells you when to use the remote. It skips runs that already have a log, and writes
`~/701-summary.txt` at the end. The rest of this section is what it does.

Ask before any `adb` key press, because the Stick may be in use. Install the `.pr` build only, never the real
install, and check the installed build's hash first, since the slot is shared.

**Before:**

- `adb shell df /data`;
- `adb shell getprop ro.product.cpu.abilist`;
- `adb shell dumpsys package uk.neutraltone.settee.pr | grep -i abi`, to confirm it runs `armeabi-v7a`.

**Two torrents, chosen before the evening:** a healthy one (25–35 peers) and a weak one (about 10), both 1080p
films well past the room. Play each with both engines, alternating which engine goes first, to spread out
the evening's drift:

| Run | Swarm | Engine | What |
|---|---|---|---|
| 1 | weak | two copies | play 30 min, then skip back past the window |
| 2 | weak | anacrolix | the same, from the same start |
| 3 | healthy | anacrolix | **play to the end** (bigger than the room, and 32-bit stable over a whole film) |
| 4 | healthy | two copies | play 30 min |
| 5 | small film that fits | two copies | 5 min: memory of one libtorrent session (mark 3's baseline) |
| 6 | weak | anacrolix, readahead only | 30 min: did stock anacrolix need the Normal band? |

**During each run:**

- `adb logcat -v time -s 'TorrentSpike:*' 'TorrentWindow:*' 'GoLog:*' 'TorrentEngine:*' 'AndroidRuntime:E' 'DEBUG:*' 'libc:F' > ~/701-runN.log`
  (the last three catch a crash: a native SIGBUS or a Go panic's abort logs there, not under `GoLog`);
- memory as #669 measured it: `dumpsys meminfo uk.neutraltone.settee.pr` (TOTAL PSS, Native Heap, and Other
  mmap, where Go's heap shows up) at Home before, at start-up, after 5 minutes, and after a seek forward.

**After:**

- APK size: `unzip -lv app-release.apk | grep -E 'libgojni|libjlibtorrent'`, compressed and uncompressed per ABI;
- size on the Stick: the extracted `libgojni.so` under `pm path`'s `lib/arm/`, if the shell can list it,
  else `dumpsys diskstats`.

**Summarising:** a short script, `tools/anacrolix-spike/summarise.py` on the branch, reads each log and gives:
waits of 500 ms or more, total waited, evictions, refetches, peak held, peak Go heap, peers over time, and
whether it reached the end.

### Ready for the evening (2026-12-02)

- **The build:** `app/build/outputs/apk/release/app-release.apk` on the branch, `uk.neutraltone.settee.pr`,
  28.6 MiB. R8 keeps the Go bridge: on the emulator it loaded `libgojni.so`, played the test torrent at
  about 4 MB/s with the window and eviction as in the debug build, and stopped on Back. Its very first
  run, straight after boot and install, crawled (0–70 KiB/s, 29 s waits) while the emulator was busy
  with the new install. The debug build and a second release run were both fine at once, so that was the
  emulator. If the first run on the Stick crawls too, run it again before reading anything into it.
- **Mark 4, measured from this APK:** `libgojni.so` is 4.90 MiB (armeabi-v7a) + 4.69 MiB (arm64-v8a)
  compressed, **9.59 MiB**, against `libjlibtorrent.so`'s 5.10 + 5.92 = **11.02 MiB**. Uncompressed:
  12.66 + 13.10 MiB against 13.53 + 16.60. gomobile's Java side (`go.*`, `app.opentv.spike.*`) is a few
  small classes; dex growth wasn't measured separately, since that needs a release build without the AAR.
- **`stick.sh`** (`tools/anacrolix-spike/`) does each adb step in one command, on the `.pr` install only:
  `check` (model, ABIs, free space, whether the installed `.pr` is this build), `install`, `engine
  libtorrent|anacrolix|anacrolix-readahead` (sets the property, checks Fire OS took it, force-stops),
  `log N`, `mem N LABEL`, `open '<magnet>'` and `size`. No key presses.
- **`summarise.py`** reads either engine's log, `-v time` or `-v threadtime`: waits of 500 ms or more and
  their total, the five longest, skip backs (two copies), evictions, refetches, peak held, peak Go heap,
  peers over time, how far it read, and any crash or failure lines.
- **The cache emptying:** a release build isn't debuggable, so `run-as` can't list `cache/torrents`.
  Compare `stick.sh check`'s free space before the run and after Back instead.
- **Still needed on the night:** the Stick connected through a Terminal.app adb server (it wasn't after
  the Mac restarted); the two torrents, a healthy one and a weak one, both 1080p and bigger than the
  free space `stick.sh check` shows; and a small one that fits, for run 5.
- **The Stick, checked (2026-12-02):** AFTSS, API 28, `armeabi-v7a,armeabi` only, and the `.pr` install
  runs `armeabi-v7a`, so the evening measures the 32-bit Go build. 922 MB RAM, 277 MB free at Home.
  `/data` has **2.8 GB free** of 4.9 GB, so "bigger than the room" means films over about 3 GB. Fire OS
  lets the shell set `debug.settee.torrent` (set and cleared again), so the hidden Settings row isn't
  needed. The shell can't list `/data/app`, so the size on the Stick comes from `dumpsys diskstats`.
  The `.pr` slot held another branch's build (1.7.0, installed 2026-11-30), not this one.

## Step 6: the verdict, against #701's marks

| Mark | Reading | Pass if |
|---|---|---|
| 1. Bigger than the room plays to the end | run 3 reached the end, no `GoLog` panic or SIGBUS | yes |
| 2. Weak swarm waits | run 2's total waited vs run 1's | anacrolix ≤ two copies |
| 3. Memory | anacrolix TOTAL PSS at 5 min (run 2) vs run 5 | within 50 MB |
| 4. APK | `libgojni.so` compressed, both ABIs, plus dex growth | ≤ 11 MiB (jlibtorrent's) |

Also write down for the record:

- what `NoUpload` costs. Peers choke non-uploaders, so compare peers and rate against the two copies, which
  seed at 128 KiB/s;
- whether the readahead-only run needed the Normal band;
- whether `-checklinkname=0` was needed;
- the skip back's wait in both engines.

**Then:**

- **anacrolix wins:** write ADR 0014, superseding ADR 0012's library and ADR 0013's two copies, and rewrite
  #698 around deleting played pieces. The real build then needs Go, gomobile and the NDK in CI (a
  `build.yml` change) and a decision on committing the AAR or building it in CI.
- **anacrolix loses:** add a "Measured against anacrolix" line to ADR 0013 with these readings, put #698's
  decisions in, and build #698 as the two copies.

Either way, post the readings table on #701.

### Readings, 2026-12-02 (runs unattended, `tools/anacrolix-spike/unattended.py`)

Film: 2,801 MiB, about 3 Mbps; room about 2.4 GiB. One seeder on the Mac, over weak Wi-Fi. Weak = capped at 1.3x the film's rate.

| Mark | Reading | Result |
|---|---|---|
| 1. Plays to the end | run 3: 2 h film, 2,800 of 2,801 MiB read, 1,113 evictions, 576 MiB held at most, no crash | pass |
| 2. Weak-swarm waits | run 1 (two copies) 978 s; run 2 (anacrolix) 1,082 s, of which 19 s came after the rewind | miss by 11% (9% without the rewind) |
| 3. Memory, 5 min | run 2 118.5 MB; run 5 100.6 MB | pass, +17.9 MB |
| 4. APK | 9.59 MiB vs 11.02 MiB | pass |

- Run 6 (readahead only, no Normal band): 560 s of waits, 125.2 MB (+24.6). Picked after seeing the results, and
  run once. It has not played to the end, and run 6 had no rewind. 43% less waiting than run 1.
- How far the reads got before the rewind: run 1 504 MiB, run 2 548 MiB, run 6 556 MiB.
  Total waits are not the same as time frozen on screen: the player's buffer hides some. Frozen time wasn't measured.
- Healthy: run 4 (two copies) waited 64 s in 11 min; run 3 (anacrolix) 53 s in 2 h. Both only in the first minutes.
- Run 2 downloaded far-ahead pieces at the expense of the next ones: that fits its waits, but wasn't proved.
- Skip back past the window: run 2 refetched 1 piece, waits after it 19 s. Run 1: none after its rewind.
- Limits: one seeder, each run once, synthetic film, no real swarm, so nothing about `NoUpload` in one.
  #701's "about 10" and "25-35" peers weren't met.

## Size of the job

- Go: about 300 lines (wrapper, store, eviction, priorities) plus about 80 for the smoke check.
- Kotlin: about 200 for the engine, plus 20 lines of wiring and logging on top of #686.
- Toolchain and first AAR build: an hour or two, with the most risk in gomobile and the NDK on Apple silicon.
- Then the Stick evening, which is yours.

## Found while building step 1 (2026-12-01)

- **Priorities combine as hoped.** `Piece.purePriority` raises to the highest of file, reader (Now and
  Readahead) and the piece's own priority (`piece.go`, v1.64.0). The Normal band set with
  `Piece.SetPriority` sits under the reader's readahead without fighting it.
- **`-checklinkname=0` is needed.** Without it the link fails:
  `github.com/wlynxg/anet: invalid reference to net.zoneCache`.
- **Build tags matter for size.** With `nosqlite` alone, `libgojni.so` was 6.93 MB (armeabi-v7a) + 6.70 MB
  (arm64-v8a) compressed, 13.0 MiB, over mark 4. pion/webrtc comes in for WebTorrent even when it's turned
  off. With `nosqlite,nowebtorrent,noboltdb`, it's 5.43 MB + 5.21 MB, about **10.1 MiB**, under jlibtorrent's
  11 MiB. Extracted, it's 13.3 MB for armeabi-v7a, against jlibtorrent's 14.2 MB. These are AAR sizes; step 5
  measures the APK.
- **Package name.** `-javapkg app.opentv` gives `app.opentv.spike.{Engine,Config,Status}`. Passing
  `app.opentv.spike` doubles it.
- **`go mod tidy` drops gomobile** unless it's a tool directive: `go get -tool golang.org/x/mobile/cmd/gobind@…`.
- **A read that races an eviction** fails in the store, and anacrolix's reader retries after resyncing
  completion (`reader.readAt`). The store marks a piece not complete before it deletes the file, so a race
  never reads a half-deleted piece as good data.
- **Partly fetched pieces are never deleted.** anacrolix tracks their dirty chunks, and pulling the file
  from under it would fail the hash check, and a failed hash can get the peers that sent it banned. They
  count towards `HeldBytes`.

## Still to find out while building

- How gomobile hands over `[]byte` results.
- Whether a choked peer can still request an evicted piece under `NoUpload` (the research left this open).
  Watch for `"peer requested piece we don't have"` in `GoLog`.
- Whether Fire OS lets the shell set `debug.settee.torrent`. If not, use the hidden Settings row.

### Repeat readings, 2026-12-02/03 (runs 7, 8, 9)

- **Run 7 (readahead only, weak) is invalid.** Settee's 15-second first-frame limit fired at the start, so nothing
  was read from 21:57:58 to 22:07:25. Playback then started again (UI sounds at 22:07:08 suggest a remote).
  Its 237 s of waits and 91 MB can't be scored. The script's check missed it; it now stops when the start
  screenshot has no picture.
- **Run 8 (two copies, weak):** 1,158 s of waits. Run 1 was 978 s, so two copies vary by 18% between runs,
  more than run 2's 11% miss.
- **Run 9 (readahead only, uncapped, whole film):** reached the end, 1,113 evictions, 576 MiB held at most, no
  crash. 2,996 s of waits against run 3's 53 s. It took about 126 min for 122.5 min of film, so about 3 min
  frozen; run 3 had almost none. Wi-Fi may have been slower late on; not separated. 5 min memory 146.4 MB,
  +45.8 over run 5: a pass, narrowly.

### Weak-swarm repeats, 2026-12-03 (runs 10, 11)

Rule set before these runs: average of two against the two copies' average; within 10% is a tie.

| Engine | Waits, s | Average |
|---|---|---|
| two copies (runs 1, 8) | 978, 1,158 | 1,068 |
| anacrolix (runs 2, 11) | 1,082, 984 | 1,033: passes by 3%, so a tie |
| anacrolix, readahead only (runs 6, 10) | 560, 643 | 602: 44% less |

- 5 min memory: run 11 108.1 MB (+7.6), run 10 134.4 MB (+33.8). Both under +50.
- After the rewind: run 10 waited 5 s, run 11 38 s (7 refetches). No crash in either.
- Not comparable with a real swarm: one seeder, weak Wi-Fi, two runs each.
- Recommendation: anacrolix with the Normal band. Mark 2 is a tie, the other three pass. The final call is the owner's.
