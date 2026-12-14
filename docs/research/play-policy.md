# What Google Play would refuse in Settee, and what is only a risk

Research notes, 2026-12-14, for #828 (map #827). Question: which of Settee's features, as built on
`main`, would Google Play refuse, which need a declaration, and which are a judgement call by review?

Code claims are read from `origin/main` at `320b9abf` with `git show`, nothing built or run. Policy
claims cite Google's own pages (Play Console Help, the Developer Program Policy pages, Android
developer docs), read on 2026-12-14; quotes are short fragments. Google rewrites these pages without
notice, so re-read them before the Play build is specified. Where something is inference rather than
policy text, it says so.

## Short answer

**Blockers** (Play refuses the upload or the app as built):

1. **The self-updater and `REQUEST_INSTALL_PACKAGES`.** Play forbids an app updating itself outside
   Play, and says the permission may not be used for self-updates.
2. **`targetSdk 35`.** New apps and updates for phones have had to target API 36 since 31 August 2026.
3. **`USE_EXACT_ALARM`.** Reserved for alarm, timer and calendar apps; Settee is none of them.
4. **The torrent library's 64-bit native code is 4 KB aligned, not 16 KB.** TV apps have needed 16 KB
   support since 1 August 2026, and phone updates without it are refused from 1 February 2027.

**Declarations** (Play Console forms, all passable as things stand once the blockers are fixed):
the foreground-service types (`mediaPlayback` twice, `dataSync` once, each with a video), the
full-screen intent (declare it as not core; Settee already degrades), the Data safety form, and App
access (a reviewer needs a working source to sign in with).

**Risks** (judgement calls, mostly under the Intellectual Property policy): torrent streaming and
Stremio add-ons that return torrent or debrid links are the biggest; the IPTV player itself is
listable (TiviMate is on Play with "IPTV" in its title) if the listing, screenshots and defaults
stay clean; the battery-optimisation request; `dataSync` for a background refresh; and three TV
quality checks (Picture-in-Picture on Home, opening a browser, a reviewer's test source).

**Not a problem:** external-player hand-off, cleartext traffic, one APK for phone and TV.

## 1. Self-updating outside Play: blocker

Settee's updater downloads the release APK from GitHub and hands it to the system installer
(`app/src/main/java/app/opentv/update/ApkInstaller.kt`, `UpdateChecker.REPO_SLUG`), and the manifest
declares `REQUEST_INSTALL_PACKAGES` and a `FileProvider` for it.

- The Device and Network Abuse policy: an app "may not modify, replace, or update itself using any
  method other than Google Play's update mechanism"
  ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379)).
- The same page: an app "may not download executable code (such as dex, JAR, .so files)" from
  outside Play. An APK is all three at once.
