# Performance on the Fire TV Stick

The baseline every later visual decision is checked against (#84). It says how Settee performs today; what it can afford is the budget in [LOOK.md](LOOK.md#motion-and-cost), set in #156. Rerun the method after a change and compare it with the tables below.

## What was measured

| | |
|---|---|
| Stick | Model code `AFTSS` (`sheldon`). Amazon lists this code for both the Fire TV Stick Lite (2020) and the Stick HD (2024), so it doesn't say which one this is |
| Hardware | MT8695, PowerVR GE8300, 922 MB usable RAM, 1920x1080, 60 Hz |
| Software | Fire OS 7.7.1.7, API 28 |
| Build | Release, not debuggable, version 0.4.0, from `244a3f9`, compiled `speed-profile`. The APK's baseline profile came only from its libraries: Settee had no profile of its own until #148 (see Baseline profile below) |
| Catalogue | 16,830 channels, with a guide for 3,034 of them. Movie and series counts weren't recorded |
| Date | 2026-11-05 |

**What's missing:** Home had four rows of new titles and no Continue Watching or Favourites rows, so those cards haven't been measured.

## Results

A frame has 16.7 ms at 60 Hz. Each table gives the median across runs, except the worst frame and response, which are the worst of any run.

### Frame timing

| Moving | Runs | Frames per run | Janky | p50 | p95 | p99 | Worst |
|---|---|---|---:|---:|---:|---:|---:|
| Home, along a row, 250 ms between presses | 5 | 353 | 1.7% | 9 ms | 14 ms | 17 ms | 21 ms |
| Home, between rows, 500 ms between presses | 5 | 76 | 43% | 13 ms | 44 ms | 57 ms | 61 ms |
| Home, holding Right for 2 s | 3 | 96 | 26% | 14 ms | 20 ms | 25 ms | 30 ms |
| Guide, between channels, 250 ms between presses | 5 | 560 | 79% | 20 ms | 40 ms | 61 ms | 113 ms |
| Guide, holding Down for 2 s | 3 | 33 | 63% | 19 ms | 85 ms | 101 ms | 800 ms |

The held runs varied the most: jank on Home ranged from 15% to 82%, and the guide's p95 from 73 ms to 550 ms.

### Highlight response

From the key press to the first frame drawn after it, one press at a time with 1 s between presses.

| Moving | Presses | Median | Worst |
|---|---:|---:|---:|
| Home, along a row | 20 | 27 ms | 57 ms |
| Home, between rows | 12 | 25 ms | 32 ms |
| Guide, between channels | 20 | 54 ms | 84 ms |

**Margin of error:** the key event's time is in whole milliseconds, and a finished frame can wait up to one more 16.7 ms frame to leave the Stick. The remote's radio and the TV's own lag come on top and weren't measured, so these figures are the Stick's part of the delay, not what a viewer sees in total. Nor do they prove the highlight had visibly moved by that frame, only that the frame came after the press. In a one-off press-by-press check, the movement between Home rows took about 320 ms to finish drawing.

### Cold start

Seven runs from a force-stop, on a device with the app's files already cached, opening on Home.

| | Median | Range |
|---|---:|---:|
| First frame (Android's `Displayed` time) | 651 ms | 643-1,254 ms |
| Home stops drawing | 2.85 s | 2.72-4.36 s |

The slowest of both was the first run. Memory at Home after a cold start was 86 MB (PSS), with 296 MB available on the device.

### Rows after a cold start (#582)

When each of Home's rows, and Movies' and Shows' Continue Watching and Recently Added, first had its cards, from process start. Five cold starts of each build, compiled `speed-profile`, on 2026-11-20, with a Profile of at least 4 titles in Continue Watching, favourite films, shows and channels, and a big Xtream provider. Movies and Shows were opened with the remote's keys as soon as the app had drawn, which adds about 2 s to their Continue Watching.

| Median (range) | Before, `62d1574c` | `main`, `1cd4ee49` | #582 merged with `main` |
|---|---:|---:|---:|
| Home, Continue Watching | 1.7 s (1.6-2.0) | 2.2 s (1.8-2.7) | 2.2 s (1.8-3.2) |
| Home, every row | 32.3 s (29.6-34.9) | 29.4 s (28.9-30.0) | 4.8 s (4.3-5.0) |
| Movies, Continue Watching | 4.1 s (3.6-4.6) | | 4.3 s (3.8-4.7) |
| Movies, Recently Added | 34.8 s (33.2-39.2) | | 7.3 s (6.7-7.6) |
| Shows, Continue Watching | 4.6 s (4.3-5.4) | | 4.3 s (4.2-6.4) |
| Shows, Recently Added | 19.8 s (18.6-20.9) | | 6.9 s (6.7-8.8) |

Recently Added was the row everything waited for: it waits on films and shows being grouped into titles, which a film-details lookup kept restarting. With #582 it comes within a few seconds of the 3 s a list waits for that grouping before showing every row, so a title can show twice until the grouping comes. Continue Watching didn't move: about 2 s from process start, against LOOK.md's 300 ms, which speed alone won't reach.

**How:** a temporary log line in each row's flow, never committed, logged the time since `Process.getStartUptimeMillis()` the first time each row's value arrived, and `adb logcat` collected it after each cold start. Screen recordings were tried first and dropped: covers fill in as the provider's posters download, so artwork timed the network.

### Catalogue refresh (#661)

Settee's own time for a full refresh of a big Xtream provider, the network wait left out, from the `catalogue-refresh` Slow Journey reports the Stick sent while that journey's threshold was a provisional 60 s. 30 refreshes, from 2026-11-24 to 2026-11-29, on releases 1.6.0 and 1.7.0, `production` and `pr` builds, all on this model of Stick. The scheduled refresh every 6 hours sent most of them. The provider's catalogue size isn't in the reports.

| | Median | Range |
|---|---:|---:|
| Settee's own time | about 92 s | 79-110 s, and two of 234 s and 255 s |
| Waiting on the network | about 235 s | 194-386 s |

The medians are between the two releases' own: 91.0 s and 92.4 s of Settee's time, 238.9 s and 233.3 s of network. The 234 s refresh ran while the Stick was playing a stream on the same build, and the 255 s one most likely while the viewer was browsing Shows, so both shared the CPU. Free memory was 250-400 MB. `catalogue-refresh`'s threshold was 270 s from these, about 2.9× the median (ADR 0010), until #721 set it from the next section's measurements. How Settee's own time divides between channels, films and shows, and the guide, on a made-up provider of known size, is in the next section.

### A big provider before and after #675 (#716)

`tools/perf/stick_baseline.py refresh` and `home --movies --shows` (below) on the Stick, AFTSS on Fire OS 7.7.1.8, `uk.neutraltone.settee.pr` 1.9.0 compiled `speed-profile`, with `big_provider.py --seed 1` at its defaults as the only source: 16,830 channels, 3,034 of them in a guide of 527,391 programmes over 7 days (22 MB gzipped, 171 MB of XML), 40,000 films and 10,000 shows of 10 episodes. Before is PR #738's single scripted run at `624446ec` on 2026-12-07 (guide from that day). After is the integration branch, the app at `3e83a7f4`, on 2026-12-08 (guide from that day): 3 refreshes and 5 cold starts of Home with each tab, medians with ranges. Both refreshes are scripted the same way, so each also runs alongside the start-up guide sync.

| Refresh phase, total / own | Before | After |
|---|---:|---:|
| channels | 29.5 s / 15.1 s | 12.9 s (12.8-13.5) / 7.2 s (6.8-7.6) |
| movies-and-shows | 104.6 s / 40.0 s | 44.6 s (38.5-46.6) / 16.8 s (15.9-16.9) |
| guide | 431.7 s / 4.6 s, timed out with about 300,000 programmes | 482.2 s (477.1-498.9) / 9.6 s (9.1-11.2), all of them |
| matching | 1.8 s / 1.3 s | 4.7 s (4.6-5.0) / the same |
| catalogue-refresh | 567.6 s / **61.0 s** | 539.4 s (538.2-563.6) / **38.6 s (36.8-39.9)** |
| busy after | 2.6 s | 0 s (0-40.7) |
| CPU in the refresh | 499 s | 425 s (425-436) |

| Cold start, from process start or the tab's press | Before | After |
|---|---:|---:|
| Home first frame | 869 ms | 860 ms (781-1010) |
| Home first row | 3.06 s | 2.72 s (2.63-3.06) |
| Movies first row, suggestions | 0.78 s, 3.20 s | 0.65 s (0.55-0.73), 2.89 s (2.83-2.97) |
| Shows first row, suggestions | 0.79 s, 3.52 s | 0.58 s (0.46-0.64), 3.29 s (2.79-3.39) |

Movies drew neither mark in one of the five runs, so its figures are from four. Home kept drawing until the 40 s wait ran out, as before.

**The guide is now the slowest phase by far,** about 8 of the refresh's 9 minutes, and it is the Stick's own work: the Mac serving it sends all 22 MB in 8.5 s, but the guide is unzipped and parsed as it streams, at about one core. That work happens inside the download, so `waited_ms` counts it and the guide's own time (9.6 s, the writes) understates it. Matching takes longer than before only because the whole guide now arrives.

**#750 came out on these numbers.** It staged films and shows to disk, decoded, before their save's transaction, so SQLite's writer was free sooner; on the developer's machine it made the phase slower. A build of the same commit without it (`05e21f76`, not merged), 3 refreshes the same day on the same data, was quicker on the Stick too, and the guide and the time after the refresh were no better with it:

| Median (range) | With #750 | Without |
|---|---:|---:|
| movies-and-shows, total | 44.6 s (38.5-46.6) | 37.0 s (34.6-39.1) |
| movies-and-shows, own | 16.8 s (15.9-16.9) | 14.8 s (14.4-15.6) |
| guide, total | 482.2 s (477.1-498.9) | 482.7 s (468.5-492.3) |
| catalogue-refresh, own | 38.6 s (36.8-39.9) | 36.5 s (35.3-37.5) |
| CPU in the refresh | 425 s (425-436) | 415 s (404-423) |
| busy after | 0 s (0-40.7) | 0 s (0-1.4) |

The tables above are with #750; what merged is without it, so its movies-and-shows phase is nearer the right-hand column.

**#697's check:** after a cold start, opening a film from Movies, playing it (the made-up provider's stream can't be played, so it stopped at error P6), marking it watched on its details page and going Back, Movies had its rows filled and rebuilt within a second, and logcat had no `CursorWindow: Window is full` warnings.

### Shows not waiting for the films' suggestions (#506)

`home --movies --shows`, 5 cold starts of each tab, on the same Stick, data and `.pr` build setup as above, both builds compiled `speed-profile`, on 2026-12-09 (guide from that day). Before is `main` at `1bcabfee`. After is PR #753 at `3683502a`, which gives films and shows their own lock and builds the open tab's kind first. Before that, Shows waited for every film to be ranked.

| Cold start, from process start or the tab's press | Before | After |
|---|---:|---:|
| Home first row | 1.90 s (1.79-2.00) | 1.80 s (1.56-2.09) |
| Movies first row, suggestions | 0.27 s (0.17-0.29), 2.54 s (2.39-2.70) | 0.22 s (0.08-0.30), 2.65 s (2.57-2.85) |
| Shows first row, suggestions | 0.20 s (0.17-0.29), 2.91 s (2.83-3.14) | 0.27 s (0.18-0.38), **1.36 s (1.29-1.46)** |

Shows' suggestions arrive in under half the time. Movies' are unchanged within their ranges, since Movies still builds films first. Today's first rows are quicker than #716's on both builds, so compare within this table, not with the one above.

### Movies' and Shows' suggestions kept from the last run (#754)

`home --movies --shows`, 5 cold starts of each tab, on the same Stick, data and `.pr` build setup as above, both builds compiled `speed-profile`, on 2026-12-09 (guide from that day), each start running alongside the start-up guide sync. Before is `main` at `7b794257`. After is PR #755 at `c6434a41`, after one cold start that opened both tabs and saved their rows, with nothing watched or refreshed since, so the saved rows' key matched and nothing was rebuilt.

| Cold start, from process start or the tab's press | Before | After |
|---|---:|---:|
| Home first frame, first row | 1.15 s (1.03-1.31), 3.60 s (3.19-3.88) | 0.79 s (0.76-0.86), 2.84 s (2.77-2.90) |
| Movies first row, suggestions | 0.50 s (0.44-0.81), 3.88 s (3.37-3.91) | 0.74 s (0.43-1.07), **1.39 s (1.18-1.59)** |
| Shows first row, suggestions | 0.80 s (0.72-0.89), 2.68 s (2.56-2.84) | 0.78 s (0.76-0.80), **1.29 s (1.26-1.31)** |

Movies' suggestions come 2.5 s sooner and Shows' 1.4 s sooner, about half a second after each tab's first row rather than two to three seconds. Shows' after figures are from 2 runs: in the other 3, Shows had drawn both marks while the highlight was passing over it in the rail, inside the script's 1 s pause before `SELECT`, so the timer started after they'd been logged and the press opened a card. Those runs were quicker than the two that counted. Home's quicker start on the after build may come from not rebuilding the suggestions, but nothing here separates that from the guide sync's timing, so take it as unexplained. Both builds were slower this afternoon than in the morning's table above, so compare within this one.

With the key matching, `VodFeeds` logs nothing. After a refresh or something watched, the saved rows still draw at once and the rebuild runs behind them, logging its `grouping_ms` and `picks_ms`; that case wasn't measured.

### Looking up a title's TMDB matches (#815)

On the same Stick and `.pr` build setup as above, both builds compiled `speed-profile`, on 2026-12-14, with the real provider plus `tools/perf/big_provider.py --seed 1 --guide-start 2026-12-13` (40,000 films, 10,000 shows) loaded. Before is `main` at `4659c09b`, schema 24. After is PR #816, the same code as `c694ace6`, installed over the `main` build so the database migrated to 25 and gained the `tmdbId` indexes. A temporary log line, not committed, timed every `picksWithTmdbIds` and `byTmdbId` call. Back → page drawn runs from the Back key event to the page's first frame (`TitlePageDrawn`).

Journey, 10 times per build: on Inception's page, open Paycheck (the first card in More like this), wait 2.5 s, press Back. For shows, from Breaking Bad to Better Call Saul and Back. Each build was measured during a refresh's guide phase, with 1–3 cores busy, and while quiet, after a refresh with the guides switched off. Median (p90) in ms:

| | Before | After |
|---|---:|---:|
| **During a refresh** | | |
| Films, `picksWithTmdbIds` | 193.6 (249.8) | **6.7 (21.7)** |
| Films, `byTmdbId` | 177.6 (197.8) | **4.3 (14.9)** |
| Shows, `picksWithTmdbIds` | 57.6 (89.5) | **7.6 (21.2)** |
| Films, Back → page drawn | 371.5 | 442.5 |
| Shows, Back → page drawn | 222.5 | 249.5 |
| **Quiet** | | |
| Films, `picksWithTmdbIds` | 154.2 (175.1) | **3.0 (5.2)** |
| Films, `byTmdbId` | 120.6 (152.7) | **5.1 (29.0)** |
| Shows, `picksWithTmdbIds` | 54.1 (62.4) | **5.1 (11.1)** |
| Films, Back → page drawn | 318.5 | 292.0 |
| Shows, Back → page drawn | 195.0 | 184.0 |

Every lookup is 87–98% faster. Back in this journey didn't change noticeably: its differences, −27 to +71 ms, are within run-to-run spread (films during a refresh ranged 278–534 ms before and 346–837 ms after). The page Back returns to is already built and runs no lookup.

The difference shows when lookups compete with a refresh's writes. Back from Inception's player, while the refresh was writing the made-up provider's films and shows, drew the page in 19,476 ms before and 2,184 ms after. Trending's lookups took 18,076 and 17,724 ms before, and 47 and 131 ms after. That was one try per build, so it's an observation.

The same wait reached a viewer on 1.11.0: Sentry's SETTEE-ANDROID-W, on 2026-12-14, recorded Back from a Walking Dead episode to its show page taking 30.3 s with no refresh running and 0.6 s of network. At 3 s and 10 s, all four database threads were scanning a table, one of them in `MovieDao.picksWithTmdbIds`.

## What stands out

- **The guide is the weakest screen.** Most of its frames miss the deadline, and holding Down draws about a third as many frames as holding Right on Home.
- **Moving between Home rows costs far more than moving along one:** 43% janky against 1.7%.
- **The guide takes the Stick about 8 minutes to parse on a big provider** (#716, above), at about a core, while nothing but the progress bar says so. An earlier hand-sampled note had the app busy at 1-1.3 cores for 3.5 minutes after the "Building the TV guide" bar had gone and blamed the matcher's writes. Measured since, the app is quiet within 0-41 s of a refresh ending (median 0 s of 3), and matching takes under 5 s, so those minutes were most likely the guide still parsing. Scrolling wasn't measured during it.
- **A debug build is no guide.** Its first launch drew its first frame in 12.3 s, against 1.5 s for a release build's first launch, both with no provider added.

## How to measure

1. Build from `main` with `./gradlew assembleRelease` and install it. A local release build is a separate app (`uk.neutraltone.settee.pr`, "Settee Release") from both the real release and the debug build, with its own data. `stick_baseline.py` measures it unless given another `--package`, and the `<package>` in the commands below is it. `dumpsys activity activities | grep mResumedActivity` says which is in front.
2. Add a provider and fill Home, and record what's on it and the catalogue's size, along with the commit. This baseline's Home is described above, so note any difference. Wait until the app is idle, because the guide matcher runs on after its progress bar has gone: `/proc/<pid>/stat` fields 14 and 15 should stop rising. The last channel count is in `adb logcat -d -s EpgRepository:I`.
3. Stop the debug build so it isn't taking memory: `adb shell am force-stop uk.neutraltone.settee.debug`.
4. Put the highlight in place and check with a screenshot, before and after each run:

   ```bash
   adb exec-out screencap -p > position.png
   ```

   Every key pattern must end where it began. A held Left that runs past the first card lands on the rail, and the rest of the run then measures the rail.

5. Run the measurements, with cold start last because it restarts the app. These are for the bottom row of Home:

   ```bash
   export ANDROID_SERIAL=<stick-ip>:5555
   tools/perf/stick_baseline.py highlight --label home-along-row --keys 'RIGHT*10,LEFT*10'
   tools/perf/stick_baseline.py highlight --label home-between-rows --keys 'UP*3,DOWN*3,UP*3,DOWN*3'
   tools/perf/stick_baseline.py scroll --label home-along-row --keys 'RIGHT*12,LEFT*12' --gap-ms 250 --runs 5
   tools/perf/stick_baseline.py scroll --label home-between-rows --keys 'UP*3,DOWN*3' --gap-ms 500 --runs 5
   tools/perf/stick_baseline.py scroll --label home-held-right --keys RIGHT --hold-ms 2000 --gap-ms 800 --runs 1
   ```

   In the guide, with the highlight on the first channel of a long category and the Live Preview playing:

   ```bash
   tools/perf/stick_baseline.py highlight --label guide --keys 'DOWN*10,UP*10'
   tools/perf/stick_baseline.py scroll --label guide --keys 'DOWN*20,UP*20' --gap-ms 250 --runs 5
   tools/perf/stick_baseline.py scroll --label guide-held-down --keys DOWN --hold-ms 2000 --gap-ms 800 --runs 1
   tools/perf/stick_baseline.py cold-start --runs 7 --settle-s 20
   ```

   Repeat the held runs three times, moving back between them without measuring: hold the opposite key for slightly less time, so it can't overshoot.

6. Check that `dexopt` in each result matches the baseline's, as it affects cold start and early scrolling. The tables take the median of each column across a command's `runs`, which the script doesn't do for you except for jank and p95. The worst frame is the worst of any run.

### A made-up big provider

`tools/perf/big_provider.py` serves a made-up Xtream provider of a chosen size from the developer's machine, so measurements of a big catalogue repeat and no real provider is involved (#717). It answers every `player_api.php` action a Catalogue Refresh and opening a show call, and those for opening a film or show, an XMLTV guide at `xmltv.php`, and stream addresses that redirect to a free test stream. Its defaults are the big provider above: 16,830 channels, 3,034 of them in the guide, 40,000 films, 10,000 shows of 10 episodes each and 7 days of guide. Numbers come as numbers or as strings and optional fields are sometimes missing, as real panels send them, so parsing costs what it does on a real one.

```bash
python3 tools/perf/big_provider.py                  # the defaults above, on port 8080
python3 tools/perf/big_provider.py --films 100000 --shows 25000 --port 9000
python3 tools/perf/big_provider.py --help           # every size, the seed and the guide's start day
```

It prints the address to add in Settee as an Xtream Codes source, with the username `u` and password `p`: the Stick must reach this machine on the LAN. The same seed, sizes and guide start always give byte-identical replies. The guide starts at midnight UTC on the day the server starts, so it covers now; pass `--guide-start` to repeat an earlier run's guide exactly. At the defaults the film list is about 22 MB and the guide about 170 MB, uncompressed, and generating the guide takes about 10 s on an M-series Mac. Record the sizes and seed with the numbers.

The script doesn't produce the 320 ms row movement, the memory figures or the debug comparison, which were one-off checks: `dumpsys gfxinfo <package> framestats` after a press, `dumpsys meminfo <package>` and `/proc/meminfo`, and Android's `Displayed` log line.

### A refresh's phases in logcat (#718)

Each full Catalogue Refresh (the periodic one and Refresh now) logs how long each phase took, at info level under the `CatalogueRefresh` tag. Release builds keep these lines, the `.pr` build included, so `adb logcat -s CatalogueRefresh:I` reads them on the Stick. One line per phase, in this order: `channels` then `movies-and-shows` for each provider in turn, then `guide` (downloading, parsing and writing the guide, including any wait for a guide pass already running), then `matching` (the guide's channel matcher, `EpgRepository.runMatcher`, or counting the matches when nothing changed and it's skipped), then `catalogue-refresh` (the whole journey, written when the catalogue and guide are), then `series-rules` (the series rules' rescan). Work the matcher's writes set off afterwards, such as Home re-running its queries, is in no line. A phase that's switched off or doesn't run, such as movies and shows after a provider's channels failed, has no line; one that ran and failed has a line saying so.

**The guide matcher runs inside the `catalogue-refresh` journey**, before it ends, not after it as #675's spec assumed: the guide's pass writes the guide and then matches it (`EpgRepository.writeGuides`, then `match`), and the journey ends only once both are done. So `matching`'s time is part of the `catalogue-refresh` line and of a Slow Journey report's own time. `series-rules` runs after the journey ends and isn't.

```
phase=<name> provider=<n|all> kind=<kind> ms=<total> waited_ms=<waited> outcome=<outcome>
```

- `provider` is the provider's place in the refresh, from 1, or `all` for a phase that isn't one provider's.
- `kind` is `xtream`, `m3u`, `stalker` or `stremio`, or `other` for a kind with no name of its own (none today); for `all`, the refresh's one kind, or `mixed`, or `none`. A line never names a provider or gives its address, login or MAC.
- `ms` is the phase's time on the clock; `waited_ms` how much of that the `catalogue-refresh` journey was waiting, on the network or for another download's turn or guide pass (ADR 0010). Settee's own time is `ms` less `waited_ms`. `series-rules` has no `waited_ms`, since the journey has ended by then.
- `outcome` is `ok`; `failed` when the phase finished but its result was a failure the refresh carries on past (a provider's channels not loading); `threw` when it threw, and `cancelled` when the refresh was stopped, after either of which the refresh logs no more lines. Builds before it logged only phases that went ok, with no `outcome`.
- The fields come in this order, separated by single spaces, and a script should ignore any it doesn't know.

For example, logcat's `-v brief` shows:

```
I/CatalogueRefresh(12345): phase=channels provider=1 kind=xtream ms=41200 waited_ms=30100 outcome=ok
```

### What Home, Movies and Shows have drawn, in logcat (#719)

Home, Movies and Shows log when they've drawn what a measurement waits for, at info level under the `Drawn` tag, in release builds too, on the frame after it's composed:

```
screen=<home|movies|shows> drawn=<first-row|suggestions>
```

- `first-row`: the screen's first row drawn with its cards (or Home's hint that it has none), the same point its Slow Journey ends (`cold-start` for Home, `open-movies` and `open-shows`). Movies and Shows log it each time their tab is opened.
- `suggestions`: Movies' or Shows' Recommended or genre rows, which are worked out after the rest, drawn with their cards. These are the rows #506 is about; Home has none of its own, so Home never logs it.
- A line names only the screen and what it drew, never a title or anything of the provider's. Each comes once each time what it waits for is first drawn; a script takes the first after its start or press.

`logcat -v monotonic` stamps each line with the clock `/proc/timer_list` reads, which is what `home` times them against.

### A stream's stalls, load errors and jumps, in logcat (#139)

The full-screen players log what their stream did after it started under the `OpenTV` tag, beside `DecoderLog`'s formats and failures, in release builds too, so `adb logcat -s OpenTV:*` taken while live TV rebuffers says why (#129). The guide and Home previews don't, since they tune to channel after channel in passing. `PlaybackLog` writes:

- `Stream: <HLS|MPEG-TS|DASH|…|other> live=<bool>` once each stream's tracks are known.
- `Stall began: buffered=<ms>ms live=<bool>` when a stream that has played starts buffering, then `Stall over: lasted <ms>ms` when it plays again, or `Stall over: <stopped|stream ended> after <ms>ms without playing`. Buffering before a stream first plays is starting up, not a stall, and buffering straight after a seek is logged the same way but as `Buffering after a seek began:` and `… over:`.
- `Load error: <playlist|media|…> <HTTP status, or the exception's classes>, <retrying|not retried>`. HLS can carry on with another variant after one that's not retried.
- `Position jump: <reason> from <ms>ms to <ms>ms`, but not for clearing the last stream off the player, which every tune does.
- `Restarting automatically after <error code|stream ended> live=<bool>`, when the player asks for its stream again by itself, or `Restarting automatically on a lower quality[, for sound] live=<bool>` when it steps down to another Quality.

A line never holds the stream's address, which for Xtream carries the account's username and password: only status codes, class names and Media3's reasons.

### Timing a refresh, Home, Movies and Shows (#719)

Two commands time the journeys a big provider slows, each against the `.pr` build, and refuse the real install, `uk.neutraltone.settee`, as every command of the script does. Each starts the app itself, records the catalogue as given by `--catalogue`, the build (package, version, whether it's debuggable, how it's compiled) and the commit of the checkout it runs from, and gives each figure's median and range across its runs. The checkout should be the one the build came from.

Set it up once: start the made-up provider on the Mac, add it in the `.pr` build as an Xtream Codes source with the address it prints, username `u` and password `p`, and let the first refresh and the guide matcher finish. Home should then open with its highlight on the first card of its first row, which is where the commands' keys start.

```bash
python3 tools/perf/big_provider.py --seed 1 --guide-start 2026-12-01   # note the sizes, seed and guide start
export ANDROID_SERIAL=<stick-ip>:5555
tools/perf/stick_baseline.py refresh --catalogue 'big_provider.py defaults, seed 1, guide from 2026-12-01' --runs 3
tools/perf/stick_baseline.py home --catalogue 'big_provider.py defaults, seed 1, guide from 2026-12-01' --movies --shows --runs 5
```

**`refresh`** starts the app from stopped, waits `--settle-s` (20 s) for Home to be ready, since a cold start on a big catalogue took about 2.8 s to its first row but also begins a guide download, then sends key events from Home to Settings › Providers' "Fetch your providers' lists again" row (`--keys`, by default `LEFT,DOWN*12,SELECT,RIGHT,DOWN*5`: into the rail, down to Settings at its foot, into the Providers pane and down to its last row), presses it, and goes back to Home (`--after-keys`, `BACK*2`). Then, every `--sample-s` (1 s), it reads the refresh's `CatalogueRefresh` lines above and the app's CPU time, fields 14 and 15 of `/proc/<pid>/stat`. Each run gives every phase's `ms`, `waited_ms` and own time, the refresh's length from the press to its `catalogue-refresh` line (to within a sample), the CPU seconds the app used in it and after it, and the channel count from the matcher's line. **Busy after** runs from the `catalogue-refresh` line to the start of the first stretch of `--quiet-s` (10 s) in which the app used less than `--busy-below` (0.1 of a core) between every two samples; `series-rules` and Home re-running its queries fall in it. A run stops once it has the `series-rules` line and a busy-after time, or after `--timeout-s` (30 minutes) with what it had. A Live Preview playing on Home keeps the app above 0.1 of a core, so it must be off.

A phase that threw or was cancelled ends its run. Each phase's `ms`, `waited_ms` and own time are the median and range of the runs in which it went `ok`, and `outcomes` counts how each run's went.

**`home`** cold-starts the app, as `cold-start` does, and gives Android's first frame and Home's `first-row` from the `Drawn` lines above, timed from just before the start. With `--movies` or `--shows`, each tab gets a cold start of its own, then the keys move to it in the rail (`--movies-keys` `LEFT,DOWN*2`, `--shows-keys` `LEFT,DOWN*3`, with Live TV's tab showing) and `SELECT` opens it, timed from that press to the tab's `first-row` and `suggestions`. When the app stopped drawing is kept beside each, a fallback for a build from before the `Drawn` lines: right only while nothing else draws, so with no Live Preview, and with artwork that fails rather than arrives late, as the made-up provider's does. `still_drawing` says a wait ran out first; give it a longer `--settle-s` or `--tab-settle-s`. A mark the screen never logged within the wait is `null`.

The keys assume the rail's default tabs and one provider with no error showing. Check them by watching the TV, or with `adb exec-out screencap -p`, before a full run, and pass other keys if the screen differs.

### A refresh's slow parts without the Stick (#748)

`RefreshBenchmark` times the three paths of a Catalogue Refresh that grow with a big provider, on the developer's machine, so a fix can show what it saved before anyone picks up the Stick. One command runs it and prints six timings:

```bash
tools/check/check.py benchmark                  # every path: about 2 minutes, most of it Gradle
tools/check/check.py benchmark guide            # one path: films, channels or guide
```

```
channels, first refresh                 1957 ms
channels, unchanged refresh              977 ms
films and shows, first refresh          3433 ms
films and shows, unchanged refresh      2431 ms
guide, parse only                       1753 ms
guide, parse and write                 10053 ms
```

- **Films and shows:** 40,000 films and 10,000 shows, from `get_vod_streams` and `get_series` through `XtreamApi` into `MovieDao.save` and `SeriesDao.save` (`VodLists.kt`), as `CatalogRepository.fetchMovies` and `fetchShows` save them, without the background genre and TMDB work that follows.
- **Channels:** 16,830 channels through `CatalogRepository.fetchLive`: signing in, `get_live_categories`, `get_live_streams` decoded and normalised a batch at a time, staged, and merged by `ChannelDao.replaceCatalogue`.
- **Guide:** 7 days of XMLTV for 3,034 channels (about 525,000 programmes) into `EpgRepository.writeGuides`, once with a save that does nothing (parsing only), then saving into an empty guide. Matching isn't included; it's `writeGuides`' `match()`, timed apart on the Stick.
- **First** saves into an empty database; **unchanged** saves the same list again over what the first stored, as a periodic refresh of a provider that changed nothing does.

The data is the made-up big provider's at its default size, generated from a seed in the same shapes (`big_provider.py`), written to files before the clock starts and served from them, so neither generating it nor a network is timed. The database is a file with WAL, as the app's is. Gradle leaves the class out unless `-Psettee.benchmark` is set, so CI never runs it and `./gradlew test` doesn't either; `check.py benchmark` sets it and always reruns.

**It runs on host SQLite and HotSpot (through Robolectric), not on the Stick's SQLite and ART.** Its numbers are good for before and after ratios on the same machine, never as Stick times: a 1 GB Stick is many times slower and its slowest part may not be the same. Run before and after on the same machine with nothing else heavy running, since another Gradle build's load shows. Three runs in a row on an M-series Mac (2026-12-07, commit 6634063e) were within about 5% of each other per line; a change smaller than that isn't shown by one run. A fix ticket quotes the line it moved, before → after, in its PR and commit.

## Baseline profile

Since #148 the APK carries a baseline profile of Settee's own code, not just its libraries'. It lists the classes and methods that cold start and the main journeys run, so Android can compile them ahead of time instead of interpreting them and compiling them as they go. The profile is `app/src/main/generated/baselineProfiles/baseline-prof.txt`; every build compiles it into the APK's `assets/dexopt/baseline.prof`, and R8 maps its names onto the minified release.

### How a sideloaded install picks it up

An app store hands the profile to Android at install time. A sideloaded APK, which is how Settee reaches a Fire TV, gets nothing at install, so `profileinstaller` does that job:

1. **The first run is still interpreted.** A few seconds after it starts, `profileinstaller` writes the profile where Android looks for it. `adb logcat -s ProfileInstaller` says `Installing profile for uk.neutraltone.settee`.
2. **Android compiles it at the next background dexopt**, which runs when the device is idle, usually overnight. The run after that is the first to benefit.
3. To skip the wait, compile it now, as the measurement in step 6 above expects:

   ```bash
   adb shell cmd package compile -m speed-profile -f uk.neutraltone.settee
   ```

   `adb shell dumpsys package dexopt | grep -A2 uk.neutraltone.settee` then shows `speed-profile`.

An upgrade installs the new version's profile the same way, and until the next dexopt the new code runs interpreted.

### Regenerating it

It needs an Android 13 or newer emulator: an Android TV system image at 1920x1080, such as an AVD made from `system-images;android-34;android-tv;arm64-v8a`. A Gradle managed device won't do, because there's no TV image for one. CI never runs this.

```bash
ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile
```

`ANDROID_SERIAL` keeps it off any Fire TV Stick that's also connected. Even without it, the generator profiles its own build of the app, `uk.neutraltone.settee.profiling`, so it can't replace or uninstall Settee on a device. It takes about 15 minutes. The generator (`baselineprofile/`) adds a made-up Xtream provider that it serves itself on the emulator, so no real provider is involved, and loads its catalogue. That setup stays out of the profile. It then walks these with the remote's keys: cold start into Home, Movies and Shows (along and between their rows, into a details page and back), along and between Home's rows, and down and along the Live TV guide. Commit the new `baseline-prof.txt`. `BaselineProfileTest` fails if the committed profile is missing a journey's screen.

**When.** At most once a release, and only when it's due:

- **`BaselineProfileTest` fails.** A journey's screen moved or was renamed: regenerate in that PR, and update the class names the test looks for.
- **Before a release**, if the screens the journeys walk have changed a lot since the profile was made. Find the commit that last changed it, then see what has changed since:

  ```bash
  git log -1 --format=%h -- app/src/main/generated/baselineProfiles/
  git diff --stat <that commit> -- app/src/main/java/app/opentv/ui/HomeScreen.kt app/src/main/java/app/opentv/ui/channels/ app/src/main/java/app/opentv/ui/vod/
  ```

- **Never on an ordinary PR**, and never during a redesign that's still moving. A stale profile does no harm: Android ignores entries that no longer match, and new code is compiled as it's used, as it would be with no profile.

**Fixing a journey that fails.** A full run takes about 15 minutes, so don't use full runs to find out what's on screen:

1. Read what the failed run left first: the run names the journey that broke, `baselineprofile/build/outputs/connected_android_test_additional_output` has `failure.png` and `failure.xml` (the window hierarchy) of where it stopped, and `adb logcat -s ProfileGen` has each key press and where the highlight landed.
2. Explore by hand. Run once with `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`: `uk.neutraltone.settee.profiling` stays installed with its made-up catalogue in its database, so drive it with `adb shell input keyevent` and read the screen with `uiautomator dump`. That only crashes while a test is running, because the test holds UiAutomator.
3. While fixing, move the broken journey to straight after `reachHome()` in `BaselineProfileGenerator.generate()`, and set `ITERATIONS` and `STABLE_ITERATIONS` to 1, so a failing run comes back in a minute or two. Put both back before generating the profile you commit.
4. The generator finds screens by their on-screen text and the rail's labels ("Watch now", "Episode 1", "Live TV"…), so a renamed label or button is the usual cause. The accessibility tree trails the screen, and presses drop while a row scrolls in, which is why it checks where the highlight is rather than counting presses.

### Against the baseline

To be filled in by a rerun on the Stick with the method above, after compiling with `speed-profile`, to compare with the tables from #84:

| | Before (#84) | With the profile |
|---|---:|---:|
| Cold start, first frame (median) | 651 ms | |
| Cold start, Home stops drawing (median) | 2.85 s | |
| Home along a row, janky / p95 | 1.7% / 14 ms | |
| Home between rows, janky / p95 | 43% / 44 ms | |
| Guide between channels, janky / p95 | 79% / 40 ms | |
| Highlight response, Home along a row (median) | 27 ms | |
| Highlight response, guide (median) | 54 ms | |

## Torrent engine

The torrent engine's limits (#669, ADR 0014), in `player/torrent/TorrentEngineConfig.kt`. Today's values are first guesses, not measurements.

| Limit | Provisional | Measured on the Stick |
|---|---:|---|
| Piece cache cap (`pieceCacheCapBytes`): the biggest film kept whole | 4 GiB | pending |
| Window ahead (`window.aheadBytes`) and behind (`window.behindBytes`) | 256 and 128 MiB | pending (#712) |
| Fetched first (`window.urgentBytes`) | 16 MiB | pending (#712) |
| Space kept free (`keepFreeBytes`) | 512 MiB | pending |
| Peer connections (`connectionsLimit`) | 40 | pending |

In a `.pr` build, `adb logcat -s TorrentReadings:* TorrentEngine:*` shows each read that waited half a second or
more, and every 10 seconds the total waited, peers and speed, with what the engine holds, has deleted and has fetched
again. When the first
picture shows, it gives the time since playing was asked for, and how much of that was waiting for the torrent, counted
as Slow Journeys count it (ADR 0010).

**To measure, once #670 can play a torrent:** a release build on the Stick, a well-shared torrent of a 1080p film, and nothing else running. Record the free storage before starting (`adb shell df /data`), then while it plays: the app's memory (`dumpsys meminfo <package>`, PSS and native heap) at Home before, at start-up, after 5 minutes of playback and after a seek forwards, against the same film from an ordinary stream; dropped frames (`tools/perf/stick_baseline.py`); and the app's cache size (`adb shell dumpsys diskstats`, its entry under App Cache Sizes: a release build can't be looked into with `run-as`). Lower the connections until playback suffers, then set them a step above, and set the cache cap from the Stick's free storage less the space kept free. Check the cache size drops back after leaving the player, and after a force-stop and restart.

## Reading the numbers

- **Frame timing** comes from the app-wide `dumpsys gfxinfo` summary, whose histogram has coarse buckets at the top, and "janky" is Android's own count. The summary also counts "high input latency", but that's left out here because it flagged most frames in every run, even the smooth ones.
- **Highlight response** uses the time on the key event itself. A press that draws nothing leaves its time on the next frame, which once read as a 27.7 s response, so anything older than the press is timed from a clock read just before it (`timed_from_clock`), a slight overestimate. One press in these results was timed that way.
- **A press with `no_frame`** drew nothing, which usually means the highlight had nowhere to go. There were none in these results.
- **Presses** of the arrows are real key events on the remote's own input device, sent with `sendevent`. `adb shell input keyevent` took 0.77-1.18 s per call here, too slow for a realistic pace. `SELECT` and `BACK` are sent with `input keyevent` (`KEYCODE_DPAD_CENTER`, `KEYCODE_BACK`) all the same: on the Stick Settee ignores `KEY_SELECT` (353) and `KEY_ENTER` (28) from `sendevent`, though the remote's keylayout maps 353 to `DPAD_CENTER`. `input` spends about a second starting a JVM and injects the key at the end of its run, so a time from a `SELECT` (a tab opening in `home`, a refresh's press) starts at a clock read just after `input` returns, within a few ms of the key arriving; one read before it would be about a second early. `refresh` and `home` send their arrows with `input keyevent` too, since they only move to a screen rather than time a press: the remote drops its Bluetooth link after a few idle minutes and only a real press brings it back, which a 30-minute refresh run always outlasts. Every start also wakes the Stick first (`KEYCODE_WAKEUP`), since the screensaver can come on during a long run and would swallow the next press.
- **Screenshots** taken with `screencap` can show provider artwork and the phone setup code, so they stay out of the repo, and the script prints no raw adb output.
