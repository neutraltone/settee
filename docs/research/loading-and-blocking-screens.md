# Loading screens and blocked viewers: why Back from an episode waits, and what to change

Research notes, 2026-12-09, **written against `main` at `c0dcdffb`** (this checkout, branch
`docs/756-loading-research`). Every `path:line` below is valid on that commit; app paths are under
`app/src/main/java/app/opentv/` unless they start with `app/`, `docs/` or `gradle/`. External claims
link their primary source: Android and AndroidX docs and source, Media3, Coil, OkHttp, Okio and
kotlinx.coroutines source at the versions this app uses. Nothing was run on the Stick, and nobody can
reach it now, so the ranking is a hypothesis from reading code and library source. Each cause comes
with the evidence that would confirm or rule it out. What the code or a source doesn't settle is said
plainly.

A first draft of this note was written against an older branch (`b023e592`, 123 commits behind
`main`). Its main diagnosis does not hold on `main`; see "What changed since the first draft".

## Questions

1. On the viewer's Fire TV Stick (AFTSS, Fire OS 7 / API 28, 1 GB), pressing Back from a playing TV
   episode shows a dark screen with small "Loading…" text for 30 s to a minute.
2. Home, Movies, Shows and the series and movie pages are slow to fill in. The aim is for the app to
   stay usable while things load.

**The owner's facts:** only noticed with one show, The Walking Dead, which is the only show being
watched. Episodes are started from Continue Watching on Home. It happened about 15 minutes after a
cold start, with no refresh known to be running.

## Summary

1. **The "Loading…" is `LoadingDetail`** (`ui/vod/DetailHero.kt:145-152`, string `vod_detail_loading`
   at `app/src/main/res/values/strings.xml:685`). Only the series and movie pages draw it
   (`ui/vod/SeriesDetailScreen.kt:74`, `:133`; `ui/vod/MovieDetail.kt:131`). The player's waiting state
   is `AerialTv`, whose text is only a content description (`ui/vod/VodPlayerScreen.kt:590`,
   `ui/design/AerialTv.kt:47-48`). So the viewer is looking at The Walking Dead's page being built.
2. **From Continue Watching, Back always builds a brand-new series page.** The player is replaced by
   the show's page rather than popped (`BackNavigation.kt:114-122`), so nothing from an earlier visit
   survives, whatever the page keeps in its own state.