- The permission policy: core functionality must include "Sending or receiving app packages" and
  user-initiated installs, and the permission "may not be used to perform self updates"
  ([Permissions and APIs that Access Sensitive Information](https://support.google.com/googleplay/android-developer/answer/16558241);
  [REQUEST_INSTALL_PACKAGES](https://support.google.com/googleplay/android-developer/answer/12085295)).
  Apps that use it need the Permissions Declaration Form, and a media player has no qualifying
  purpose.

**What satisfies it:** a Play build with no updater code path reachable, no
`REQUEST_INSTALL_PACKAGES` and no update `FileProvider`. Release notes and What's new can stay; only
the download-and-install has to go. The GitHub build keeps the updater.

## 2. IPTV players and "facilitating piracy": risk (judgement by review)

Settee ships no streams. Every source (Xtream, M3U, Stalker, Stremio add-on) is typed in by the viewer;
`main` has no default playlist or add-on (the only example address is an `example.com` placeholder in
`pairing/PairingPage.kt`). It does ship default **guide** sources: the free EPG list in
`data/repo/EpgRepository.kt` offers epgshare01 files per country.

What the policy says:

- "We don't allow apps that induce or encourage copyright infringement," and violations include apps
  that "encourage users to stream and download copyrighted works"
  ([Intellectual Property](https://support.google.com/googleplay/android-developer/answer/9888072)).
- The listing is judged too: examples of violations are a screenshot or description that
  "encourages users to download copyrighted content without authorization" (same page).
- Everything in the app and listing must be your own work or licensed (same page). This is the
  sentence the default guide sources would be judged by.
- Store listing rules: screenshots must "reflect your app's actual experience"; no keyword stuffing
  ([Metadata policy](https://support.google.com/googleplay/android-developer/answer/9898842)).
- The IP page names no IPTV players, torrents or peer-to-peer apps; nothing in the policy pages read
  bans a player that ships no content. So this is review judgement, not a rule.

What similar paid players do (Play listings, read 2026-12-14):

- **TiviMate** is on Play as "TiviMate IPTV Player", with in-app purchases, TV-only, and a description
  that says it "is a media player only and does not provide any content", that a paid upgrade
  unlocks features and gives no access to channels, and that viewers add their own playlists
  ([listing](https://play.google.com/store/apps/details?id=ar.tvplayer.tv)). So "IPTV" in a title is
  not itself refused.
- The IPTV Smarters TV listing (`com.nst.iptvsmarterstvbox`) returns 404 today. Play doesn't say why,
  so read nothing more into it than that such apps can disappear.
- **VLC** is on Play as a free, general player and opens network streams.

**What satisfies it (as far as anything can):** no default stream sources in the Play build; a
listing in TiviMate's pattern (a player, bring your own legal sources, the price buys the app not
content); screenshots built only from the owner's own or openly licensed test streams and artwork,
never a real channel list, sports or film posters of real titles; no "free channels", "free films"
or provider names anywhere. The default epgshare01 guides are a smaller risk than streams but are
third-party listings Settee didn't license: consider leaving the list empty in the Play build and
letting the viewer add a guide URL.

## 3. Torrent streaming and Stremio add-ons: highest risk

`player/torrent/` plays magnet/info-hash links in-process through the anacrolix engine (ADR 0014),
with uploading switched off. `data/remote/StremioClient.kt` reads an add-on's streams, which can be
plain URLs, torrents (`infoHash`) or debrid links whose key lives in the add-on's address, and
`data/repo/AddonStreams.kt` offers them on a film or episode page.

- Policy text is the same as section 2: no rule names torrents or BitTorrent, but apps that
  "encourage users to stream and download copyrighted works" violate the IP policy
  ([Intellectual Property](https://support.google.com/googleplay/android-developer/answer/9888072)).
- The difference from IPTV is what the feature looks like to a reviewer: a film's page offering
  torrent streams from a third-party add-on is the pattern the IP examples describe, whatever the
  add-on's source. A disclaimer doesn't change what the screen shows. This is inference from the
  policy text, not a published example.
- `NoUpload` doesn't help the policy case (it's about what is streamed, not seeded).
- The Device and Network Abuse page also bars using a service "in a manner that violates its terms
  of service" ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379));
  debrid services' own terms are worth checking before a Play build keeps debrid links. Not checked
  here.
- Add-on manifests are JSON, not code, so the executable-code rule doesn't apply to add-ons.
- Technically, the torrent library is also the 16 KB blocker (section 7).

**What satisfies it:** the safest Play build drops the torrent engine and ignores `infoHash` streams
(the add-on feature can stay for plain HTTP streams from add-ons the viewer installs, with no
add-on suggested anywhere). Keeping torrents in the Play build is a bet on review, and on the first
rights-holder complaint.

## 4. External-player hand-off: no problem

`ui/options/ExternalPlayer.kt` sends `ACTION_VIEW` with the stream URL and `video/*` through the
system chooser. No policy page read restricts this. It needs no `QUERY_ALL_PACKAGES` (the chooser
does the lookup), so no declaration. It only matters under the IP lens of sections 2 and 3, and
adds nothing to it.

## 5. Restricted permissions in the manifest

### `USE_EXACT_ALARM`: blocker. `SCHEDULE_EXACT_ALARM`: fine

- Play: use `USE_EXACT_ALARM` only when core functionality "requires precisely-timed actions", for
  example "an alarm or timer app" or "a calendar app that shows event notifications"
  ([Permissions and APIs](https://support.google.com/googleplay/android-developer/answer/16558241)).
- Android: apps "will not be able to publish" with it unless they qualify
  ([Android 14 exact alarms](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms)).
- `SCHEDULE_EXACT_ALARM` is user-granted and denied by default on new installs from Android 14, but
  has no Play declaration ([alarms guide](https://developer.android.com/develop/background-work/services/alarms)).
  Apps on the battery-optimisation allowlist may call `setExact` regardless (same Android 14 page).
- Settee already checks `canScheduleExactAlarms()` and falls back
  (`recording/RecordingScheduler.kt:57`, `reminders/ReminderScheduler.kt:36`).

**What satisfies it:** drop `USE_EXACT_ALARM` from the Play build's manifest; keep
`SCHEDULE_EXACT_ALARM` and ask the viewer for "Alarms & reminders" when they book a recording.

### `USE_FULL_SCREEN_INTENT`: declaration

- Only apps with "calling or alarm functionalities" have it enabled by default on Android 14+;
  others "must get user permission" and "gracefully degrade the experience if denied"; the Play
  Console declaration is required
  ([foreground service and full-screen intent requirements](https://support.google.com/googleplay/android-developer/answer/13392821)).
- Settee uses it for auto-switch reminders and recording notices
  (`reminders/ReminderAlarmReceiver.kt:103`, `recording/RecordingAlarmReceiver.kt:144`) and the
  manifest says it degrades to a heads-up notification.

**What satisfies it:** declare it as not core functionality. On a phone with Android 14+ auto-switch
then needs the viewer's grant; check the code reads `canUseFullScreenIntent()` before relying on it
(not found on `main`).

### `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: risk

- Android: "Google Play policies prohibit apps from requesting direct exemption" unless "the core
  function of the app is adversely affected"; the acceptable-use table lists messaging, safety, task
  automation and companion apps, not media recorders
  ([Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)).
- There is no declaration form for it; a reviewer decides. Settee asks through the system dialog
  (`core/AndroidExt.kt:54`, `ui/BatteryOptimizationPrompt.kt`) so a recording survives standby.

**What satisfies it:** either argue recordings are core (they are a headline feature, and the same
page says Doze defers alarms and suspends network) or, safer, drop the permission in the Play build
and send the viewer to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, which needs no permission. The
manifest's `<queries>` already lists both.

### Foreground-service types: declarations, one risk

- Apps targeting Android 14+ declare each type in Play Console with a description, the impact if
  interrupted, and "a link to a video demonstrating each foreground service feature"
  ([foreground service requirements](https://support.google.com/googleplay/android-developer/answer/16965181)).
- **`mediaPlayback`** (Media3 `MediaSessionService`, `recording.RecordingService`): permitted use
  "Continue audio or video playback from the background, including streaming" (same page); Android
  also lists DVR on Android TV under this type
  ([service types](https://developer.android.com/develop/background-work/services/fgs/service-types)).
  Recording fits. Declaration only.
- **`dataSync`** (WorkManager's `SystemForegroundService`, the Catalogue Refresh, #817): Play's
  permitted use is "specifically user-initiated features", and its FAQ prefers the user-initiated
  data transfer job (same Play page). A refresh that WorkManager starts on a schedule is not
  user-initiated. **Risk:** the declaration video would show a manual refresh; a periodic one could
  be questioned.
- 2027: geofencing stops being an approved use on 27 January 2027 (same Play page). Nothing else
  for these types.

**What satisfies it:** three declarations with short screen recordings (playing in the background,
a recording running with the screen off, a manual refresh). For `dataSync`, either run only manual
refreshes in the foreground service and let scheduled ones be ordinary WorkManager work, or accept
the risk.

## 6. Target API level: blocker

- "New apps and app updates must target Android 16 (API level 36)" from 31 August 2026; Android TV
  apps need only API 34 ([target API requirements](https://developer.android.com/google/play/requirements/target-sdk);
  [Play Console Help](https://support.google.com/googleplay/android-developer/answer/11926878)).
- Settee targets 35 (`app/build.gradle.kts`, `targetSdk = 35`). Inference: an app that also
  installs on phones is a mobile app, so the 36 rule applies even though TV alone would pass.
- **2027:** no new level is announced as of 2026-12-14. Google has raised it each August, so expect
  API 37 for new apps and updates around August 2027 (inference, not policy).
- Raising the target brings Android 16's behaviour changes; that is build work, not policy.

**What satisfies it:** `targetSdk = 36` (37 if the Play launch slips past an August 2027 deadline).

## 7. 16 KB page size: blocker for the torrent library only

Measured here: in the pinned `torrentlib.aar` (`torrentlib.properties`, sha256 `2c41044d…`), the
`arm64-v8a/libgojni.so` `LOAD` segments are aligned `0x1000` (4 KB). Jellyfin's
`media3-ffmpeg-decoder` 1.9.0+1 `libffmpegJNI.so` is `0x4000` (16 KB), so it passes. The 32-bit ARM
libraries don't count. (Read with a small ELF header script, not `llvm-readelf`.)

- "All apps targeting Android 15 (API level 35) and higher must support 16 KB"; from
  1 February 2027 updates without it can't be released
  ([16 KB page sizes](https://developer.android.com/guide/practices/page-sizes)).
- TV: "From August 1, 2026, TV apps must support both 32- and 64-bit architectures and comply with
  16 KB page size" ([TV app quality, TV-G6](https://developer.android.com/docs/quality-guidelines/tv-app-quality)).
- `torrentlib/build.sh` pins NDK 27, which links 4 KB by default; the page above gives
  `-Wl,-z,max-page-size=16384` for r27 and says r28 aligns to 16 KB by default.
- `useLegacyPackaging = true` (compressed libraries) doesn't fix ELF alignment; it only avoids the
  zip-alignment half of the requirement (same page).

**What satisfies it:** drop the torrent library from the Play build (section 3), or rebuild it with
16 KB alignment (NDK r28+, or the linker flags passed through Go's `-extldflags`) and check with
`zipalign -c -P 16`.

## 8. Anything else Play requires of a new app

| Requirement | Settee on `main` | Source |
|---|---|---|
| Android App Bundle | Built as APKs only. TV-G1: bundles are "mandatory for all new and existing TV apps"; new Play apps upload bundles anyway. | [TV app quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality) |
| Phone and TV in one app | Allowed. TV-MT wants `touchscreen` not required, which the manifest does; Settee has the banner and `LEANBACK_LAUNCHER`. TV is reviewed separately and a TV refusal can hold phone updates (the same page's FAQ). | same |
| TV-IE: no automatic PiP | **Risk.** `MainActivity.onUserLeaveHint` enters PiP when Home is pressed during playback; TV-IE wants PiP only on "explicit and intentional action". | same |
| TV-WB: no browser | **Risk.** About opens the licence and repository with `ACTION_VIEW` (`AboutPane.kt:156`); TV-WB says "The app must not attempt to launch a web browser app." | same |
| TV-G5 / App access: test login | Every screen needs a source. Reviewers must be given working credentials; Settee needs a legal test playlist the owner controls (not `tools/stalker_mock.py` on a laptop). | same |
| Data safety form | Required of every app, even one that collects nothing; opt-in Sentry can be declared "optional" only if every user can choose. | [Data safety](https://support.google.com/googleplay/android-developer/answer/10787469) |
| Cleartext traffic | No Play policy forbids it; Android lets apps opt in ([network security config](https://developer.android.com/privacy-and-security/security-config)). The Data safety answers must reflect that provider logins can travel over HTTP. | |
| Local network permission (2027) | From 25 August 2027, apps targeting API 37+ need a Play declaration to use `ACCESS_LOCAL_NETWORK`, allowed only when device pickers can't do it. Bites LAN sync, the NAS (SMB) and local playlists once Settee targets 37. | [Policy preview](https://support.google.com/googleplay/android-developer/answer/16909972) |
| Developer verification (GitHub build) | Not a Play rule, but from 2027 verification "will be expanded globally" to apps installed outside Play on certified devices; a Play developer account registers Play apps automatically, the sideloaded build needs registering too. Fire OS isn't a certified Android device (inference). | [Android developer verification](https://developer.android.com/developer-verification) |

## Table

| Feature | Blocker / declaration / risk | Policy text (cited) | What would satisfy it |
|---|---|---|---|
| Self-updater (GitHub APK) | **Blocker** | "may not modify, replace, or update itself" outside Play ([9888379](https://support.google.com/googleplay/android-developer/answer/9888379)) | Play build without the updater |
| `REQUEST_INSTALL_PACKAGES` | **Blocker** | "may not be used to perform self updates" ([16558241](https://support.google.com/googleplay/android-developer/answer/16558241)) | Remove from the Play manifest |
| `targetSdk 35` | **Blocker** | New apps "must target Android 16 (API level 36)" ([target SDK](https://developer.android.com/google/play/requirements/target-sdk)) | Target 36; expect 37 by about August 2027 |
| Torrent library, 4 KB aligned arm64 | **Blocker** (TV since 1 Aug 2026; phone updates from 1 Feb 2027) | TV apps must "comply with 16 KB page size" ([TV-G6](https://developer.android.com/docs/quality-guidelines/tv-app-quality)); [page sizes](https://developer.android.com/guide/practices/page-sizes) | Drop it, or rebuild with NDK r28 / 16 KB linker flags |
| `USE_EXACT_ALARM` | **Blocker** | Only when core functionality "requires precisely-timed actions" ([16558241](https://support.google.com/googleplay/android-developer/answer/16558241)) | Remove; keep `SCHEDULE_EXACT_ALARM` (no form), ask the viewer |
| `USE_FULL_SCREEN_INTENT` | **Declaration** | Default only for "calling or alarm functionalities" ([13392821](https://support.google.com/googleplay/android-developer/answer/13392821)) | Declare not core; degrade without the grant |
| `mediaPlayback` FGS (player, recordings) | **Declaration** | "Continue audio or video playback from the background" ([16965181](https://support.google.com/googleplay/android-developer/answer/16965181)) | Description plus video for each |
| `dataSync` FGS (Catalogue Refresh) | **Declaration + risk** | "specifically user-initiated features" (same) | Video of a manual refresh; keep scheduled refreshes out of the FGS |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | **Risk** | Prohibited unless "the core function of the app is adversely affected" ([Doze](https://developer.android.com/training/monitoring-device-state/doze-standby)) | Argue recordings are core, or use the settings intent instead |
| IPTV player (Xtream, M3U, Stalker) | **Risk** | No apps that "induce or encourage copyright infringement" ([9888072](https://support.google.com/googleplay/android-developer/answer/9888072)) | No default sources; TiviMate-style "player only" listing; clean screenshots |
| Listing wording and screenshots | **Risk** | Screenshot that "encourages users to download copyrighted content" (same) | Own or openly licensed test content only; no "free channels" |
| Default free EPG (epgshare01) | **Risk** (low) | Content must be your own or licensed (same) | Ship no default guide in the Play build, or accept |
| Torrent streaming (anacrolix) | **Risk** (high) | Apps that "encourage users to stream and download copyrighted works" (same) | Leave out of the Play build |
| Stremio add-ons (torrent / debrid links) | **Risk** (high for torrents, medium otherwise) | Same; plus no use of a service "that violates its terms of service" ([9888379](https://support.google.com/googleplay/android-developer/answer/9888379)) | Keep HTTP add-on streams, ignore `infoHash`, suggest no add-ons |
| External-player hand-off | **None** | No restriction found; chooser needs no package-visibility declaration | Nothing |
| Cleartext traffic | **None** (Data safety honesty) | Android allows opt-in ([security config](https://developer.android.com/privacy-and-security/security-config)) | Answer Data safety accordingly |
| One APK for phone and TV | **None**; TV review is separate | TV-MT, TV-G1 bundles ([TV quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality)) | Upload a bundle |
| PiP on Home press (TV) | **Risk** (TV review) | PiP only on "explicit and intentional action" (TV-IE, same) | No automatic PiP on TV |
| About links open a browser (TV) | **Risk** (TV review) | "must not attempt to launch a web browser app" (TV-WB, same) | Show the URL or a QR code on TV |
| Reviewer access | **Declaration** | TV-G5: provide login credentials for review (same) | A legal test playlist the owner hosts |
| Local network (2027) | **Declaration from 25 Aug 2027, at API 37** | Declaration for API 37+ ([16909972](https://support.google.com/googleplay/android-developer/answer/16909972)) | Declare LAN sync / NAS when targeting 37 |
