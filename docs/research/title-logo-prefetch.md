# Title Logos on the first visit: what to get ready ahead of time, and where

Research notes, 2026-12-11. Question: PR #792 (closes #659) shows a TMDB Title Logo in the four Heroes
(Movie and Series Listings, Movie and Series Details), but only from a title's *second* visit. The owner
wants the logo the first time a page opens. What can be chosen, downloaded or decoded ahead of time,
from which hooks, at what cost on a Fire TV Stick (AFTSS, 1 GB), and should the "decided at first
draw" rule be relaxed instead?

Code claims cite `file:line` on the PR's head, `feat/659-title-logos` at `88b1ae3a` (read with
`git show`, nothing checked out or run). Coil claims cite the 2.7.0 tag of `coil-kt/coil`, the version
the app uses. Nothing was measured on the Stick: every cost below is an estimate from the code and
still needs a reading with `tools/perf/stick_baseline.py`. Ideas that come from no primary source say
so.

## Summary

1. **Three things have to be true for a logo on first draw:** the title's stored candidates exist
   (TMDB pass), one has been **chosen** (light, saved on the row), and that choice is **decoded in
   Coil's memory cache** under its URL at the moment the Hero composes
   (`ui/vod/HeroTitleLogo.kt:84-86`). The PR does the second and third only when a Hero first shows
   the title (`HeroTitleLogo.kt:155-161`), so the first visit always misses.