3. **On `main` the provider can't hold that page for 30-60 s.** A show whose stored row counts as
   enriched is shown before the panel is asked (#326, `data/repo/CatalogRepository.kt:524-525`). A bare
   one waits at most `OPENING_LIMIT`, 10 s (#495, `CatalogRepository.kt:456-510`, `:1099`). The first
   draft's top cause, a page waiting out the 15 s connect and 60 s read timeouts, is gone. The viewer's
   1.9.0 build has both changes.
4. **The Walking Dead's row almost certainly counts as enriched.** `isEnriched` is true once
   `backdropUrl`, `cast` or `genre` is set (`CatalogRepository.kt:587-588`). The series list already
   fills `backdropUrl` from `backdrop_path`, then `cover_big`, then the plain `cover`
   (`data/remote/XtreamApi.kt:230`, `:676-681`). Any show with a poster therefore counts as enriched
   from its first catalogue refresh, before anyone opens it. See "Could the row never count as
   enriched?".
5. **So the 30-60 s is almost certainly local: the page's second gate waiting on Room.** With the
   series in hand, the page still draws `LoadingDetail` until its episodes, main action, status,
   Versions and Favourites are all read (`SeriesDetailScreen.kt:112-135`). That is a chain of about 15
   Room round trips and five new Flow collectors, started at the same moment as Home's whole row
   pipeline behind the page (`KeptShell.kt:91-93`, `KeepHomeLive.kt:25-33`).
6. **Room's source shows how that chain can stall for as long as a write is held** (answer (a) below).
   The database sets no executor (`data/db/OpenTvDatabase.kt:430-450`), so every query, Flow re-run,
   invalidation refresh and trigger sync shares AndroidX's 4-thread `arch_disk_io` pool. A new Flow
   collector syncs Room's triggers with an `IMMEDIATE` transaction on that pool. It parks a thread
   until SQLite's writer is free, and while one sync waits, every other new collector blocks on a lock
   on a pool thread too. Four new collectors during a long write leave no thread for any query. The
   two reads Back itself does (`MainActivity.kt:592-600`) are plain reads, which WAL lets through, so
   the player can close promptly and *then* the page can stall. That matches the symptom.
7. **What could have been writing 15 minutes after a cold start without the owner knowing:** the
   launch guide pass when the guide is over 6 hours old (about 8 minutes of parsing on the Stick for a
   big guide), the film-details pass that every launch starts and that runs for hours on a big
   catalogue, a 6-hourly refresh whose film and show save holds the writer for the whole list, or the
   normaliser catch-up after an app update. Only logs or Sentry can say which.
8. **OkHttp calls aren't cancelled when a page is left** (answer (b)). `execute()` runs on in
   `withContext(Dispatchers.IO)` until the server answers or a timeout fires. The code already works
   around this for the page's own fetch. One place doesn't: the Versions pill's fetch of another copy's
   episodes has a 10 s limit that can't take effect (`data/repo/VodQualities.kt:426-433`). That gate
   can hold the page for up to OkHttp's own limits, but only when the Version being watched is tagged
   4K or 8K on a Stick that can't decode it.
9. **The biggest wins, in order:**
   - Measure Back on the Stick as a Slow Journey (#765), since nobody can reach it.
   - Stop new Room Flows stalling behind a held writer: own query threads, short write transactions
     (#761).
   - Base the page's first draw on stored data only (#757).
   - Don't restart Home's rows at the moment the page needs the database (#759).
   - Fix the ineffective 10 s limit (new).

## The Back-from-episode path on `main`, step by step

### 1. Back in the player

- `BackHandler { backStep()() }` (`ui/vod/VodPlayerScreen.kt:494`). The first press hides the controls
  if they're showing (`:488-492`); the next calls `onBack`.
- `onBack` (`MainActivity.kt:592-600`) launches a coroutine that reads `catalog.episode(id)` and
  `catalog.seriesOf(episode)` (`CatalogRepository.kt:286`, `:291-292`), two suspend Room reads. It then
  calls `navController.leaveVodPlayer(entry, titlePage)`.
- `titlePageFor` maps an episode to `series/{id}` (`BackNavigation.kt:82-88`). `leaveVodPlayer`
  (`BackNavigation.kt:114-122`) pops when the series page is directly under the player. Otherwise it
  navigates to the page in place of the player (`:117-120`), which is the case for Continue Watching.
- Until those two reads finish, the player stays composed and on screen. A "Loading…" screen means
  they finished, so Room was answering plain reads at the moment of Back.

### 2. The player is disposed

- `onDispose` (`VodPlayerScreen.kt:183-191`) launches `saveProgress()` under `NonCancellable`, a suspend
  Room write. It then calls `controller.release()` (`player/PlayerController.kt:757-762`), which calls
  `ExoPlayer.release()`.
- Media3 1.9.0 sets `DEFAULT_RELEASE_TIMEOUT_MS = 500` for how long release may block
  ([ExoPlayer.java:1273](https://github.com/androidx/media/blob/1.9.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/ExoPlayer.java#L1273)),
  and nothing in the app calls `setReleaseTimeoutMs`. So release costs half a second at most.
- The position write invalidates every Flow over `playback_positions`. Room re-runs an observed
  query whenever any row in its table changes, "regardless of whether that" row is in its result
  ([Room async queries](https://developer.android.com/training/data-storage/room/async-queries)).
- Each Flow the player was collecting is removed as it goes. When the last observer of a table goes,
  Room marks its triggers as needing a sync (`needsSync`, see answer (a)).

### 3. Navigation and the kept shell

- With the series page on top, `KeptShell` composes the main screen again beside the NavHost
  (`KeptShell.kt:91-93`; `isPlayerRoute` at `:121`). It is measured but not placed (`placedOnlyIf`,
  `:189`, `:288`), so Home's `state` is collected again (`ui/HomeScreen.kt:98`).
- `KeepHomeLive` sets `homeKeptLive = true` as soon as the top route is neither Main nor a player
  (`KeepHomeLive.kt:25-33`). That starts Home's row pipeline through `WhileDrawnOrKeptLive`
  (`ui/OpenTvViewModels.kt:2269-2271`, `:2366-2385`):
  - `viewerLibrary.home()` (`:1990-1996`)
  - Recently Added for shows and films through `TitleIndex` (`:1999-2016`)
  - Trending (`:2008-2011`)
  - Favourites and favourite channels
  - the Live Preview's arrival
  - Because you watched (`:2031-2048`). If the episode just became Watched, this recomputes More like
    this, which "reads every title sharing a genre" (`:2027-2029`).
- The rows were reset to nothing under the player (`STOP_AND_RESET_REPLAY_CACHE`, `:2376`), so every
  one of them starts with fresh Flow collectors and fresh reads.
- `loadHomeFeeds` does **not** run on this path. Only the Movies and Shows tabs call it
  (`ui/vod/VodBrowse.kt:126`, `:215`), and the viewer's shell is on Home.

### 4. The series page, first gate: the series row

`SeriesDetailScreen` (`ui/vod/SeriesDetailScreen.kt`):

1. All its state is in `remember` (`:44-51`), and the entry is new, so `series` is null and the page
   draws `LoadingDetail` (`:73-74`).
2. `LaunchedEffect` collects `viewModel.openShow(seriesId)` (`:55-68`, `ui/OpenTvViewModels.kt:1548-1598`).
   That collects `CatalogRepository.openSeriesPage` (`CatalogRepository.kt:456-510`):
   - It reads `seriesDao.byId` (`:462`), then starts `openSeries` on the repository's `background`
     scope (`:467-473`, scope at `:177`) and races it against a 10 s clock (`:475-478`).
   - `seriesDetails` (`:513-552`) reads the row and its source (`:515-516`). **For an enriched Xtream
     row it emits at once** (`:524-525`), before `get_series_info`.
   - For a bare row it first fetches (`:526-532`), writes the episodes (`storeEpisodes`, `:703`,
     `:711-726`) and the details (`saveLookedUp`, `:539`), and only then emits (`:545`). If that takes
     over 10 s, `openSeriesPage` emits the stored row instead (`:489-492`).
3. So for The Walking Dead this gate costs three plain Room reads, unless Room is starved.

### 5. The series page, second gate: every button

`ShowPage` draws `LoadingDetail` until `favourites != null && ready` (`SeriesDetailScreen.kt:132-135`).
`ready` needs `status` and then `showButtonsKnown` (`:128-131`, `:171-181`):

| Input | Where | Reads |
|---|---|---|
| `read` | `showEpisodes` (`ui/OpenTvViewModels.kt:1639-1648`) | `versionsOf` (`data/repo/TitleVersions.kt:142-146`), which waits up to 3 s for `TitleIndex`'s first grouping (`data/repo/TitleIndex.kt:118-120`, `:237`); the add-ons source id; then one `observeEpisodes` Flow per Version (`CatalogRepository.kt:271-272`) |
| `status` | `titleStatus.series` (`data/repo/ViewerLibrary.kt:352-360`) | a `positions.observeKind` Flow |
| `action` | `seriesMainAction` (`ViewerLibrary.kt:297-314`) | another `positions.observeKind` Flow |
| `versions` | `pageVersions` (`ui/OpenTvViewModels.kt:1711-1716`) via `VodQualities.pageFor` (`data/repo/VodQualities.kt:91-95`, `:348-363`) | the episode, its series, every episode position, the add-ons source id, each Version's episodes, a category name and the source name, in sequence (`:409-416`). With a 4K-tagged Version, a network fetch too (see answer (b)) |
| `favourites` | `favouriteSeries` (`ui/OpenTvViewModels.kt:1527-1529`) | Already has a value: `WhileSubscribed(5_000)` keeps the last value replayed by default |

Meanwhile `openShow` fetches every other Version's episodes in `viewModelScope`
(`ui/OpenTvViewModels.kt:1563`, `:1604-1617`). Those fetches don't gate the page, but their writes
re-run the episode Flows.

None of this waits on the network for The Walking Dead, unless its Version is tagged 4K. It is a
chain of Room work that needs threads from the shared pool, while Home's rows ask for the same
threads.

## Could the row never count as enriched?

The first draft's follow-up asked whether The Walking Dead's row could fail ever to count as
enriched, which would make every open fetch before showing. On `main`:

- `Series.isEnriched` is `backdropUrl != null || cast != null || genre != null`
  (`CatalogRepository.kt:587-588`).
- The catalogue's `get_series` parse fills all three (`XtreamApi.kt:214-236`). `backdropUrl` falls back
  through `backdrop_path`, `backdrop`, `cover_big` and `cover` (`:230`, `:676-681`). Blank strings and
  a literal `"null"` count as missing (`asStringOrNull`, `:657-658`). A show with any poster URL is
  therefore enriched from its first refresh.
- A refresh never clears these. Series rows are merged over the stored ones, and a looked-up row only
  fills blanks (`data/repo/SeriesDetails.kt:36`; `COALESCE` in the DAO, `data/db/Daos.kt:1160`).
- `get_series_info` fills the same fields from its `info` object (`XtreamApi.kt:273-307`). A panel that
  omits `info`, or sends it as `[]`, gives all nulls (`:277`), and a failed request changes nothing.

So the row stays bare only if the panel sends none of `backdrop_path`, `backdrop`, `cover_big`,
`cover`, `cast`, `actors` and `genre` in **both** `get_series` and `get_series_info`. That means a
show with no poster at all, which the viewer would notice on the card. **Even then, on `main`, the
page waits at most 10 s**, not 30-60 s. Every open asks `get_series_info` anyway, for episodes
(`opening` at `:526`). A bare row changes only whether the page draws before that answer or after it.

A parse failure, or episodes stored without details, can't hold the row back either: `fetchSeries`
catches the failure (`:696-709`), and the row is read and emitted (`:539`, `:545`).

**Unverified:** what this provider actually sends for The Walking Dead. The Stick's database would
settle it, but nobody can reach the Stick.

## (a) How Room 2.8.5 runs this app's queries

The app uses Room 2.8.5 (`gradle/libs.versions.toml:19`) in compatibility mode:
`Room.databaseBuilder` with WAL, no driver and no executor (`data/db/OpenTvDatabase.kt:430-450`).
Its generated DAOs use Room's Kotlin codegen (`performSuspending`, `createFlow`). The sources below
are the published
[room-runtime-android 2.8.5 sources jar](https://dl.google.com/android/maven2/androidx/room/room-runtime-android/2.8.5/room-runtime-android-2.8.5-sources.jar).
The same files are on AOSP at
[`androidx-room-release` commit `b0fa397b`](https://android.googlesource.com/platform/frameworks/support/+/b0fa397b49a0c6614fed04cec9dee0ec01f6b3a3/room/room-runtime/src/),
whose `libraryversions.toml` says `ROOM = "2.8.5"`. Line numbers are the jar's.

### Which threads

- **One pool for everything.** With no executor set, `Builder.build()` sets
  `transactionExecutor = ArchTaskExecutor.getIOThreadExecutor()` and `queryExecutor` to the same
  (`androidMain/.../RoomDatabase.android.kt:1678-1680`).
  - `init()` makes Room's coroutine scope from `queryExecutor.asCoroutineDispatcher()`, and the
    transaction context from a `TransactionExecutor` over the same executor (`:273-281`).
  - `TransactionExecutor` runs one task at a time, handing the next to the pool only when the last
    finishes (`TransactionExecutor.android.kt:28-55`).
- **The pool is 4 threads.** AndroidX `core-runtime` 2.2.0, which room-runtime 2.8.5 requires, builds
  it with `Executors.newFixedThreadPool(4, …)`, threads named `arch_disk_io_N`
  ([sources jar](https://dl.google.com/android/maven2/androidx/arch/core/core-runtime/2.2.0/core-runtime-2.2.0-sources.jar),
  `DefaultTaskExecutor.java:42-53`). It is one process-wide pool (`ArchTaskExecutor.java:46-47`).
  **Unverified:** whether Gradle resolves a newer `core-runtime` here. Gradle wasn't run.
- **Suspend reads** go through `performSuspending` → `compatCoroutineExecute`, which does
  `withContext(getCoroutineContext(inTransaction))` (`androidMain/.../util/DBUtil.android.kt:47-57`,
  `:110-118`). Without a transaction that is the query context, an `arch_disk_io` thread
  (`:126-141`). **Suspend writes** (`inTransaction = true`) get the serial transaction context.
- **Flow queries** are `invalidationTracker.createFlow(…).conflate().map { performSuspending(db, true, …) }`
  (`commonMain/.../coroutines/FlowBuilder.kt:31-38`), so each re-run is a read on the same pool.
- **Transactions** (`withTransaction`, `@Transaction suspend`) take the serial executor's turn plus one
  pool thread, held in `runBlocking` for the whole block, suspensions included
  (`RoomDatabase.android.kt:2054`, `:2076-2104`).
- **`useReaderConnection` plus a transaction** goes the same way. It switches to the query context with
  `RoomExternalOperationElement` (`commonMain/.../RoomDatabase.kt:470-473`). The pass-through pool then
  hands the transaction to `compatTransactionCoroutineExecute`, which runs it through
  `withTransactionContext` (`RoomDatabase.android.kt:2183-2191`; `PassthroughConnectionPool.kt:49-60`,
  `:109-117`). `TitleIndex`'s paged read is one of these (`data/repo/TitleIndex.kt:310-317`), so each
  regroup takes the serial transaction turn for the whole read, and every suspend write waits behind
  it.

### Where a held writer stalls the pool

- **Compatibility mode has no connection pool of its own.** `RoomConnectionManager` uses a
  `PassthroughConnectionPool` with "no real connection management logic"
  (`RoomConnectionManager.android.kt:55-75`). Transactions map to framework calls
  ([sqlite-framework 2.6.2 sources](https://dl.google.com/android/maven2/androidx/sqlite/sqlite-framework-android/2.6.2/sqlite-framework-android-2.6.2-sources.jar),
  `driver/SupportSQLiteStatement.android.kt:261-262`): `BEGIN IMMEDIATE` to
  `beginTransactionNonExclusive()`, and `BEGIN DEFERRED` to `beginTransactionReadOnly()`.
- **The framework allows one writer and blocks the thread that waits for it.** In WAL, Android 9 allows
  `max(2, db_connection_pool_size)` connections, primary included
  ([SQLiteGlobal.java:133-138](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/core/java/android/database/sqlite/SQLiteGlobal.java)).
  The AOSP default is 4
  ([config.xml](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/core/res/res/values/config.xml)).
  A thread that needs the primary connection waits in a `parkNanos` loop
  ([SQLiteConnectionPool.java `waitForConnection`](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/core/java/android/database/sqlite/SQLiteConnectionPool.java)).
  A plain read outside a transaction takes a non-primary connection and doesn't wait for the writer.
  **Unverified:** whether Fire OS 7 changes the pool size (`adb shell dumpsys dbinfo` prints "Max
  connections").
- **Every new Flow collector may need the writer.**
  - `createFlow` calls `syncTriggers()` on the query pool when `onObserverAdded` says so
    (`commonMain/.../InvalidationTracker.kt:229-239`). That is true when the collector's table had no
    observers, **or a sync is pending or already in progress** (`:562-573`).
  - `syncTriggers` takes a blocking `ReentrantLock` (`onSyncLock`, `:511`, `:525-526`; a
    `java.util.concurrent` lock, `jvmAndroidMain/.../ReentrantLock.jvmAndroid.kt:19`). It then runs an
    `IMMEDIATE` transaction (`:304-326`).
  - So while a long write holds the primary connection, one collector's sync parks its pool thread
    waiting for the writer, and each further new collector parks another pool thread on the lock.
- **Invalidation refreshes need the writer too.** After each write, Room's refresh runs
  `checkInvalidatedTables` in an `IMMEDIATE` transaction on the query pool (`:384-399`, `:425`). One
  refresh is pending at a time.
- **Room's own code names the risk.** Its `setQueryCoroutineContext` branch limits transactions to one
  thread "to prevent starvation due to primary connection blocking in SupportSQLiteDatabase"
  (`RoomDatabase.android.kt:263-266`). The executor branch this app uses has no such limit for trigger
  syncs and refreshes.

**What follows, inferred from that source and not measured:** if a write transaction holds SQLite's
writer when Back starts the page's and Home's Flows, the four `arch_disk_io` threads can all end up
parked. One holds the writer's transaction if it is a Room transaction, one waits in a trigger sync,
and the rest wait on `onSyncLock`. No query runs, including the page's plain reads, until the write
commits. The two reads in `onBack` run before those collectors start, which fits a player that
closes promptly and a page that then waits.

**Also unverified on API 28:** `beginTransactionReadOnly()` reaches the hidden
`SQLiteSession.beginTransaction` by reflection, and falls back to an exclusive `beginTransaction()`
on the primary connection if reflection fails (`FrameworkSQLiteDatabase.android.kt:80-97`,
`:340-366`). If Fire OS 7 refuses that reflection, every `TitleIndex` regroup, a paged read of a
whole table in a `DEFERRED` transaction, would hold the writer for its whole length. Logcat's
hidden-API warnings on the Stick would show it.

## (b) How the app's OkHttp calls behave when a page is left

- **How the app calls OkHttp.** The Xtream client blocks on `Call.execute()` (`XtreamApi.kt:444`)
  inside `withContext(dispatchers.io)` (`XtreamApi.kt:273`; `dispatchers.io` is `Dispatchers.IO`,
  `core/AppDispatchers.kt:18`). It has no suspend wrapper, no `invokeOnCancellation` and no
  `okhttp-coroutines`. The shared client sets a 15 s connect, 60 s read and 5 min call timeout, with
  `retryOnConnectionFailure(true)` (`core/ServiceLocator.kt:187-201`). Precedents for clients made per
  purpose with `newBuilder()` already exist: `ServiceLocator.kt:211-221`, and the guide's own client at
  `data/repo/EpgRepository.kt:112`.
- **Cancelling the coroutine doesn't stop `execute()`.**
  - Coroutine cancellation is cooperative: code that doesn't check for it "cannot be cancelled"
    ([kotlinx.coroutines 1.10.2, cancellation-and-timeouts.md](https://github.com/Kotlin/kotlinx.coroutines/blob/1.10.2/docs/topics/cancellation-and-timeouts.md)).
  - `withContext` suspends until its block completes
    ([Builders.common.kt:115-138](https://github.com/Kotlin/kotlinx.coroutines/blob/1.10.2/kotlinx-coroutines-core/common/src/Builders.common.kt)).
  - So the IO thread runs `execute()` until OkHttp returns or throws. A `withTimeoutOrNull` around such
    a call waits for it too. The code says the same at `CatalogRepository.kt:405-406` and works around
    it with a background scope and a racing clock (`:453-455`, `:466-509`).
  - `runInterruptible` would interrupt the thread
    ([Interruptible.kt](https://github.com/Kotlin/kotlinx.coroutines/blob/1.10.2/kotlinx-coroutines-core/jvm/src/Interruptible.kt)).
    But Okio checks for an interrupt only between reads, not during a read already blocked in the socket
    ([Okio 3.18.1 Timeout.kt:100-115](https://github.com/square/okio/blob/parent-3.18.1/okio/src/jvmMain/kotlin/okio/Timeout.kt)).
    That a blocked socket read ignores `Thread.interrupt()` is standard JDK behaviour, not quoted from
    these sources.
- **OkHttp's timeouts**
  ([OkHttpClient.kt at parent-5.5.1](https://github.com/square/okhttp/blob/parent-5.5.1/okhttp/src/commonJvmAndroid/kotlin/okhttp3/OkHttpClient.kt)):
  - `connectTimeout` covers the TCP connect.
  - `readTimeout` applies to "individual read IO operations", via `Socket.setSoTimeout`. A server that
    sends a byte every few seconds never trips it.
  - `writeTimeout` likewise applies per write.
  - `callTimeout` "spans the entire call: resolving DNS, connecting, writing the request body, server
    processing, and reading the response body", retries and redirects included, and defaults to none
    (`:1083-1098`). It works by cancelling the call (`RealCall.kt:78-85`).
  - `retryOnConnectionFailure` silently retries unreachable addresses and stale pooled connections.
- **`Call.cancel()` is what stops a call.** It "Immediately closes the socket connection if it's
  currently held. Use this to interrupt an in-flight request from any thread"
  ([RealCall.kt:160-178](https://github.com/square/okhttp/blob/parent-5.5.1/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/connection/RealCall.kt)).
  `execute()` then throws an `IOException` ([Call.kt:50-51](https://github.com/square/okhttp/blob/parent-5.5.1/okhttp/src/commonJvmAndroid/kotlin/okhttp3/Call.kt)).
- **`okhttp-coroutines`' `Call.executeAsync()` cancels the call when the coroutine is cancelled**
  (`invokeOnCancellation { this.cancel() }`, using `enqueue`)
  ([ExecuteAsync.kt](https://github.com/square/okhttp/blob/parent-5.5.1/okhttp-coroutines/src/main/kotlin/okhttp3/coroutines/ExecuteAsync.kt)).
  It resumes once the headers arrive, so reading the body afterwards is plain blocking IO again and
  needs its own cancel hook or `response.close()`. That caveat is read from the code, not documented.

### The one page gate this affects

`VodQualities.sameEpisodeIn` (`data/repo/VodQualities.kt:426-433`) wraps `catalog.ensureEpisodes` in
`withTimeoutOrNull(FETCH_LIMIT_MILLIS)`, 10 s (`:440`). By the above, that limit can't take effect:
the call underneath is a blocking `execute()` in `withContext(IO)`. So it waits for OkHttp's own
limits, which on a stalled panel can be up to the 5-minute call timeout.

It runs inside `pageVersions`, which the page's `ready` waits for (`SeriesDetailScreen.kt:125`, `:180`).
It does so once for each other Version in turn, each with its own request (`VodQualities.kt:392-407`).
It fetches only when the opened episode's series name promises more than the device decodes
(`:400`), which today means a 4K or 8K tag on a Stick whose decoders top out at 1080p
(`:480`; `player/DecoderList.kt:26-37`; `data/parser/ChannelNameNormalizer.kt:168-172`). The Plan
avoids Qualities the device can't play (`VodQualities.kt:235`), so the viewer is unlikely to be
watching a 4K-tagged Version, but it is worth one look.

## Ranked causes on `main`

| # | Cause | Why it fits | How to confirm or rule out |
|---|---|---|---|
| 1 | **Room's pool stalled behind a held writer at the moment of return.** Several new Flow collectors (the page's five or so, Home's row pipeline) each need a trigger sync, which waits for SQLite's writer. The page's ~15 round trips then queue | It explains a long wait on a page that needs no network. It also explains why Back itself was quick (plain reads, before the collectors start), and why it is intermittent: it needs a write in progress | `adb shell top -H -p $(pidof uk.neutraltone.settee)` during the wait: `arch_disk_io_0..3` all asleep while one non-pool thread, or one pool thread, is busy writing. A `kill -3` thread dump (if Fire OS allows it on a release build; unverified) would show pool threads parked in `SQLiteConnectionPool.waitForConnection` or on `ReentrantLock`. A timing log around each `ready` input |
| 2 | **The writer: what was writing.** Candidates: the launch guide pass when the guide is over 6 h old (`data/repo/CatalogueRefresh.kt:497-500`; window `data/repo/EpgRepository.kt:319-320`, `:862`), about 8 minutes on the Stick for a big guide (`docs/PERFORMANCE.md`, #716), written in 500-row batches (`docs/ARCHITECTURE.md:104-111`). The 6-hourly worker's full refresh (`data/work/SyncWorker.kt:75`), whose film and show saves each hold one transaction across the whole list, decoding included (`data/repo/VodLists.kt:51-64`, `:84-99`). The film-details pass every launch starts (`CatalogRepository.kt:884-900`), which saves every 50 films (`data/repo/TitleLookups.kt:17`) for hours on a big catalogue. The normaliser catch-up after an update, one transaction over every changed channel (`CatalogRepository.kt:1046-1057`; `OpenTvApp.kt:152-163`). `TitleIndex` regrouping, if API 28 refuses read-only transactions (above) | "15 minutes after a cold start, no refresh known" doesn't rule these out: the guide pass shows only a progress bar, and the details pass shows nothing | `adb logcat -s CatalogueRefresh:I EpgRepository:I SyncWorker:* MovieGenres:* OpenTV:*` around a repeat. `CatalogueRefresh` phase lines are kept in release builds (`docs/PERFORMANCE.md`, "A refresh's phases in logcat"). If the viewer's crash reports are on, Sentry may already hold a `catalogue-refresh` Slow Journey report or a freeze from that day (`core/JourneyTimer.kt:46-68`; ADR 0010) |
| 3 | **CPU and memory pressure**: guide parsing at about a core for minutes (#716), GC on a heap of about 128 MB (`docs/ARCHITECTURE.md:607-609`), Home's rows rebuilding behind the page | Slows every step on a 4-core Stick but on its own would give seconds, not a minute | `top -H` as above: a busy parser thread (Dispatchers.IO) with the pool idle points here rather than at cause 1. `adb logcat` for GC lines |
| 4 | **The 4K-tagged Version path**: `pageVersions` waits on another copy's `get_series_info` behind a 10 s limit that can't take effect (`VodQualities.kt:426-433`) | Fits "only this show" and "every time", with 15-60 s timeouts. Needs the watched Version's name to carry a 4K or 8K tag | The Version's name on the Continue Watching card or page. `adb logcat -s CatalogRepository:W` shows `Series info failed for series …` when such a fetch fails |
| 5 | **A main-thread stall**: a frozen frame of "Loading…" looks the same as a waiting page | Not ruled out by the report | Fire OS would show "isn't responding" if she pressed a key during a stall over 5 s (assumed Android behaviour, not checked against Fire OS). With reports on, `FreezeWatch` holds a freeze for Sentry (`core/FreezeWatch.kt`) |
| 6 | **The provider**, for a bare row (10 s at most, `CatalogRepository.kt:1099`) or the film page (`:407-418`) | Can't give 30-60 s on `main`. The Walking Dead is almost surely enriched (above) | Opening the show from Shows: a bare row draws in at most 10 s |
| 7 | **Process death; `ExoPlayer.release()`** | A restored process opens on Who's watching? or Home, not this page. Release is bounded at 500 ms | `adb logcat -b events \| grep -E 'am_proc_died\|am_kill\|am_proc_start'` |

## Where viewers wait today, by screen

| Screen | Gate on `main` | What it waits for | Shows stored data meanwhile? |
|---|---|---|---|
| App start | `DatabaseGate` (`MainActivity.kt:125-128`) | Database open | Background only |
| Home | `state ?: return` (`ui/HomeScreen.kt:98`) | Only the quick checks and the arrangement: each row arrives on its own over a held place (`ui/OpenTvViewModels.kt:2191-2258`; `arrival()` at `:1846`, #581). On a cold start, the last rows are drawn at once (`homeOf`, `:2280-2297`; `ui/HomeSnapshots.kt:99`, #595) | Skeleton places at once. Last rows only on a cold start: after a player or the background they are dropped (`:2376`) |
| Live guide | Skeleton when channels are stored (`ui/channels/LiveScreen.kt:287`); "Loading" only with no channels and a sync running (`:292`) | Guide build | Yes, its shape (#581) |
| Movies / Shows | For you rows from saved snapshots on a cold start (#755), fingerprint-keyed rebuilds (#693, #753); `VodEmpty.Loading` while a first VOD load runs (`ui/vod/VodBrowse.kt:497`) | VOD list download (first open over 12 h, `CatalogueRefresh.kt:477-495`, `:726`) | Yes, mostly |
| Category grid | `null` until built (`ui/OpenTvViewModels.kt:1742-1781`) | Every cover in the category, and `TitleIndex`'s first grouping with no time limit (`filterNotNull()`, `:1745`, `:1754`) | No |
| Series page | `LoadingDetail` twice (`SeriesDetailScreen.kt:73-74`, `:132-135`) | Three reads; then about 15 more and five Flows (above) | **No**: rebuilt from nothing each time |
| Movie page | `LoadingDetail` until `openMovie`, `resumesPartway`, `pageVersions`, status and Favourites are all in (`ui/vod/MovieDetail.kt:100-133`) | For a bare film: `get_vod_info`, TMDB if due and a save, up to 10 s (`CatalogRepository.kt:364-395`, `:407-418`). Films are bare unless `get_vod_streams` carries `backdrop_path`, `movie_image`, `cover_big`, cast or director (`XtreamApi.kt:203-205`) | **No** |
| Players | `AerialTv` while the Quality resolves or buffers | Stream start | n/a |

## What changed since the first draft

| First draft (on `b023e592`) | On `main` at `c0dcdffb` |
|---|---|
| Top cause: a bare row waits on `get_series_info` behind 15 s / 60 s timeouts, giving 30-60 s | Capped at 10 s by `OPENING_LIMIT` (#495, PR #532, `CatalogRepository.kt:445-510`, `:1099`). The film page likewise (`:397-418`). And The Walking Dead's row is almost surely enriched, so it is shown first (#326) |
| `loadHomeFeeds` reads every film and show with `SELECT *` on return | `ALL_MOVIES` / `ALL_SERIES` are gone. Paged narrow reads (#697), a lock per kind (#753), saved rows on a cold start (#755). It never runs on the viewer's path, which stays on Home |
| Home waits for every row's first value | Rows arrive one by one over held places (#581); saved rows on a cold start (#595) |
| `TitleIndex` re-reads every row on every write | Paged reads in one deferred transaction, after writes settle, with a 10 s+ gap between regroups (#582, #693; `TitleIndex.kt:179-217`) |
| The guide matcher writes per channel for minutes | Matching takes under 5 s on the Stick. The minutes were the guide still parsing (`docs/PERFORMANCE.md`, "What stands out") |
| Room's 4-thread pool: unverified | Verified at source, plus the trigger-sync and refresh mechanism above |
| OkHttp cancel and timeouts: unverified | Verified at source (answer (b)). New finding: `VodQualities.kt:431` |
| Films and shows could be staged before their transaction | Tried as #750 and measured slower on the Stick; closed as won't fix (`docs/ARCHITECTURE.md:615-618`) |

## Recommended changes

Ranked by viewer impact against effort.

### 1. Measure Back on the Stick without visiting it (#765)

Nothing above can be settled without a number from the Stick.

- Add a Slow Journey for "Back from a player to its page drawn with its buttons" (`core/JourneyTimer.kt:46-68`).
- Record with it:
  - which gate held it: the series row, or `ready`
  - each `ready` input's time
  - whether a refresh, the guide pass or the details pass was running (`CatalogueRefresh` state)
  - seconds since process start
  - whether the row was enriched
  - the number of Versions
- It reaches Sentry only if the viewer's reports are on (ADR 0009/0010).

### 2. Keep new Room Flows from stalling behind a held writer (#761)

- **Give queries more threads than the shared pool.** Set Room's executors in `OpenTvDatabase.build`
  (`data/db/OpenTvDatabase.kt:430-450`): a bounded query executor of its own, larger than 4.
  - `setQueryCoroutineContext` (2.7+) is the alternative. In compatibility mode it also limits
    transactions to one thread (`RoomDatabase.android.kt:255-271`).
  - The Builder's docs: a query executor "should be bounded", and a shared transaction executor
    "should be unbounded to avoid the possibility of a deadlock", with at most one transaction thread
    in use ([RoomDatabase.Builder](https://developer.android.com/reference/androidx/room/RoomDatabase.Builder)).
  - **Unverified:** how many threads it takes to survive a burst of trigger syncs. Each waiting sync
    still parks a thread until the writer is free, so a bigger pool buys headroom, not immunity.
- **Hold the writer for short spans.** Commit the film and show saves a batch at a time, as the guide
  already does (`data/repo/VodLists.kt:51-64`, `:84-99` against `docs/ARCHITECTURE.md:104-111`).
  - The trade-off is the one the DAO comment states: a whole list's batches landing together
    (`data/db/Daos.kt:1245-1247`).
  - Stamping and `RetiredTitles` must stay correct when a refresh stops partway.
  - This replaces #761's "decode before the transaction" bullet, which #750 measured slower.
- **Check API 28's read-only transactions.** Look in the Stick's logcat for hidden-API warnings about
  `getThreadSession`. If reflection is refused, `TitleIndex`'s regroup holds the writer
  (`TitleIndex.kt:310-317`).

### 3. Draw the series and movie pages from stored data first (#757)

- On `main` the series row already comes first when enriched. The remaining wait is the `ready` gate
  (`SeriesDetailScreen.kt:127-135`) and the movie page's joint wait (`MovieDetail.kt:100-133`).
- Base the first draw on the row plus stored episodes, and let the Versions pill and status fill in.
- For bare rows, drop the 10 s network wait (`CatalogRepository.kt:524-545`, `:407-418`).
- Why: offline-first apps should "Present users with local data immediately instead of waiting for
  the first network call to complete or fail"
  ([offline-first](https://developer.android.com/topic/architecture/data-layer/offline-first)).
- Trade-off: buttons arriving one by one, which the page avoids on purpose
  (`SeriesDetailScreen.kt:127`, `:164-170`; `docs/LOOK.md`).

### 4. Don't restart Home's rows in the same instant the page needs the database (#759)

- In `KeepHomeLive` (`KeepHomeLive.kt:25-33`), hold `keptLive` off until the page on top reports it is
  drawn, or for a short settle period after a player.
- In `KeptShell` (`KeptShell.kt:91-93`), consider deferring `ShellLayer` a few frames after a player.
- That cuts the number of Flow collectors, and so trigger syncs, started together.
- `LaunchedEffect` work runs whenever a composable is composed, "even if the composable is not
  currently visible"
  ([Lifecycle coroutines](https://developer.android.com/topic/libraries/architecture/coroutines)).

### 5. Make page-open provider calls cancellable, and fix the ineffective limit (#760 and new)

- Wrap Xtream calls so the coroutine's cancellation calls `Call.cancel()`: `executeAsync()` from
  `okhttp-coroutines`, or `suspendCancellableCoroutine` with `invokeOnCancellation { call.cancel() }`.
  Close the body on cancel too.
- Give page-open calls a client with a short `callTimeout` (`ServiceLocator.kt:187-201`; precedent
  `EpgRepository.kt:112`).
- In `VodQualities.sameEpisodeIn` (`:426-433`), don't fetch inside `pageVersions` at all; leave it to
  `openShow`'s `fetchVersions`, which already fetches every Version.

### 6. Keep the page's state across the player (#758)

Useful when the page is under the player (episodes started from the page). **No help on the viewer's
path**, where the page replaces the player (`BackNavigation.kt:117-120`). A page-state cache outside
the entry (#764) would be needed for that.

### 7. Show the right show at once while buttons load (#766), Home's last rows after a player (#762), memory (#763)

As in those issues, with the corrections listed below.

### 8. Baseline profile, at release time only

The profile (`app/src/main/generated/baselineProfiles/baseline-prof.txt`, last changed `b2e2d45a`,
2026-11-10) has no entries for `SeriesDetailScreenKt`, `MovieDetailKt`, `VodPlayerScreenKt` or
`KeptShellKt`. Add the series page and Back from the episode player to the journeys at the next
release's regeneration (`docs/PERFORMANCE.md`), not on an ordinary PR (`CLAUDE.md`).

## Issues #757–#767

### #757 "A show's or movie's page appears straight away from what's stored, without waiting on the provider": partly done

- Done: the series row is emitted before the panel when enriched (#326, `CatalogRepository.kt:524-525`).
  A bare series or film waits at most 10 s (#495, `:445-510`, `:397-418`, `:1099`).
- Remaining: the `ready` gate and the movie page's joint wait. The ≤10 s for bare rows, mostly films.
- Body changes:
  - `CatalogRepository.seriesDetails (:498-534)` → `CatalogRepository.kt:513-552`. Replace "Today
    only an enriched row is emitted first (#326)" with "an enriched row is emitted first (#326,
    `:524-525`); a bare one waits for `get_series_info` and two writes, at most 10 s
    (`openSeriesPage`, `:456-510`, `OPENING_LIMIT` `:1099`, #495)".
  - `CatalogRepository.movieDetail (:442-470)` → `:364-395`, plus `openMoviePage` `:407-418` (waits up
    to 10 s).
  - `SeriesDetailScreen (:101-109)` → `ui/vod/SeriesDetailScreen.kt:127-135`; `showButtonsKnown`
    `:171-181`. Add `MovieDetail.kt:100-133` for the movie page.
  - Trade-off ref `SeriesDetailScreen.kt:135-141` → `:127` and `:164-170`.
  - Replace "not a minute of 'Loading…'" with "not up to 10 s". The minute in #756 isn't the provider
    on `main`.
  - Add: for the viewer's show this issue helps only through the stored-data `ready` gate. The row is
    almost surely enriched, since `get_series` fills `backdropUrl` from the poster
    (`XtreamApi.kt:230`, `:676-681`).

### #758 "Back from the player finds the show's or movie's page as it was, instead of loading it again": stands

- Body changes:
  - `composable(Routes.SERIES_DETAIL) (MainActivity.kt:495-504)` → `MainActivity.kt:532-542`.
  - `SeriesDetailScreen.kt:41-53` → `:44-51` (state) and `:55-68` (the open). `read`, `action`,
    `status`, `versions` and `suggestions` live in `ShowPage`, `:104-125`.
  - Activity-wide `VodViewModel`: `MainActivity.kt:368`.
  - `KeptShell.kt:47-49` → `KeptShell.kt:51-54`.
  - Keep the Note, and make it stronger: the viewer's path (Continue Watching) replaces the player
    (`BackNavigation.kt:117-120`), so this does nothing for #756 as reported.

### #759 "Closing a player doesn't restart Home and the Movies/Shows feeds at the same moment the page comes back": partly done

- Done: the third bullet. `ALL_MOVIES` / `ALL_SERIES` were removed and the feeds read narrow pages
  (#697), with a lock per kind (#753) and saved rows on a cold start (#755).
- Body changes:
  - `KeepHomeLive.kt:26-33` → `:25-33`.
  - `KeptShell (:86-88)` → `KeptShell.kt:91-93`.
  - Third bullet: replace with "`loadHomeFeeds` is fingerprint-keyed and paged (#697, #753, #755); its
    trigger is still `LaunchedEffect(Unit)` at `ui/vod/VodBrowse.kt:126`, `:215`". Drop `Daos.kt:1949-1952`
    and `OpenTvViewModels.kt:1153`, `1185`, which no longer exist.
  - Add: on the reported path the shell is on Home, so `loadHomeFeeds` doesn't run. What restarts is
    Home's pipeline (`ui/OpenTvViewModels.kt:2225-2271`).
  - Add to Why: each new Flow collector may need an `IMMEDIATE` trigger sync on Room's shared pool
    (`InvalidationTracker.kt:229-239`, `:304-326`, `:562-573` in Room 2.8.5). Starting fewer at once
    is what helps behind a held writer.
  - The GC/memory-churn Why is weaker now that whole-table reads are gone: keep it as secondary.

### #760 "A slow provider holds a page for seconds, not a minute, and leaving the page stops the request": partly done

- Done: the page no longer waits more than 10 s (`OPENING_LIMIT`), and leaving it cancels the waiting
  coroutine (`CatalogRepository.kt:506-509`, `:411-414`). The call itself still runs on.
- Body changes:
  - `ServiceLocator.kt:103-111` → `core/ServiceLocator.kt:187-201`.
  - `XtreamApi.kt:365` → `data/remote/XtreamApi.kt:444` (`execute()` in `open`, `:431-456`), with
    `withContext(dispatchers.io)` at `:273`.
  - Title/What: "holds a page for a minute" is no longer true for the page's own fetch. Reword to
    "leaving a page frees the provider's connection, and no page waits longer than its limit".
  - Add the gate that still can wait past its limit: `VodQualities.sameEpisodeIn`
    (`data/repo/VodQualities.kt:426-433`), whose 10 s `withTimeoutOrNull` can't interrupt `execute()`.
  - Replace "Unverified" with the verified facts:
    - `readTimeout` is per read (SO_TIMEOUT); only `callTimeout` bounds the whole call (default none);
      it is implemented by cancelling the call.
    - `Call.cancel()` closes the socket from any thread, and `execute()` throws `IOException`.
    - Coroutine cancellation doesn't interrupt `execute()`; Okio notices an interrupt only between
      reads.
    - `okhttp-coroutines`' `executeAsync()` cancels on coroutine cancellation, up to the headers only.
    - Links: OkHttpClient.kt / RealCall.kt / ExecuteAsync.kt at `parent-5.5.1`; Okio Timeout.kt;
      kotlinx.coroutines cancellation docs.
  - Add precedent for clients per purpose: `EpgRepository.kt:112`, `ServiceLocator.kt:211-221`.

### #761 "Screens' database reads don't queue behind a catalogue refresh or guide sync": stands, with corrections

- Body changes:
  - Replace "inferred, not checked in Room's source" with the verified facts:
    - No executor means queries, Flow re-runs, transactions (one at a time), invalidation refreshes
      and trigger syncs all use `ArchTaskExecutor`'s 4-thread `arch_disk_io` pool (Room 2.8.5
      `RoomDatabase.android.kt:1678-1680`, `:273-281`; core-runtime 2.2.0 `DefaultTaskExecutor.java:42-53`).
    - Trigger syncs and refreshes are `IMMEDIATE` transactions that wait for SQLite's writer, and
      concurrent syncs block on a lock (`InvalidationTracker.kt:229-239`, `:304-326`, `:384-399`,
      `:425`, `:511-526`, `:562-573`).
    - Cite the sources jar / AOSP commit `b0fa397b`.
  - Remove "WAL is already on … only executor starvation would make them wait". WAL lets plain reads
    past the writer, but trigger syncs and refreshes need the writer and park pool threads, which is
    how plain reads end up starved.
  - `OpenTvDatabase.kt:402-424` → `data/db/OpenTvDatabase.kt:430-450`; WAL `:404-406` → `:432-434`.
  - Remove "Decode movies and series before their write transaction": tried as #750, measured slower
    (`docs/ARCHITECTURE.md:615-618`). Replace with "commit films and shows a batch at a time
    (`data/repo/VodLists.kt:51-64`, `:84-99`), as the guide does (`docs/ARCHITECTURE.md:104-111`)".
  - Remove "Batch the guide matcher's per-channel updates": matching takes under 5 s on the Stick
    (`docs/PERFORMANCE.md`, #716).
  - Add a check that API 28 honours `beginTransactionReadOnly` (sqlite-framework 2.6.2
    `FrameworkSQLiteDatabase.android.kt:80-97`). Otherwise `TitleIndex`'s regroup
    (`data/repo/TitleIndex.kt:310-317`) holds the writer.
  - Add: `setQueryCoroutineContext` in compatibility mode also limits transactions to one thread
    (`RoomDatabase.android.kt:255-271`). Still confirm on the Stick with `top -H` / #765 first.

### #762 "Home shows the rows it last had while they update, instead of nothing": partly done

- Done: rows arrive one by one over held places (#581, `ui/OpenTvViewModels.kt:2191-2258`, `arrival()`
  `:1846`). Saved rows on a cold start (#595, `homeOf` `:2280-2297`, `ui/HomeSnapshots.kt:99`). The
  existing comment already records this prior art.
- Body changes:
  - `WhileDrawnOrKeptLive (OpenTvViewModels.kt:1790-1806)` → `ui/OpenTvViewModels.kt:2366-2385`
    (`STOP_AND_RESET_REPLAY_CACHE` at `:2376`).
  - Remove "Today `combine` waits for every row (`:1702-1735`)" and the "Alternatively, let rows
    arrive progressively" bullet: both done by #581.
  - What: "shows nothing until every row has its first value" → "shows each row's skeleton until its
    fresh value arrives; after a player or the background the last rows are dropped".
  - Add: on #756's path Home appears only on the second Back.

### #763 "Settee uses less memory on a 1 GB Fire TV Stick and frees images when it goes to the background": stands

- Body changes:
  - `OpenTvApp.kt:57` → `OpenTvApp.kt:57-68` (`maxSizePercent(0.25)` at `:60`, 256 MB disk cache at
    `:66`).
  - Add Coil's own default for the Why: 0.20 of `memoryClass`, or 0.15 when `isLowRamDevice`
    ([Coil 2.7.0 Utils.kt:252-259](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/util/Utils.kt)).
  - Note it isn't a known cause of #756.

### #764 "Highlighting a Continue Watching card gets its show's page ready…": stands (idea)

- Body changes:
  - Add that on the Back path the series entry is created at Back (`BackNavigation.kt:117-120`), so
    the cache must live outside the entry (the activity's `VodViewModel`, `MainActivity.kt:368`). It is
    best filled while the episode plays, since the player knows the series, rather than only when a
    card is highlighted.
  - Add a caution: if #756 is Room contention (cause 1), warming adds reads. Warm while nothing heavy
    is running, and read from the warm copy without new Flow collectors.

### #765 "Time how long Back from a player takes to reach its page, and report it when it's slow": stands, do first

- Body changes:
  - Refs: `core/JourneyTimer.kt:46-68` (the enum); Back at `ui/vod/VodPlayerScreen.kt:494` /
    `MainActivity.kt:592-600`; end where `LoadingDetail` stops, `SeriesDetailScreen.kt:132-135`,
    `MovieDetail.kt:130-133`.
  - Extend "It would help to also record":
    - which gate held it (series row or `ready`), and each `ready` input's time
    - whether a refresh, guide pass or details pass was running
    - time since process start
    - Version count
    - whether the watched Version is tagged 4K
  - Note it reaches Sentry only with the viewer's reports on.

### #766 "A show's or movie's page shows its title and artwork straight away while its buttons load": stands (idea)

- Body changes:
  - Refs: `LoadingDetail` `ui/vod/DetailHero.kt:145-152`; the gates `SeriesDetailScreen.kt:73-74` and
    `:132-135`; `MovieDetail.kt:130-133`.
  - Add that on the Back path the player knows the episode and series, so it can hand over the title
    and artwork with no read.

### #767 "A big category in Movies or Shows shows its first covers straight away and loads the rest as you scroll": stands (unmeasured)

- Body changes:
  - Ref `VodViewModel.grid` → `ui/OpenTvViewModels.kt:1742-1781`.
  - Add that the grid also waits for `TitleIndex`'s first grouping with no time limit
    (`filterNotNull()` at `:1745`, `:1754`), unlike Home's rows (`TitleIndex.kt:254-257`). That is
    cheaper to fix than paging.

## New opportunities no issue covers

1. **"A show's page no longer waits on another copy's episodes when you're watching it in 4K"**
   - What: the series page's Versions pill can fetch other Versions' episodes inside the page's
     `ready` gate, one copy at a time. Its 10 s limit can't interrupt a blocking OkHttp call, so a
     stalled panel can hold "Loading…" for up to OkHttp's limits.
   - Where: `data/repo/VodQualities.kt:392-407`, `:426-433`, `:440`; called from `pageVersions`
     (`ui/OpenTvViewModels.kt:1711-1716`) and awaited by `ready` (`ui/vod/SeriesDetailScreen.kt:125`,
     `:180`).
   - Why: `withTimeoutOrNull` can't stop `execute()` in `withContext(IO)` (answer (b); the code says so
     itself at `data/repo/CatalogRepository.kt:405-406`). `openShow` already fetches every Version
     (`ui/OpenTvViewModels.kt:1604-1617`), so the page can read what that stores instead.
   - Could fold into #760.
2. **"Movies and shows saving during a refresh no longer holds up the screen you're on"**
   - What: a refresh saves each provider's whole film list, then show list, in one transaction with
     decoding inside it, holding SQLite's writer throughout. Any screen opening meanwhile can have
     all of Room's threads parked behind it.
   - Where: `data/repo/VodLists.kt:43-66`, `:75-100`; `MovieDao.inTransaction` / `SeriesDao.inTransaction`
     (`data/db/Daos.kt:1245-1247`, `:1562-1564`).
   - Why: Room's trigger syncs and refreshes need the writer and park pool threads (answer (a)). The
     guide already commits per 500-row batch (`docs/ARCHITECTURE.md:104-111`).
   - Could instead replace #761's dropped bullet.

## Open questions

1. **Was anything writing at the time?** A repeat with
   `adb logcat -s CatalogueRefresh:I EpgRepository:I SyncWorker:* MovieGenres:*`, or Sentry reports from
   that day if reports are on.
2. **Is the watched Version of The Walking Dead tagged 4K or 8K?** (cause 4)
3. **Did the Stick show "isn't responding"** if she pressed a key during the wait? (cause 5)
4. **Fire OS specifics, unverified:**
   - the SQLite WAL pool size (`dumpsys dbinfo`)
   - whether reflection for read-only transactions works on Fire OS 7 (logcat hidden-API warnings)
   - whether `ro.config.low_ram` is set, which decides Coil's default
   - whether Fire OS 7 allows `top -H`, a thread dump or a Perfetto trace of a release build
5. **The resolved `core-runtime` version** in the app's dependency graph (Room requires 2.2.0; Gradle
   wasn't run).
