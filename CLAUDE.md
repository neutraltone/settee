# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

Settee: a GPL-3.0 IPTV player for Android TV, Fire TV, phones and tablets — one APK, single Gradle
module (`app/`), Kotlin + Jetpack Compose + Room + Media3/ExoPlayer. Sources are Xtream Codes logins,
M3U/M3U8 playlists, Stalker/Ministra portals and Stremio add-ons. **D-pad first**: every UI change must
be fully navigable with a remote (focus order, focus visuals), touch is secondary.

This is **Settee** (`neutraltone/settee`), a personal app that started as a fork of OpenTV (see the
spec, neutraltone/settee#1). The primary target device is a Fire TV Stick. The application ID is
`uk.neutraltone.settee`, but the Kotlin package stays `app.opentv` and the GPL headers still credit the
OpenTV contributors — don't rename either.

## Commands

Requires JDK 17 or newer (CI uses Temurin 17; Gradle 9 also runs on 25) and Android SDK API 37 —
Android Studio provides both. AGP 9 compiles Kotlin itself, so there is no `kotlin.android` plugin;
AGP, the Gradle wrapper, Kotlin and KSP move together (Dependabot's `toolchain` group).
minSdk is 24 (Android 7.0), which WorkManager 2.12 requires. Fire OS 6+ (API 25) is unaffected; Fire
OS 5 (API 22) was already unsupported.

```bash
tools/check/check.py test M3uParserTest     # named test classes; prints each failure's message and line
tools/check/check.py test 'M3uParserTest.some test name'  # one test (backticked names)
tools/check/check.py quick                  # ktlintFormat + detekt + detektTestWaits, after each change
tools/check/check.py sweep                  # kill test processes an abandoned run left spinning, in any checkout of this project
tools/check/check.py benchmark [films|channels|guide]  # time a big provider's refresh paths on host SQLite, for before → after (docs/PERFORMANCE.md)
tools/check/check.py ci                     # what CI's Unit tests step runs: ./gradlew test, both variants (not on this Mac, see below)
./gradlew test                              # all unit tests (what CI runs; not on this Mac, see below)
./gradlew assembleDebug                     # APK → app/build/outputs/apk/debug/
./gradlew installDebug                      # install on the connected emulator/device
adb connect <firestick-ip>:5555             # Fire TV over wifi (enable ADB debugging on the stick)
adb logcat -s OpenTV:* EpgRepository:* SyncWorker:*
python3 tools/stalker_mock.py [port]        # mock Stalker portal with free test streams (live only)
./gradlew ktlintFormat                      # auto-fix formatting (ktlintCheck is what CI runs)
./gradlew detekt detektTestWaits lintDebug  # static analysis, as CI runs it
git config core.hooksPath .githooks         # once per clone: enables the commit-msg hook
tools/check-message-test.sh                 # tests for the commit/PR-title convention
./gradlew recordRoborazziDebug              # screenshots → app/build/outputs/roborazzi/
python3 -m unittest discover -s tools/screenshots  # screenshot comparison tests (needs Pillow)
tools/perf/stick_baseline.py --help         # measure performance on a Fire TV Stick (docs/PERFORMANCE.md)
tools/perf/stick_baseline.py refresh --catalogue '<sizes, seed>'  # time a full refresh's phases and the busy time after it
tools/perf/stick_baseline.py home --catalogue '<sizes, seed>' --movies --shows  # time Home, Movies and Shows opening
python3 tools/perf/big_provider.py [--help]  # made-up big Xtream provider to measure against, login u / p (docs/PERFORMANCE.md)
python3 -m unittest discover -s tools/perf  # tests for that script
python3 -m unittest discover -s tools/check # tests for check.py
python3 -m unittest discover -s tools/ci    # tests for the site-only check and the workflows that use it
python3 -m unittest discover -s tools/signing  # tests for check-apk-signer.sh
python3 -m unittest discover -s tools/keys     # tests for the release's built-in key check
ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile  # regenerate the baseline profile on an Android 13+ TV emulator; commit it (docs/PERFORMANCE.md)
torrentlib/build.sh --test                  # the torrent library's Go tests (needs Go; building the app doesn't)
tools/torrentlib/check-pin.sh               # torrentlib.properties names the build of this Go code (docs/RELEASING.md)
tools/render-launcher-art.sh                # regenerate the mark's drawables, SVGs and launcher PNGs
python3 -m unittest discover -s tools/launcher-art  # every copy of the mark matches its generator
cd site && npm ci && npm run dev            # the website (site/README.md); `npm run build` is what Netlify runs
```

Tests live in `app/src/test` (JUnit4, Truth, Robolectric, Room testing, coroutines-test, Roborazzi for screenshots); there are no
instrumented tests. A UI or view-model test sets up through `TestGraph` (`@get:Rule val testGraph = TestGraph(compose)`), which
counts the graph's background work so a test settles and then checks, and never waits a set time (ADR 0008; how-to in
`docs/ARCHITECTURE.md` › Testing). A repository test over Room runs in real time (`testing { }`), or in virtual time only with
Room on the same dispatcher (`TestGraph(virtualTime = true)`), never `runTest` over a real database. `detektTestWaits` fails a
test that uses `Thread.sleep`, `waitUntil`, `ServiceLocator.get`, a manual looper idle or a Compose rule from outside
`junit4.v2`. Production code a test reaches through the
graph takes its `AppDispatchers` (a class's `dispatchers` parameter), not `Dispatchers.IO`/`Default` by name.

**CI runs the full checks, not your machine.** The developer's Mac is shared by several agent sessions'
Gradle builds, and a full local run of the suite, ktlint, detekt and lint can swap it for hours. Locally,
run only the test class you're working on and `ktlintFormat`; when the work is ready, push, open the PR
with Auto-fix on, and let the PR checks below decide. Never start a second Gradle run while one is still going.

**Run Gradle through `tools/check/check.py`, not `./gradlew … -q | grep`.** Filtering Gradle's output hides
why a test failed, and a command ending in `; echo` or `| tail` reports success whatever Gradle did. The
script prints the reason and exits with Gradle's result. It also deals with a test JVM freezing, which
happens on this Mac when it's short of memory (swap nearly full, several sessions building): one thread
sticks in the kernel re-faulting a page of compiled code, the JVM waits on it for ever, and nothing but
SIGKILL stops it, so a run cut off by a timeout leaves it spinning for hours and makes the next freeze
likelier. After two minutes without a test finishing it asks the test JVM for a thread dump, then kills
it. Give the call that runs it more than its own eight minutes (25 for `all`), or run it in the background:
terminated, it stops its Gradle run first, but killed outright it can't.
A JVM that doesn't answer the dump has frozen, and the script reports `FROZEN`: that is the machine, not
the test it stopped in, so run it again and don't go looking for a bug in the test. One that answers
was waiting for ever in a test, and the script reports `HUNG` with that thread's top frames and the
dump's path (`app/build/threads-<pid>.txt`): that is a real bug, so fix it. CI runs `check.py ci`
(`./gradlew test`, five minutes without a finished test before it dumps), and uploads the dumps with
the test reports. If runs are slow or UI tests time out, run `tools/check/check.py sweep` and check
`sysctl vm.swapusage` before suspecting the change. A test it lists as `SLOW` is waiting on real time and needs fixing, not a longer
timeout.

### PR checks

`.github/workflows/build.yml` runs one job per required check: **Test and assemble** (unit tests, debug
APK, and a fail if the build changed `app/schemas/`), **Android Lint**, **ktlint**, **detekt** (with `detektTestWaits`),
**Screenshot tools** (the Python tests in `tools/screenshots/`, `tools/perf/`, `tools/check/`, `tools/signing/`, `tools/keys/`, `tools/ci/` and `tools/launcher-art/`), **Site** (in `site/`: `npm ci`, `npm test`, `npm run build`, and `npm run check` for
broken links, images and anchors, `npm run check:codes` for error codes, and `npm run check:help` for the app's Help links) and **gitleaks** (every commit
a PR adds, reverted ones included, not other branches; pushes to `main` scan its whole history). **Screenshot tools** also fails if `torrentlib.properties` doesn't name the build of `torrentlib/`'s code. `torrent-library.yml` tests, builds and publishes that library on any branch that changes it (docs/RELEASING.md). `pr-hygiene.yml` runs `tools/check-message-test.sh` and checks the PR title with
`tools/check-message.sh`. Lint and detekt fail only on findings missing from `app/lint-baseline.xml` /
`app/detekt-baseline.xml`: fix a new finding, don't regenerate a baseline to hide it. detekt's
`ForbiddenImport` bans `RoundedCornerShape` outside `ui/design`, where `SetteeShapes` lives. `.gitleaks.toml`
adds rules for Xtream credentials in URLs and MAG MACs; use placeholders such as `u`/`p`, `example.com` or `00:1A:79:00:00:01` in tests.

When a PR or a push to `main` changes only `site/`, the five Android jobs (the ones before Site) pass
without doing their work; Site, gitleaks and PR title always run. `tools/ci/site-only.sh` decides, as
the second step of each of those jobs, and any doubt or failure means the work is done. Every step
added to one of them needs the same `if:`, which `tools/ci/test_workflows.py` checks. Never make them
depend on another job: GitHub counts a skipped required check as passed. `docs/PRIVACY.md` is
outside `site/`, so changing it runs everything. `release.yml` trusts Test and assemble only if its
**Unit tests** step ran, so don't rename that step.

`RoomMigrationTest` walks every exported schema to the latest with `OpenTvDatabase.MIGRATIONS`.

Branch protection requires a PR to be up to date with `main` before it merges. Two PRs that were each
green on their own base have broken `main` this way before, and a merge queue isn't available for a
user-owned repo. If a PR is behind, use **Update branch** and let CI run again.

**A failing test your PR doesn't touch is flaky, not yours to fix there.** Re-run the failed job once
and comment on #617 (the test, its line, the run, and whether the re-run passed). Don't open a
one-test `test:` PR: look on #617 for a cause several tests share, and fix that. Two have been: tests
that couldn't see when Room and IO work had finished (#615, #616), and the older Compose rule drawing a
screen off the main thread (ADR 0008). If it fails again on the re-run, or your PR touches it,
it's real: fix it in the PR. Don't add a test-retry plugin; a test that passes on retry is still flaky.

`screenshots.yml` renders the screenshots of a PR's merge base and head in one job, and writes a before |
after table of the changed screens into the description between `<!-- screenshots:start -->` markers,
uploading the images with `gh --attach` as `RELEASE_PLEASE_TOKEN`, since Actions' own token can't (later pushes also get a comment of what changed since the
previous one). It only reports, never fails, and skips Dependabot, release-please and PRs that only touch `site/`. Nothing is
committed: there are no reference images.

The debug build has `applicationIdSuffix = ".debug"` (`uk.neutraltone.settee.debug`), so it installs
alongside a release build without touching its data. A release build made without `KEYSTORE_PATH` (any
local `./gradlew assembleRelease`) is debug-signed, so it gets `.pr` (`uk.neutraltone.settee.pr`), the
label "Settee Release" and a RELEASE badge from `app/src/local`; CI's signed builds never do.

## Architecture

The non-obvious decisions are documented in `docs/ARCHITECTURE.md` — read it before changing EPG sync,
catalogue refresh, playback or Xtream parsing. The big picture:

- **No backend, ever.** Everything lives on-device in SQLite. Multi-device features (`sync/`) work
  peer-to-peer over LAN/Tailscale or via the user's own NAS (SMB). Don't add anything that needs a
  server the project must run.
- **`core/ServiceLocator.kt` is the whole dependency graph** (hand-rolled, no Hilt — deliberate). View
  models get dependencies via `ServiceLocator.get(app)`; new repositories/services are wired there.
- **Layers:** `data/remote` (provider clients) → `data/repo` (repositories: `CatalogRepository`,
  `EpgRepository`, `SourceRepository`, …) → `ui/OpenTvViewModels.kt` (most view models in one file) →
  Compose screens under `ui/`. `data/model/Models.kt` entities double as domain models.
- **Navigation:** `MainActivity.kt` owns the `NavHost` and the `Routes` object. `ui/MainScreen.kt` is the
  tabbed shell (`enum class Tab`: Home, Live, Movies, Shows, Recordings). Home is always first and is
  where the app opens; the content-type tabs are toggled by settings. `KeptShell.kt` draws the main
  screen beside the `NavHost` (its `Routes.MAIN` destination is empty), so it stays built under every
  screen but a player and Back finds it as it was. The selected tab lives on the
  main screen's back stack entry (`BackNavigation.kt`), not in `remember`, so it survives a player
  over it, and Android restoring the app comes back on the tab it was on. Where Back goes
  from the players is decided there too. Every forward move goes through `FromScreen`
  (`navController.from(entry).open(route)`), so a second OK during the screen change doesn't open a
  page or player twice; never call `navigate` from a screen's callback (`docs/ARCHITECTURE.md`).
- **Settings** are in `core/AppSettings.kt` (exposed as `StateFlow`s, e.g. `activeProfileId`).
- **Look:** `ui/design` is Settee's design system (ADR 0006, values from `docs/LOOK.md`): tokens
  (`SetteeColors`, `SetteeType`, `SetteeShapes`, `SetteeSpace`, `SetteeMotion`), `SetteeTheme`, `HighlightSurface`, `Text`,
  `Icon`, `ScreenFrame`, the Side Panel family (`SidePanel`, `ConfirmPanel`, `NotesPanel`) and `AerialTv`
  for waiting. Settee is always dark, and has no Material 3: build from `ui/design` and Compose foundation
  (`material-icons-extended` is only icons). `ui/design` never imports `app.opentv.data` (`DesignBoundaryTest`).
  The fonts ship unmodified, recorded in `app/src/main/assets/licences/FONTS.md`.

### Data rules that are easy to break

- **Catalogue refresh merges, never wipes.** `ChannelDao.replaceCatalogue` carries `hidden`, `sortIndex`,
  custom names and EPG overrides across by `streamId`; M3U `streamId`s are stable FNV-1a hashes.
  Favourites aren't on the rows: they match by source name plus `streamId` (series: `seriesId`), so
  anything that changes those ids silently drops them. Renaming a source goes through `SourceDao`'s
  `carryName`, which moves every row kept by source name, and travels as a dated provider rename (ADR 0004).
- **EPG never deletes before it has the replacement**: batched writes of 500 that replace each stored slot, pruning by age only after
  success. Times are UTC epoch millis everywhere; convert to local only when drawing.
- **SQLite bound-variable limit:** never write `IN (:hugeList)` / `NOT IN (:everyId)` over catalogue-sized
  lists — use sync stamps or time-window queries and group in memory.
- **Xtream JSON is parsed by hand** (`JsonElement`, nullable accessors) because panels vary field types.
  Don't convert it to `@Serializable` models. VOD failures must never cost the live channel list.
- **Episodes are fetched lazily** (`CatalogRepository.ensureEpisodes`) when a series is opened, not during
  catalogue sync — don't assume a series' episodes are in the DB.

### Watch state, favourites, profiles

- **`data/repo/ViewerLibrary` owns all per-Profile watch state and Favourites**: it records progress,
  answers each title's `WatchStatus` (Watched, In Progress, Unwatched), resume points and the In Progress
  list, merges synced positions newest-wins, and sets and lists Favourites. Screens and sync go through
  it, never `PlaybackPositionDao` or `FavouriteDao`.
  Watched = past 93%, everywhere (status, resume, Continue Watching). Live TV is never resumed.
- Resume points are `PlaybackPosition`, keyed `(profileId, mediaKey)` where `mediaKey` is `movie:<localId>`
  or `ep:<localId>` (local Room row ids).
- Favourites belong to a Profile (ADR 0001): the `favourites` table is keyed `(profileId, kind, source,
  itemId)` — the source's name and the provider's `streamId` (channels, movies) or `seriesId` (series) —
  never the stream URL, which Xtream changes with the live format and the account password. So they
  survive a catalogue refresh and match across devices. Hidden channels and channel order stay
  device-wide columns on `channels`, with when a viewer last hid or showed each in `channel_hidden_changes`. Sync carries each Profile's Favourites under its name and positions, both
  newest-wins (`sync/SyncData.kt`); an unstarred Favourite stays as a row marked removed, so every read leaves those out. A title travels as its source's name plus the
  provider's id, never a stream URL, so a bundle holds no credentials (ADR 0004). Each store exports
  and imports its own items, identity and merge included; `SyncEngine` only collects, encodes, carries
  and counts. Keep new watch/favourite state syncable the same way.
- Continue Watching comes from `ViewerLibrary.continueWatchingMovies()` / `continueWatchingSeries()` (one card per
  series: its In Progress episode or else its Up Next); `VodViewModel` adds titles and artwork per tab.

### Database migrations

Room schema version lives in `data/db/OpenTvDatabase.kt`; schemas are exported to `app/schemas/`. The
schema restarted at version 1 for Settee, with none of upstream's migrations.

**Every schema change needs a real migration** (#334): bump the version, commit the newly exported
schema, and add a hand-written `Migration` to `OpenTvDatabase.MIGRATIONS` that matches Room's generated
DDL, so Favourites survive. Room throws on a missing one; nothing falls back to a wipe. The only
databases rebuilt empty are strangers, `WIPED_SCHEMAS` in `OpenTvDatabase`: 1–8 (v0.2.0–v0.4.0, from
before migrations were kept) and upstream OpenTV's 11. Never add a Settee schema from 9 on to that
list. `OpenTvDatabaseTest` pins which are wiped and which migrate.

### Playback

`player/PlayerController` keeps one `ExoPlayer` per screen and swaps media items (debounced 350 ms;
never release/rebuild on channel change). Retries 403/429/5xx with backoff; not 401/404/410.
`PlaybackErrors` turns failures into actionable sentences — don't hide them. Every error, in playback
or not, is a sentence plus a detail line (code · kind · status · format) drawn by `ui/design`'s
`ErrorMessage`; `ErrorWording` words failures outside playback. `docs/ERRORS.md` lists them all:
keep it up to date whenever a mapping changes or a new failure can reach the screen. Each problem has a
stable code (`core/ErrorCode.kt`, such as `P12`), listed there and never changed or reused once released,
and an entry in the website's troubleshooting page (`site/content/docs/09.troubleshooting.md`). A new or
changed error updates its entry too. `ErrorCodesTest` and the Site check fail when they differ.

## Conventions

- **Clean-room rule:** never copy or decompile code from another IPTV app.
- Every `.kt` file starts with the GPL header block used throughout the repo.
- Comments explain *why* an obvious approach was rejected (see `EpgRepository`, `PlayerController`); don't
  restate code.
- **Docs:** a PR that changes how something is used updates its page under `site/content/docs/` in the
  same PR, like `docs/ERRORS.md`. Pages link to each other by address (`/docs/install`), and a released
  address never disappears: a page that moves gets a redirect in `site/netlify.toml`.
- **Help links:** `core/HelpTopic.kt` holds every website page the app links to, and the site's address.
  Write neither anywhere else in the app, and never have the app contact the site. A released slug or
  anchor never disappears, because installed versions link to it: moving a page means adding a redirect
  and changing its slug there. `npm run check:help` reads the table as text, so keep its shape.
- **Screenshots:** a ticket that changes a screen adds or updates screenshot coverage in that screen's UI
  tests: the screen with its initial highlight showing, plus each state the tests already cover.
  A screenshot is one extra `captureScreen("<screen>_<state>")` line in an existing test, not a
  separate suite; `app/src/test/java/app/opentv/Screenshots.kt` has the setup (1080p TV qualifiers,
  `setTvContent`, `PlaceholderArtwork` for Coil). Existing screens get coverage only when a ticket
  touches them.
- User-facing strings go in `res/values/strings.xml`, and every new or changed string and plural goes into
  all 30 offered `values-*` languages in the same change, each plural with every quantity its language
  needs, using the terms in `app/src/main/translation-terms.md`. Nothing falls back to English: Lint's
  `MissingTranslation` and `MissingQuantity` fail CI on a gap.
- **Commits and PR titles** follow `type(#issue): description`, e.g. `feat(#12): add series rules`. The
  issue is required for `feat`, `fix`, `refactor` and `perf`, optional for `docs`, `chore`, `ci`, `test`
  and `build`; `!` before the colon marks a breaking change; release-please's `chore(main): release
  x.y.z` also passes. `tools/check-message.sh` is the rule, shared by the `.githooks/commit-msg` hook
  (enable with `git config core.hooksPath .githooks`) and the PR title check. The hook lets git's own
  `Merge …`, `Revert "…"` and `fixup!`/`squash!`/`amend!` messages through; PR titles get no such
  exemption.
- **`feat`, `fix` and `perf` titles describe what a viewer notices** ("episodes show how far through
  them you are", not "add ViewerLibrary"), because release-please turns them into `CHANGELOG.md` and
  the app shows that, filtered by `update/ReleaseNotes`, as its What's new and update-available notes.
  Other types never reach a viewer. A PR that only changes the website (`site/`) is titled `docs`,
  `chore`, `ci` or `build`, never `feat`, `fix` or `perf`, which would put it in the app's What's new.
- **Releases:** one branch and PR per ticket, squash-merged so the PR title becomes the commit on
  `main`. release-please (`.github/workflows/release-please.yml`) keeps a `chore(main): release x.y.z`
  PR open that bumps `appVersionName` in `app/build.gradle.kts` (`versionCode` is derived from it) and
  adds the `CHANGELOG.md` entry from `feat`/`fix`/`perf` commits. Merge that PR to ship: it tags
  `vx.y.z`, creates the GitHub release and calls `release.yml` to attach the APKs. Don't bump versions,
  edit released `CHANGELOG.md` entries or push tags by hand. Local release builds fall back to the debug key
  without keystore secrets, but `release.yml` fails rather than attach an APK that isn't signed with
  the release key (`tools/check-apk-signer.sh`) — see `docs/RELEASING.md`.
- The in-app updater checks `UpdateChecker.REPO_SLUG` (`neutraltone/settee`) and installs the release's
  versioned `settee-<tag>.apk`; the release workflow also publishes a fixed-name `settee.apk` for the
  Downloader short code. Keep both names in step with `GitHubRelease.apkAsset`.
- Never put provider URLs, usernames, passwords or MACs in logs, tests or fixtures.
- **Baseline profile** (`docs/PERFORMANCE.md`): don't suggest regenerating it on ordinary PRs. Raise it only
  when `BaselineProfileTest` fails, or when preparing a release whose changes reworked the screens the
  journeys walk (check with the `git diff` in that doc). When regenerating, follow that doc's steps for
  fixing a journey before doing full runs.
- **Starting a ticket moves its card to In progress** on the project board, before the first commit,
  and opening its PR moves it to In review (`docs/agents/issue-tracker.md`, Project board status). A
  ticket not on the board yet is added first.
- **When a ticket's fix is green, carry on to review; don't stop at the commit.** Run
  `/mattpocock-skills:code-review` against `origin/main` (not the built-in `/code-review`, and not local
  `main`, which lags in a worktree), ask the user which findings to fix, fix only those, then open the
  PR with `/pr` and Auto-fix on (`docs/WORKFLOW.md`, steps 6 and 7).

## Agent skills

The skills (Matt Pocock's, Impeccable, Emil Kowalski's) are installed per user, not in this repo.
`docs/WORKFLOW.md` lists them, how to install them, and the process they slot into; keep it up to
date when the skills or the process change.

### Issue tracker

Issues live in GitHub Issues on `neutraltone/settee`, via the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five canonical labels, unchanged: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` plus `docs/adr/` at the repo root, created lazily. See `docs/agents/domain.md`.
