# Loading screens and blocked viewers: why Back from an episode waits, and what to change

Research notes, 2026-12-09. Questions: why does Back from a playing episode show a dark screen with
"Loading…" for 30 s to a minute on the viewer's Fire TV Stick (AFTSS, Fire OS 7 / API 28, 1 GB)? And
across the app, where does the viewer wait on the network or on whole-catalogue work before anything
shows, and what do the primary sources recommend instead?

Code claims cite `file:line` in this checkout (branch `fix/462-web-page-wording`, at `b023e592`). Other
claims link to Android, AndroidX, Coil or Amazon primary sources. Nothing was run on the Stick. The
diagnosis comes from reading the code, so the ranking is a hypothesis. Each cause comes with the
evidence that would confirm or rule it out. Where a source is secondary, or a claim wasn't verified at
source level, the notes say so.

> **Stale line numbers.** `b023e592` was 123 commits behind `main` when this was written. Rechecked
> against `main` the same day: the diagnosis and most recommendations still hold, but `loadHomeFeeds` is
> now keyed by fingerprints (#693, #753), `TitleIndex` reads in pages after writes settle (#582), and
> Live shows the guide skeleton rather than "Loading your channels" when channels are stored (#581). See
> the correction on #756. Issues #756–#767 track the changes.

## Summary

1. **The "Loading…" is `LoadingDetail`** (`app/src/main/java/app/opentv/ui/vod/DetailHero.kt:165-171`).
   It's the only full-screen loading state that shows text in quiet type on the plain background. The
   players' waiting state is the `AerialTv` animation with no visible text
   (`ui/vod/VodPlayerScreen.kt:578-588`). So the viewer is looking at the **series page** being built
   from nothing, not at the player closing.
2. **The series page keeps nothing across the player.** All of its state lives in `remember`
   (`ui/vod/SeriesDetailScreen.kt:41-45`). NavHost composes only the visible entry, so the page is
   disposed while the player covers it. On Back, `LaunchedEffect` runs `VodViewModel.openShow` again
   from scratch (`SeriesDetailScreen.kt:47-53`). `VodViewModel` is scoped to the activity
   (`MainActivity.kt:333`), so the entry's own `ViewModelStore` isn't used and no page state is cached.
3. **The page can wait on the provider before it shows.** For a show whose stored row isn't "enriched"
   (no backdrop, cast or genre: `data/repo/CatalogRepository.kt:564`), `openSeries` calls
   `get_series_info` *before* it emits the series (`CatalogRepository.kt:508-529`). That call uses the
   catalogue client's 15 s connect and 60 s read timeouts (`core/ServiceLocator.kt:105-110`). A slow
   or stalled panel therefore gives almost exactly the reported 30-60 s. **Most likely cause for the
   shows it affects.**
4. **Even with the series in hand, the page waits for every button before drawing**
   (`SeriesDetailScreen.kt:101-109`, `142-152`): the episodes, the main action, the status, the
   Versions and the Favourites. Those are five or more separate Room reads, and they compete with a
   burst of work that leaving the player sets off at the same moment:
   - The main shell is composed again behind the page (`KeptShell.kt:86-88`).
   - Home's rows restart because `homeKeptLive` turns on (`KeepHomeLive.kt:26-33`,
     `ui/OpenTvViewModels.kt:1771-1806`).
   - The Movies or Shows tab re-runs `loadHomeFeeds`, which can read every movie *and* every series row
     with `SELECT *` (`ui/vod/VodBrowse.kt:98-101`, `177-180`; `OpenTvViewModels.kt:1153`, `1185`).
   - The final progress save invalidates every `playback_positions` observer.

   All Room work goes through one shared, bounded executor. Under a catalogue refresh or the EPG
   matcher, writes also queue for SQLite's single writer. **Likely the reason the delay is long rather
   than a second or two, and the one that would hit enriched shows too.**
5. **Releasing the player and process death are unlikely causes.** `ExoPlayer.release()` is bounded by
   `DEFAULT_RELEASE_TIMEOUT_MS = 500`. A process killed while in the foreground would come back to
   Who's watching? or Home, not to the series page.
6. **The biggest wins:**
   - Show the series page from Room at once, never behind a network call (offline-first: "Present
     users with local data immediately").
   - Keep the page's last state in a ViewModel scoped to its back stack entry, so Back draws instantly
     and then revalidates.
   - Stop the shell and Home work that restarts in the same instant.
   - Give interactive provider calls short, cancellable timeouts.
   - Give Room reads their own executor, so a long write or heavy Flow can't starve a screen.

## The back-from-episode path, step by step

### 1. Back in the player

- `BackHandler { backStep()() }` (`ui/vod/VodPlayerScreen.kt:481`). The first Back hides the controls
  if they're showing (`:465-479`), the next calls `onBack`.
- `onBack` is defined in `MainActivity.kt:541-549`. It launches a coroutine that reads
  `catalog.episode(id)` and `catalog.seriesOf(episode)` (two suspend Room reads) and then calls
  `navController.leaveVodPlayer(entry, titlePage)`.
- `titlePageFor` maps an episode to `series/{id}` (`BackNavigation.kt:82-88`). `leaveVodPlayer`
  (`BackNavigation.kt:106-115`) pops if the series page is directly under the player. Otherwise it
  navigates to the series page in place of the player, for example when the episode started from
  Home's Continue Watching. **Either way a fresh `SeriesDetailScreen` composition is created.** One
  consequence: from Continue Watching, Back lands on the show's page, not on Home. The viewer's "previous
  screen" may be that page, which is worth confirming with her (see Open questions).
- If the two Room reads were starved, the player would stay on screen still showing video, not a dark
  "Loading…". So this step is not the symptom.

### 2. The player is disposed

- `onDispose` (`VodPlayerScreen.kt:172-181`) launches `saveProgress()` under `NonCancellable` (a Room
  upsert to `playback_positions`), then calls `controller.release()` on the main thread, which is
  `ExoPlayer.release()` (`player/PlayerController.kt:629-633`).
- Media3 documents `DEFAULT_RELEASE_TIMEOUT_MS = 500` for how long release blocks the calling thread
  before giving up
  ([ExoPlayer reference](https://developer.android.com/reference/androidx/media3/exoplayer/ExoPlayer)).
  No `setReleaseTimeoutMs` override exists (`grep` over `player/` finds none). So release costs at most
  about half a second of main thread. It can add a dropped frame or two, but not 30 s.
- The position write invalidates every Room Flow over `playback_positions`: `episodeStatuses`,
  `seriesMainAction`, `titleStatus.series`, Home's `cards.played`, Continue Watching. Room re-runs a
  query "whenever any row in the table is updated, regardless of whether that row is in the result set"
  ([Room async queries](https://developer.android.com/training/data-storage/room/async-queries)).

### 3. Navigation and the kept shell

- `KeptShell` composes the main screen beside the NavHost whenever the top route isn't a player
  (`KeptShell.kt:86-88`, `isPlayerRoute` at `:116`). Under the player it was let go. With the series
  page now on top, the **whole main screen (Home, or the tab it was on) is composed and measured again**.
  It isn't placed (`placedOnlyIf`, `:211-214`), but it is composed and measured, so its lazy rows
  compose their visible items and their effects run.
- `KeepHomeLive` sets `homeKeptLive = true` as soon as the top route is not Main and not a player
  (`KeepHomeLive.kt:26-33`). That starts Home's whole `rows` pipeline through `WhileDrawnOrKeptLive`
  (`OpenTvViewModels.kt:1771-1806`): `viewerLibrary.home()`, two Recently Added flows through
  `TitleIndex`, Favourites, favourite channels with now-on guide reads, the Live Preview, and Because
  you watched. If the episode just became Watched, that last one recomputes More like this, which
  "reads every title sharing a genre" (`OpenTvViewModels.kt:1588-1590`).
- If the shell's tab is Movies or Shows, `LaunchedEffect(Unit)` calls `loadHomeFeeds()` again
  (`VodBrowse.kt:98-101`, `177-180`). It always runs the fingerprint and history reads. When the key
  changed (a show newly started, a new order of recently watched shows, a refresh), it reads **every
  movie and every series row with `SELECT *`** (`OpenTvViewModels.kt:1153`, `1185`; queries
  `ALL_MOVIES` / `ALL_SERIES` at `data/db/Daos.kt:1949-1952`). On a large catalogue that's many MB of
  objects on a heap of roughly 128 MB (the heap figure is from `docs/ARCHITECTURE.md`'s note on
  `CatalogueList`), so expect GC pauses that hit the UI thread too.

### 4. The series page

`SeriesDetailScreen` (`ui/vod/SeriesDetailScreen.kt`):

1. `series` is null, so it draws `LoadingDetail()` (`:55-57`).
2. `viewModel.openShow(seriesId).collect` (`:47-53` → `OpenTvViewModels.kt:1290-1307`) collects
   `catalogRepository.openSeries(id)` (`CatalogRepository.kt:491-534`, on `Dispatchers.IO`):
   - It reads `seriesDao.byId` and `sourceDao.byId`.
   - **Enriched Xtream series:** it emits the stored row first (`shownFirst`, `:508-509`), then asks
     the panel.
   - **Not enriched:** it calls `fetchSeries(panel, …)` first (`:510-515`). That's a blocking OkHttp
     `execute()` (`data/remote/XtreamApi.kt:357-375`) with a 15 s connect, 60 s read and 5 min call
     timeout, plus `retryOnConnectionFailure` (`ServiceLocator.kt:103-111`). If it finds details, it
     then **writes** them (`saveLookedUp`, `:523`) before emitting. A write waits for SQLite's writer,
     which a refresh may hold for a whole batch; the code says so itself at `CatalogRepository.kt:459-460`.
   - Then, in a build with a TMDB key, it may ask TMDB (`:533`), but only after the first emit.
   - The OkHttp call isn't cancelled when the coroutine is: `execute()` inside
     `withContext(Dispatchers.IO)` keeps running after the viewer leaves the page.
3. Once `series` is set, `ShowPage` still draws `LoadingDetail` until `ready` (`:101-109`), which
   needs **all** of the following:
   - `read`: `showEpisodes`, which waits for `versionsOf`. That can wait up to 3 s for `TitleIndex`'s
     first grouping (`data/repo/TitleIndex.kt:167`), then `observeEpisodes` for each Version.
   - `status`: `titleStatus.series`, a `positions.observeKind` read.
   - `action`: `seriesMainAction`, another `positions.observeKind` read.
   - `versions`: `pageVersions`, which calls `vodQualities.pageFor`. That's several reads
     (`data/repo/VodQualities.kt:212-224`).
   - `favourites`: the activity-scoped `favouriteSeries`. Its last value survives
     `WhileSubscribed(5_000)`, because only `replayExpirationMillis` would drop it, and the default
     keeps it.
   - If no episodes are stored yet, also `noEpisodes`. That only arrives when `openShow` completes,
     meaning after every Version's panel fetch *and* TMDB (`OpenTvViewModels.kt:1302-1306`). For Back
     from an episode, episodes are stored, so this branch shouldn't apply.

### Ranked causes

| # | Cause | Why it fits | How to confirm |
|---|---|---|---|
| 1 | **The page waits on `get_series_info` for a show whose row isn't enriched** (`CatalogRepository.kt:508-529`), behind 15 s / 60 s timeouts | Gives 30-60 s on its own when the panel is slow. Explains "sometimes, for some shows". Also happens when the page opens from Shows, not just on Back | (a) Open the same show from the Shows tab: if the first open is just as slow, it's this. (b) `adb logcat -s CatalogRepository:W` shows `Series info failed for series … : SocketTimeoutException` after a timeout. (c) Pull the plug on the network: a not-enriched page should then show fast (connect fails at once), an enriched one is unchanged. (d) Add a temporary `Log.i` with `SystemClock.elapsedRealtime()` around `fetchSeries` and the first `emit` |
| 2 | **Contention for Room and CPU at the moment of return**: shell recompose, Home rows restart, `loadHomeFeeds` full-table reads, position-save invalidations, `TitleIndex` re-reads (`observeVersionRows` over the whole table, `TitleIndex.kt:83-87`) | The `ready` gate needs 5+ reads. With Room's default executor shared and bounded, and the Stick's 4 slow cores, those reads queue behind heavy ones | `adb shell top -H -p $(pidof uk.neutraltone.settee)` during the wait: look for `arch_disk_io_*` and `DefaultDispatch` threads pegged. A Perfetto system trace (Android 9 has the System Tracing app, [on-device tracing](https://developer.android.com/topic/performance/tracing/on-device); whether Fire OS 7 ships it is unverified). A temporary timing log for each `ready` input |
| 3 | **SQLite writer held by a catalogue refresh, the EPG sync or the guide matcher**, so writes on the path queue: `saveLookedUp`, `storeEpisodes`, the position save. Each holds one of the shared executor's threads while it waits | Movies and series are "still decoded inside their transaction" (`docs/ARCHITECTURE.md`, Defensive parsing). The matcher writes per channel for minutes (`docs/PERFORMANCE.md`). A blocked writer only blocks reads if it starves the executor, which needs several blocked tasks at once (see the caveat below) | `adb logcat -s CatalogueRefresh:* SyncWorker:* EpgRepository:*` around the event. Does it happen soon after launch (launch refresh, `OpenTvApp.kt:143-149`) or after a 6-hourly `SyncWorker` (`data/work/SyncWorker.kt:74`)? |
| 4 | The episode started from Continue Watching, so the series page is new (`BackNavigation.kt:112-114`) | Same path as 1-3: a new page is built either way | The answer to Open question 3 |
| 5 | Process death during playback | Very unlikely: a foreground app is the last thing lmkd kills ([Manage app memory](https://developer.android.com/topic/performance/memory/manage-app-memory), "Monitor low memory kills"). A restored process would show Who's watching? or Home (`MainActivity.kt:326-371`), not the series page | `adb logcat -b events \| grep -E 'am_proc_died\|am_kill\|am_proc_start'` around the event |
| 6 | `ExoPlayer.release()` blocking the main thread | Bounded at 500 ms by default | A frame gap of 0.5 s or less in `dumpsys gfxinfo`, never 30 s |

**Caveat on cause 3 (not verified at source).** The Room `Builder` docs say that with no executor set,
"a default Executor will be used [that] allocates and shares threads amongst Architecture Components
libraries" ([RoomDatabase.Builder](https://developer.android.com/reference/androidx/room/RoomDatabase.Builder)).
AndroidX's `DefaultTaskExecutor` builds that disk-IO pool as `Executors.newFixedThreadPool(4, …)` with
threads named `arch_disk_io_*`
([source](https://android.googlesource.com/platform/frameworks/support/+/refs/heads/androidx-main/arch/core/core-runtime/src/main/java/androidx/arch/core/executor/DefaultTaskExecutor.java)).
I didn't trace Room 2.8.5's source to confirm that suspend DAO calls and Flows in compatibility mode
(no `SQLiteDriver`) run on that pool, or how a transaction occupies it. The thread names in a
`top -H` capture would settle it. `OpenTvDatabase.build` sets no executor
(`data/db/OpenTvDatabase.kt:402-424`).

## Where viewers wait today, by screen

| Screen | Gate | What it waits for | Shows stale data meanwhile? |
|---|---|---|---|
| App start | `DatabaseGate` (`MainActivity.kt:132-148`), then plain background until sources and Profiles load (`:350-353`) | Database open, two small reads | Background only. Usually a frame or two, per the code comment |
| Home | `state ?: return` (`ui/HomeScreen.kt:81`) | Every row's first value, combined (`OpenTvViewModels.kt:1702-1735`), including guide reads and `TitleIndex` | **No.** After a player, the value is reset to null on purpose (`STOP_AND_RESET_REPLAY_CACHE`, `:1800`; reasoning at `:1764-1769`, #192), so Home draws nothing until every row is fresh |
| Live guide | `Loading(isSyncing)` while rows are empty (`ui/channels/LiveScreen.kt:259-266`) | A sync in progress, the catalogue check, or the guide build | Partly. Rows retain their last value through `WhileSubscribed(5_000)` (`OpenTvViewModels.kt:586`), but "Loading your channels" shows whenever a sync runs and rows are empty |
| Movies / Shows | `VodEmpty.Loading` when there's no For you content and a VOD load is running (`VodBrowse.kt:138`, `217`). Category grid `null` until built (`OpenTvViewModels.kt:1446-1464`) | VOD download (first run in the process, more than 12 h old) | Yes for For you. The grid parses every name in the category off the main thread |
| Series page | `LoadingDetail` twice (`SeriesDetailScreen.kt:56-57`, `106-108`) | Possibly the panel, then 5+ reads | **No.** It's rebuilt from nothing every time |
| Movie page | `LoadingDetail` until `movieDetail` returns (`ui/vod/MovieDetail.kt:89-117`) | For a not-enriched film: `get_vod_info`, and **TMDB if due**, and a write (`CatalogRepository.kt:442-470`) | **No.** Every network step comes before the first draw |
| Players | `AerialTv` while the Quality resolves or buffers | Stream start | n/a |

Other loads worth knowing about:

- **`TitleIndex`** observes `SELECT id, sourceId, name, tmdbId, year, categoryId FROM series` (and
  `movies`) over the whole table. That re-runs on every write to those tables (`Daos.kt:1102`, `1370`),
  including each 200-title TMDB batch and every `saveLookedUp`. A hash check skips regrouping when
  nothing changed, but the read itself still allocates every row.
- **`loadHomeFeeds`** reads whole tables with `SELECT *` when its key changes. It's triggered from
  composition, so on every new composition of the Movies or Shows tab, not on a schedule.
- **Coil** (`OpenTvApp.kt:54-68`) is set to `maxSizePercent(0.25)`. Coil 2.7's own default is 0.20, or
  0.15 on a device that reports `isLowRamDevice`, applied to `memoryClass`
  ([Coil 2.7.0 Utils.kt](https://raw.githubusercontent.com/coil-kt/coil/2.7.0/coil-base/src/main/java/coil/util/Utils.kt)).
  So Settee asks for more than Coil would give a low-RAM device. The disk cache is 256 MB. Coil
  registers `ComponentCallbacks2` and passes trim levels to its memory cache
  ([SystemCallbacks.kt](https://raw.githubusercontent.com/coil-kt/coil/2.7.0/coil-base/src/main/java/coil/util/SystemCallbacks.kt)).
  But Android's guide says Coil and Glide "don't clear their full memory caches on
  `TRIM_MEMORY_UI_HIDDEN` by default"
  ([Manage app memory](https://developer.android.com/topic/performance/memory/manage-app-memory)).
  Settee has no `onTrimMemory` of its own (`grep` finds none).
- **Baseline profile** (`app/src/main/generated/baselineProfiles/baseline-prof.txt`, last changed
  `b2e2d45a`, 2026-11-10). It has no entries for `ui/vod/SeriesDetailKt`, `SeriesDetailScreenKt`,
  `VodPlayerScreenKt` or `KeptShellKt`. It still lists 231 lines for the old `VodDetailScreensKt`. So the
  series page and the episode player run unprofiled code until ART compiles them. Per `CLAUDE.md` and
  `docs/PERFORMANCE.md`, that's for the next release's regeneration, not an ordinary PR. There's no
  `startup-prof.txt`. Startup Profiles improve DEX layout and are "usually between 15% and 30% faster
  than with Baseline Profiles alone" for startup
  ([DEX layout optimizations](https://developer.android.com/topic/performance/baselineprofiles/dex-layout-optimizations)).

## Recommended changes

Ranked by viewer impact against effort. Every item names the code it would change and the source that
supports it.

### 1. Never let the series or movie page wait on the network to draw (high impact, low effort)

- **Change:**
  - In `CatalogRepository.seriesDetails` (`:498-534`), always emit the stored row before calling
    `fetchSeries`, whether enriched or not, and emit again if the panel fills anything in.
  - In `movieDetail` (`:442-470`), turn the one-shot `suspend` into a `Flow` that emits the stored row
    first.
  - In `SeriesDetailScreen` (`:101-109`), base `ready` on stored data only: the series row plus stored
    episodes. A Version pill can fade in later, or the page can show without it.
- **Why:** Offline-first apps should "Present users with local data immediately instead of waiting for
  the first network call to complete or fail", and "The domain and UI layers of the app must never
  communicate directly with the network layer"; reads come from the local source as a `Flow`
  ([Build an offline-first app](https://developer.android.com/topic/architecture/data-layer/offline-first)).
- **Trade-off:** the page may draw once without a backdrop and gain it later. ADR / `LOOK.md` decisions
  on buttons arriving one by one (`SeriesDetailScreen.kt:135-141`) need revisiting. Keeping only the
  *primary* button waiting on stored data is a middle ground.

### 2. Keep the page's last state across the player (high impact, medium effort)

- **Change:** build a `SeriesPageViewModel` with `viewModel()` inside `composable(Routes.SERIES_DETAIL)`
  (`MainActivity.kt:495-504`), so it's owned by that `NavBackStackEntry`. Move `series`, `read`,
  `action`, `status`, `versions` and `suggestions` into one `StateFlow` built with
  `stateIn(viewModelScope, WhileSubscribed(5_000), …)`. Keep the default `replayExpirationMillis` so the
  last value is replayed on return. Revalidate in the background (stale-while-revalidate). Same for
  `MovieDetailScreen`.
- **Why:**
  - An entry's `ViewModelStore` is "valid for the lifetime of the destination on the back stack", and
    its ViewModels are cleared only when it's popped
    ([Navigation, programmatic](https://developer.android.com/guide/navigation/use-graph/programmatic)).
  - NavHost composes only `visibleEntries`, so `remember` state of a covered entry is gone
    ([NavHost.kt](https://android.googlesource.com/platform/frameworks/support/+/refs/heads/androidx-main/navigation/navigation-compose/src/commonMain/kotlin/androidx/navigation/compose/NavHost.kt);
    `KeptShell.kt:47-49` measured the same thing for Home).
  - ViewModels survive configuration changes but not process death, and "the screen UI state is
    produced again from the data layer" after one
    ([Save UI state in Compose](https://developer.android.com/develop/ui/compose/state-saving)).
  - The recommended pattern is a `StateFlow` with `stateIn` / `WhileSubscribed(5_000)` and an initial
    value ([Lifecycle coroutines](https://developer.android.com/topic/libraries/architecture/coroutines)).
- **Note:** when the page *replaces* the player (Continue Watching), the entry is new and gets nothing
  from this. Item 1 covers that case.

### 3. Don't restart the shell and Home's rows in the same instant (medium-high impact, medium effort)

- **Change:**
  - In `KeepHomeLive` (`KeepHomeLive.kt:26-33`), hold `keptLive` off for a short settle period after a
    player leaves, or until the screen on top reports it's ready.
  - In `KeptShell` (`:86-88`), consider not composing `ShellLayer` until its entry is in
    `visibleEntries`, or deferring it a frame or two after a player.
  - Move `loadHomeFeeds()` out of `LaunchedEffect(Unit)` (`VodBrowse.kt:98-101`, `177-180`) into the
    view model, run it at most once per catalogue change, and replace `SELECT *` (`Daos.kt:1949-1952`)
    with a narrow projection like `VersionRow`.
- **Why:**
  - `LaunchedEffect` runs whenever a composable is in composition, "even if the composable is not
    currently visible to the user"
    ([Lifecycle coroutines](https://developer.android.com/topic/libraries/architecture/coroutines)).
  - Memory churn forces GC that "increase[s] the time to set up frames"
    ([Manage app memory](https://developer.android.com/topic/performance/memory/manage-app-memory)).
- **Trade-off:** this undoes part of #192's "Back finds current rows". The settle delay keeps that for
  the common case: Settings and other non-player screens.

### 4. Give interactive provider calls short, cancellable timeouts (medium impact, low effort)

- **Change:** use a second OkHttp client from `httpClient.newBuilder()` (`ServiceLocator.kt:103-111`)
  for page-open calls: `get_series_info`, `get_vod_info`, TMDB on open. Give it a read timeout of about
  8-10 s, and cancel the `Call` when the coroutine is cancelled, which `execute()` inside
  `withContext(IO)` doesn't do (`XtreamApi.kt:365`). Keep 60 s for catalogue lists. Leaving a page then
  frees the connection, and a panel that hangs costs seconds, not a minute.
- **Why:** Android's guide recommends backoff and retry heuristics for network reads, but always behind
  the local source, never in front of the UI
  ([offline-first](https://developer.android.com/topic/architecture/data-layer/offline-first), "Network
  data source").
- **Unverified:** the exact OkHttp timeout and cancellation behaviour wasn't checked against OkHttp's
  docs here. Check `Call.cancel()` and timeouts in OkHttp's own documentation before implementing.

### 5. Keep Room reads from being starved (medium impact, medium effort; confirm cause 2/3 first)

- **Change:**
  - In `OpenTvDatabase.build` (`data/db/OpenTvDatabase.kt:402-424`), set a dedicated bounded query
    executor, or a query coroutine context, separate from transactions, so long transactions and heavy
    Flows can't use up the threads a screen's reads need.
  - Stage movies and series before their transaction the way live channels already are
    (`docs/ARCHITECTURE.md`, "Defensive parsing"), so the writer isn't held through decoding.
  - Batch the matcher's per-channel updates (`docs/PERFORMANCE.md`).
- **Why:**
  - `setQueryExecutor`: "For best performance the given Executor should be bounded".
  - `setTransactionExecutor`: "If the given Executor is shared then it should be unbounded to avoid the
    possibility of a deadlock", and Room uses at most one transaction thread at a time.
  - `setQueryCoroutineContext` (2.7+) runs "all asynchronous queries and tasks, such as Flow emissions
    and InvalidationTracker notifications"
    ([RoomDatabase.Builder](https://developer.android.com/reference/androidx/room/RoomDatabase.Builder)).
  - WAL is already on (`OpenTvDatabase.kt:404-406`), so readers aren't blocked by the writer at the
    SQLite level. Only executor starvation would make them wait.

### 6. Let Home draw its last rows rather than nothing (medium impact, medium effort)

- **Change:** in `WhileDrawnOrKeptLive` (`OpenTvViewModels.kt:1790-1806`), stop with `STOP` rather than
  `STOP_AND_RESET_REPLAY_CACHE`. Deal with #192's concern (highlighting a card about to move) in focus
  handling instead: hold the highlight until the first fresh emission, or key it by title rather than
  position.
- **Alternative:** let `rows` emit progressively. Continue Watching and Recently Added first, guide-backed
  rows later. Today `combine` waits for every row's first value (`:1702-1735`).
- **Why:** the offline-first guidance on showing local data at once, as in item 1. Room Flows plus
  `distinctUntilChanged` keep it cheap
  ([Room async queries](https://developer.android.com/training/data-storage/room/async-queries)).

### 7. Memory on a 1 GB Stick (medium impact, low effort)

- **Change:**
  - Drop Coil's `maxSizePercent(0.25)` (`OpenTvApp.kt:57`) to Coil's own default, which follows
    `isLowRamDevice`.
  - Add `onTrimMemory` in `MainActivity` or `OpenTvApp` that clears Coil's memory cache at
    `TRIM_MEMORY_UI_HIDDEN`, and drops other rebuildable caches at `TRIM_MEMORY_BACKGROUND`.
  - Consider a smaller disk cache than 256 MB on a Stick with 8 GB of storage.
- **Why:**
  - "focus exclusively on the `TRIM_MEMORY_UI_HIDDEN` and `TRIM_MEMORY_BACKGROUND` events" and "Coil
    and Glide don't clear their full memory caches on `TRIM_MEMORY_UI_HIDDEN` by default"
    ([Manage app memory](https://developer.android.com/topic/performance/memory/manage-app-memory)).
  - Amazon says lmkd stops backgrounded activities to free memory, and apps should restore from
    `onSaveInstanceState` and handle the stale launch intent
    ([Fire TV general troubleshooting](https://developer.amazon.com/docs/fire-tv/general-troubleshooting-firetv-integration.html)).
    Settee already handles the intent (`MainActivity.kt:161-188`).
  - The Fire TV foreground memory budgets I found (300 MB for 1080p apps) are from an Amazon *blog
    post*, not reference docs: a secondary-grade source, so not relied on here.

### 8. Startup and the profile (low-medium impact, low effort, at release time only)

- **Change:** at the next release's regeneration, add the series page, Back from the episode player and
  the main shell to `BaselineProfileGenerator`. Turn on `includeInStartupProfile` for the cold start
  journey, which produces `startup-prof.txt`.
- **Why:** startup is "usually between 15% and 30% faster than with Baseline Profiles alone", and it
  needs R8, which is on (`app/build.gradle.kts:90`)
  ([DEX layout optimizations](https://developer.android.com/topic/performance/baselineprofiles/dex-layout-optimizations)).
- **Not now:** don't regenerate the profile on an ordinary PR (`CLAUDE.md`).

### 9. Measure before and after (enables everything above)

- **Change:** add temporary `Log.i("SeriesPage", …)` timings with `SystemClock.elapsedRealtime()` at:
  - Back pressed
  - `onDispose`
  - first `openShow` emit
  - each `ready` input arriving
  - `ready`

  Run the measurement as in `docs/PERFORMANCE.md`, and add a row to its tables for "Back from episode to
  series page".
- **Note:** Paging 3 with Room (`PagingSource` plus `cachedIn(viewModelScope)`,
  [Paging](https://developer.android.com/topic/libraries/architecture/paging/v3-paged-data)) is the
  official answer for very large grids. It isn't needed for this symptom, since the series page lists
  one show's episodes.

## Open questions

1. **Does it happen for every show, or only some?** If only some, check whether those rows lack a
   backdrop, cast and genre (cause 1). Is a TMDB key in her build? Without one, nothing ever fills a row
   the panel left bare.
2. **Is the first open of the same show from Shows also slow?** If yes, the network gate is the cause,
   not anything Back-specific.
3. **Where did the episode start:** the show's page, or Home's Continue Watching? And which screen does
   she mean by "the previous screen"?
4. **Was a refresh or guide sync running?** Was it soon after launch, after a long idle, or around the
   6-hourly worker? Check `logcat -s CatalogueRefresh SyncWorker EpgRepository`.
5. **Room's threads.** Do Room 2.8's suspend DAO calls and Flows in compatibility mode run on the
   4-thread `arch_disk_io` pool, and how does a transaction hold it? Not verified at source level; a
   `top -H` capture answers it on the device.
6. **Low-RAM flag.** Does the AFTSS report `ActivityManager.isLowRamDevice()`? It decides Coil's default
   cache size. Check with `adb shell getprop ro.config.low_ram`.
7. **Tracing on Fire OS 7.** Does Fire OS 7 include Android 9's System Tracing app or `perfetto`, and
   can a release build's own trace sections be captured without `profileable`, which is API 29+?
   Unverified.