2. **Memory alone can't be the prefetch target.** Coil's memory cache is about 19 MB on the Stick
   (`OpenTvApp.kt:53-55`, `:215`) and Settee **empties it every time its UI is hidden**
   (`OpenTvApp.kt:87-90`). A logo is a 4-byte-per-pixel software bitmap up to 960×156 px, about
   585 KB (see Coil, below). So logos warmed into memory at launch would be gone after the viewer
   goes to the Fire TV home screen, and would compete with posters and backdrops for the rest.
   (This also means the PR's "from the next visit" fails after any trip out of the app.)
3. **The disk cache can be.** It's 256 MB (`OpenTvApp.kt:69-74`), survives process death, and an SVG
   logo is 2-12 KB (#659). The PR's own brightness check already downloads each candidate into it
   while keeping it out of memory (`HeroTitleLogo.kt:108-123`).
4. **Recommendation: split "choose" from "show".**
   - **Choose ahead** (download into the disk cache, check light or dark, save the choice on the
     row) in the background, for a small bounded set: Continue Watching / In Progress, Favourites,
     the recently played titles, and Home's and For you's rows as they're shown. Off the main
     thread, one title at a time, after launch work. No new TMDB API calls.
   - **Promote just in time** (decode the chosen logo from disk into memory) on the hooks that run
     a few hundred milliseconds before a Hero first draws: a card taking the Highlight (Home,
     Continue Watching, For you, grids, Search), and the player's `playingTitle` for Back.
   - **Decide at the moment the title is drawn, not when the data arrives.** On the Listings the
     decision is taken about 200 ms before the new name fades in (`RestingBackdrop.kt:134` against
     `:157-165`); moving it to the fade-in keeps the rule as LOOK.md words it and gives promotion
     that 200 ms.
5. **Fallback, needs the owner:** on the Listings only, let the new name wait for its logo, bounded,
   as the backdrop art already waits for its picture (`RestingBackdrop.kt:83-89`). #659 already says
   the logo "changes together with the backdrop". Details can't wait: they draw their Hero on the
   first frame (#766), so they depend on the prefetch.
6. **Not recommended:** warming logos for the whole catalogue in the TMDB pass (out of scope in #659,
   and 40,000 titles on a 1 GB Stick), a WorkManager job (memory is per process and emptied on hide;
   disk warming doesn't need to survive the app), and swapping the written name for a logo mid-visit
   (LOOK.md:222).

## What the PR does today

### Data: candidates come with the TMDB pass, pictures don't

- The details request the background pass already makes asks for `images` with
  `include_image_language=<lang>` (`data/remote/TmdbClient.kt:175-176`) and keeps at most three
  logo paths in that language (`TmdbClient.kt:211-218`). So **candidate paths cost no request**, and
  every matched title gets them as the pass reaches it.
- The pass is `MovieGenres.fillAll` then `SeriesTmdbPass.fillAll`, one background job per source
  (`data/repo/CatalogRepository.kt:881-895`), 200 titles a batch with a minute between batches
  (`data/repo/TitleLookups.kt:73`), newest first (`data/repo/SeriesTmdbPass.kt:34-59`). Schema 24
  dates every matched title to the epoch so the pass asks again for logos (PR body); on a
  40,000-film library that's about 200 minutes before the oldest titles have candidates. A Continue
  Watching title may well be one of the old ones.
- **No logo image is downloaded in the pass**, by design (`docs/ARCHITECTURE.md:325-331`;
  `data/repo/TitleLogos.kt:12-18`).

### Choice and memory: only when a Hero shows the title

- `rememberTitleLogo` reads `ready()` once per title (`remember(logos, kind, id)`) and launches
  `prepare()` (`HeroTitleLogo.kt:155-161`).
- `ready()` is a synchronous `memoryCache.get(MemoryCache.Key(url))` for the chosen path, or a path
  this activity's `CoilTitleLogos` already chose (`known`, `HeroTitleLogo.kt:82-86`).
- `prepare()` chooses if needed (`HeroTitleLogo.kt:88-101`): `chooseTitleLogo` tries each candidate
  as SVG, then its PNG (`TitleLogos.kt:63-64`, `:90-102`). Each look is a Coil request at 160 px,
  software bitmap, memory cache disabled, so it lands in the **disk** cache only
  (`HeroTitleLogo.kt:108-123`). The choice is saved on the row (`CatalogRepository.kt:357`). Then it
  executes the full-size request with `memoryCacheKey(url)` (`HeroTitleLogo.kt:91`, `:130-141`):
  960 px wide (480 dp, `:196`) by two Hero lines (39 sp each, `ui/design/SetteeType.kt:35`) at
  xhdpi (`app/src/test/java/app/opentv/Screenshots.kt:55`), so up to 960×156 px.
- `CoilTitleLogos` is made once per activity (`MainActivity.kt:153-157`), so `known` goes with the
  activity.

### The Listings Hero has slack the PR doesn't use

- The Hero changes only after the Highlight rests 400 ms (`ui/vod/RestingBackdrop.kt:53-65`), then
  `movieBackdrop`/`seriesBackdrop` read the row (`ui/OpenTvViewModels.kt:1069-1084`), which carries
  the logo subject (`OpenTvViewModels.kt:1094`, `:1104`).
- `BackdropText` calls `rememberTitleLogo` as soon as `shown` changes (`RestingBackdrop.kt:134-135`),
  but `Fading` first fades the old name out over 200 ms (`ART_FADE_MILLIS`, `:113`, `:157-165`)
  before drawing the new one. So the decision is taken about 200 ms before the name it decides is
  on screen.
- The art already waits for its picture: it fades in only once `onSuccess` sets `loaded`
  (`RestingBackdrop.kt:79-99`).

## Coil 2.7.0: what it can and can't do here

- **Preloading** is `enqueue` or `execute` of a request with no target
  ([getting_started.md, Preloading](https://github.com/coil-kt/coil/blob/2.7.0/docs/getting_started.md#preloading)).
  Coil's docs also show a disk-only preload: memory cache disabled and a decoder that skips decoding
  (same section). `enqueue` waits for the request's lifecycle to be STARTED
  ([ImageLoader.kt:75-83](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/ImageLoader.kt));
  `execute` runs in the caller's coroutine (`:85-95`), so it's cancelled with it.
- **Threads.** Requests start on `Dispatchers.Main.immediate`
  ([RealImageLoader.kt:126-147](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/RealImageLoader.kt)),
  but fetching and decoding switch to `fetcherDispatcher` / `decoderDispatcher`
  ([EngineInterceptor.kt:75](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/intercept/EngineInterceptor.kt), `:130`),
  both `Dispatchers.IO` by default (ImageLoader.kt:430-448). Decoding a logo doesn't run on the
  main thread, but it competes for CPU with it: the Stick has four slow cores (MT8695,
  `docs/PERFORMANCE.md:10`).
- **Memory keys.** An explicit `memoryCacheKey` is used as is
  ([MemoryCacheService.kt:43-44](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/memory/MemoryCacheService.kt));
  `memoryCacheKey(String)` is `MemoryCache.Key(it)` with no extras
  ([ImageRequest.kt:467](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/request/ImageRequest.kt)),
  which is why `ready()`'s `Key(url)` finds it. Reading `memoryCache.get()` directly skips the size
  check a request does (`MemoryCacheService.kt:71-101`), which is fine since only one size is ever
  stored under that key.
- **Get, peek and promotion.** `MemoryCache` has `get`, `set`, `remove`, `clear`, `trimMemory` and
  no peek ([MemoryCache.kt:16-44](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/memory/MemoryCache.kt)).
  `get` looks in the strong LRU cache, then the weak one
  ([RealMemoryCache.kt:17-18](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/memory/RealMemoryCache.kt)),
  and nothing reads the disk synchronously. **There is no way to promote a disk-cached image into
  memory in the same frame:** promotion is a decode on IO, so it has to start before the Hero
  composes. `placeholderMemoryCacheKey` doesn't help: it only takes a placeholder from the memory
  cache, and falls back if it's not there (`ImageRequest.kt:772-777`); the Heroes draw an
  `ImageBitmap`, not an `AsyncImage`.
- **Disk only, then memory.** `networkCachePolicy(CachePolicy.DISABLED)` (`ImageRequest.kt:712`)
  makes a promotion request that never touches the network: it decodes from disk or fails at once,
  so a promotion for a title not yet chosen ahead costs nothing.
- **Eviction.** The strong cache is an LRU by `allocationByteCount`
  ([StrongMemoryCache.kt:57-93](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/memory/StrongMemoryCache.kt),
  [Bitmaps.kt:25-36](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/util/Bitmaps.kt));
  what it evicts moves to the weak cache, which keeps it only while something else holds the
  bitmap. Coil empties it at `TRIM_MEMORY_BACKGROUND` and halves it at the running-low levels
  (`StrongMemoryCache.kt:103-108`); Settee also clears it at `UI_HIDDEN` (`OpenTvApp.kt:87-90`).
  Coil's default size would be 0.20 of the memory class, 0.15 on a low-RAM device
  ([Utils.kt:256-277](https://github.com/coil-kt/coil/blob/2.7.0/coil-base/src/main/java/coil/util/Utils.kt));
  Settee sets 0.15 outright, about 19 MB (`OpenTvApp.kt:53-55`).
- **SVG cost.** `SvgDecoder` parses the whole document with AndroidSVG and renders it onto a new
  **software** bitmap at the requested size, `runInterruptible`
  ([SvgDecoder.kt:33-80](https://github.com/coil-kt/coil/blob/2.7.0/coil-svg/src/main/java/coil/decode/SvgDecoder.kt)).
  The config is forced off HARDWARE (`toSoftware()`, Bitmaps.kt:52-54), so ARGB_8888 at 4 bytes a
  pixel: up to 960×156×4 ≈ 585 KB per logo, about 165 KB for a 1.7:1 stacked logo. A software
  bitmap is uploaded to the GPU the first time it's drawn, on the render thread; a PNG decoded by
  `BitmapFactory` may be a hardware bitmap and skip that. Neither has been timed on the Stick (#659's
  merge condition).

## Cost on the Stick, per idea

The budget is LOOK.md's: no dropped frame while anything moves, up to 50 ms for the two frames after
a press (`docs/LOOK.md:399-405`).

| Idea | Network | Memory | CPU and frames |
|---|---|---|---|
| Choose ahead for a bounded set (disk + choice) | 1-6 image downloads a title, typically one 2-12 KB SVG; no TMDB API call | none kept: the 160 px look bitmap is thrown away (`HeroTitleLogo.kt:108-123`) | one SVG parse and a 160 px render a candidate, on IO; run one at a time, after launch work |
| Promote on Highlight (disk → memory) | none (`networkCachePolicy(DISABLED)`) | ≤585 KB a title, in the 19 MB cache | one full-size SVG render on IO per highlighted title, while the viewer may be pressing |
| Neighbours of the highlighted card | none | ≤585 KB each; ±2 is up to ~3 MB, a sixth of the cache | as above, times the neighbours |
| Warm memory at launch for the set | none, if chosen | 30 titles × ≤585 KB ≈ 17 MB, all of the cache | wasted: cleared at the next `UI_HIDDEN` |
| Whole catalogue in the TMDB pass | 40,000+ downloads | — | out of scope in #659 |

## Hooks, idea by idea

### 1. Continue Watching, In Progress, recently played: yes, choose ahead

- `ViewerLibrary.home()` gives Home's Continue Watching, up to 30 cards (`data/repo/ViewerLibrary.kt:271-279`,
  `IN_PROGRESS_LIMIT` `:892`); the tabs have `continueWatchingMovies()`/`continueWatchingSeries()`
  (`ViewerLibrary.kt:250-261`), collected by `VodViewModel` (`ui/OpenTvViewModels.kt:998-1007`).
  `recentMovieIds` and `recentSeries` give the last 20 played (`ViewerLibrary.kt:598-618`).
- The cards carry ids, not logo fields, so the warmer needs one small read:
  `SELECT id, titleLogos, titleLogo FROM movies WHERE id IN (:ids)` with at most ~50 ids, well under
  SQLite's bound-variable limit (CLAUDE.md). Same for series.
- Most likely to be opened next, so the best value for its cost.

### 2. Favourites: yes, choose ahead

- `Favourites.titles()` already emits whole `Movie`/`Series` rows (`data/repo/Favourites.kt:110-120`),
  so `titleLogoSubject` (`data/repo/TitleLogos.kt:29-31`) is there without another read. The set is
  small in practice but unbounded, so cap it (say the 50 most recently starred).

### 3. Home rows and For you rows as shown: yes, choose ahead, capped

- Their titles are the Hero's likely next subjects. Choose ahead the first ~10 cards of each row once
  the row has loaded, after the rows above. Cheap, and it covers the Listings' first rest on each
  row.

### 4. Card Highlight (Home, Continue Watching, For you, grids, Search): yes, promote

- Home's Continue Watching already reports its card's Highlight (`ui/HomeScreen.kt:604`), and the
  tabs pass `onHighlight` to every card (`ui/vod/VodBrowse.kt:151`, `:240`, `:312`, `:356`; used
  by `rememberRestingBackdrop`, `RestingBackdrop.kt:53-63`).
- On the Highlight resting briefly (#764's idea: "warm one title at a time and cancel when the
  highlight moves on"), call a new `TitleLogos.promote(subject)`: chosen path → disk-only
  full-size request with `memoryCacheKey(url)`. Cancel it with a `LaunchedEffect` keyed on the
  highlighted id, as the backdrop is.
- For Details opened from that card, the time between the Highlight landing and OK is the window.
  For the Listings it's the 400 ms rest plus the row read. A quick viewer can beat both; then the
  written title shows, as today.
- If the title wasn't chosen ahead, promotion fails fast and does nothing; `prepare()` still runs
  when the Hero shows, as now.

### 5. Neighbours of the highlighted card: maybe, ±1 in the direction of travel

- Covers the press that lands on the next card. Each neighbour is up to 585 KB in a 19 MB cache
  that the grid's posters also need, and a poster evicted is re-decoded on scroll-back, which costs
  frames. Worth trying only if (4) proves too late in a measurement.

### 6. Back from a player: yes, promote from the player

- The player already reads the playing film or the episode's series as a full row
  (`ui/vod/VodPlayerViewModel.kt:243-262`) to hand it to Details (`handOverTitle`, `:249-251`).
  Choose and promote from there once playback has started, so Back to Details finds it. Playback
  doesn't fill Coil's cache much, but the halving at running-low levels can drop it
  (`StrongMemoryCache.kt:103-108`); promote again when the controls or the Next Episode card
  appear if that's a problem.

### 7. After the TMDB pass: only for the bounded set

- When the pass saves new candidates (`SeriesDetails.kt` / `VodLists.kt` `withTmdb`, which drop the
  old choice via `titleLogosAfterTmdb`, `TitleLogos.kt:40-43`), re-run choose-ahead **only** for
  titles in the warm set. A Room `Flow` on the warm set's `titleLogos` column does this without
  touching the pass.
- Optional: ask TMDB first for warm-set titles whose `titleLogos` is still null, through the
  existing on-open look-up, so they don't wait hours behind the newest-first pass. Up to ~80 API
  calls, far under TMDB's "40 requests per second range"
  ([TMDB rate limiting](https://developer.themoviedb.org/docs/rate-limiting)).

### 8. A WorkManager job, or `SyncWorker`: no

- `SyncWorker` refreshes every 6 hours, often with no screen (`data/work/SyncWorker.kt:34-49`,
  `:74-93`), and Settee deliberately holds viewer-facing launch work until a screen opens, because
  on a 1 GB Stick it would land on top of a recording (`OpenTvApp.kt:165-171`). Memory warmed there
  is useless (another process lifetime, or cleared on hide), and disk warming is cheap enough to do
  when a screen opens. If anything, run the warmer from `OpenTvApp.opened()` (`OpenTvApp.kt:155-163`),
  after the launch work.

### 9. Memory warm at launch, or idle-time memory warm: no

- Cleared at `UI_HIDDEN` and evicted by posters. Disk warm plus just-in-time promotion gets the same
  result without spending a third of the cache on titles that may not be opened.

## Relaxing "decided at first draw"

What the rule says: "Whether the Hero shows the logo is decided once, when it first draws the
title. A logo that isn't ready then … leaves the written title for that visit"
(`docs/LOOK.md:222`; Listings, `:174`). #659: "It never pops in over text the viewer is reading."
The tests pin it ("a logo ready mid-visit doesn't replace the text", PR body).

- **Decide at the fade-in on the Listings (keeps the rule).** Today the decision is taken when
  `shown` changes, about 200 ms before the name is drawn (`RestingBackdrop.kt:134` vs
  `:157-165`). Reading `ready()` when `Fading` sets `drawn` instead, after the old name has gone,
  is still "when it first draws the title", and gives promotion 200 ms more. On a first rest, with
  nothing to fade out, nothing changes.
- **Wait briefly on the Listings (changes LOOK.md, needs the owner).** Hold the new name's fade-in
  until its logo is ready or a bound passes (the art's load, or ~250 ms), so nothing is ever swapped
  over text. The art already does this (`RestingBackdrop.kt:83-89`) and #659 says the logo "changes
  together with the backdrop". The cost is that the name sometimes appears later than the facts and
  synopsis below it, which fade on their own (`RestingBackdrop.kt:141-148`). Hold them too, or the
  column fills from the bottom.
- **Not on Details.** Details draw their Hero on the first frame, from the handed-over title
  (`LOOK.md:216`, #766), and a new screen's first frame must come within 300 ms (`LOOK.md:404`).
  Holding the title there would leave a gap in the Hero or move the text, which LOOK.md rules out
  ("Late details never move the Highlight", `:224`). Details rely on choose-ahead and promotion.
- **No swap mid-visit, anywhere.** A crossfade from the name to the logo would be the very "pops in
  over text" #659 rejects, and would also add an animation to be frame-timed.

## Recommendation

**Primary: choose ahead in the background, promote on the Highlight, decide at the fade-in.**

1. `TitleLogos` gains `chooseAhead(subjects)` and `promote(subject)` (`ui/vod/HeroTitleLogo.kt:46-59`);
   `CoilTitleLogos` implements them from what it has: `choose()` without the final full-size request
   (`:88-101`), and the `drawn()` request (`:130-141`) with `networkCachePolicy(DISABLED)`.
2. A small `TitleLogoWarmer`, wired in `ServiceLocator` beside `titleLogoLanguage`
   (`core/ServiceLocator.kt:310`), collecting a capped, de-duplicated list of
   subjects from `ViewerLibrary.home()`, `recentMovieIds`/`recentSeries`, `Favourites.titles()` and
   the shown Home and For you rows. It chooses ahead one title at a time on IO, skipping titles
   already chosen (`titleLogo != null`) or without candidates. Started from `OpenTvApp.opened()`
   after `onFirstOpen`'s work (`OpenTvApp.kt:155-200`), restarted when the set changes. Since
   `CoilTitleLogos` is per activity (`MainActivity.kt:153`), the warmer needs the Coil loader and
   `saveTitleLogoChoice` (`CatalogRepository.kt:357`) itself, or `CoilTitleLogos` moves to the graph.
3. Promote on the Highlight where the cards report it (`HomeScreen.kt:604`; `VodBrowse.kt`'s
   `onHighlight`), cancelled when it moves, and from `VodPlayerViewModel` once it has
   `playingTitle` (`VodPlayerViewModel.kt:243-262`).
4. In `BackdropText`, take the `ready()` decision when the new name starts to draw, not when the
   data changes (`RestingBackdrop.kt:134-137`, `:157-165`).
5. Measure on the Stick before merging, with the owner's go-ahead: dropped frames along a For you row
   with promotion on, a press just after the Hero changes, and SVG against PNG (#659's existing
   merge condition); and how often Details opened from Continue Watching show the logo first time.

**Fallback, if the measurement shows promotion arriving too late on the Listings:** with the owner's
agreement, hold the Listings' name, facts and synopsis until the logo is ready or the art has loaded,
bounded, and update `docs/LOOK.md:174`. Details stay as in the primary.

**Leave out:** whole-catalogue logo downloads, WorkManager, memory warming at launch, and any
mid-visit swap.

## Open questions

- How long a disk-only promotion of a typical SVG logo at 960×156 takes on the Stick, and whether
  it drops frames during a press. That decides how much of (4) lands in time.
- Whether clearing Coil's memory at `UI_HIDDEN` should keep the few logos for the warm set (Coil has
  no pinning: it would mean re-promoting them on `ON_START`, which is cheap from disk).
- How many of the viewer's Continue Watching titles have candidates yet after schema 24's re-ask;
  if few, item 7's "ask the warm set first" matters more than the rest.
