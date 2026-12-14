# What Play requires of an Android TV listing, and of phones and tablets on top

Research notes, 2026-12-14, for #831 (map #827). The question: what does Google Play require for a
listing that serves **Android TV**, what do **phones and tablets** need on top, and how does Settee's one
APK on `main` (commit `320b9abf`) measure up?

Sources are Google's own: developer.android.com and Play Console Help. Every claim links to the page it
comes from. Where a page doesn't say, these notes say so. Settee's side was read from `origin/main`
(`app/src/main/AndroidManifest.xml`, `app/build.gradle.kts`, `torrentlib/build.sh`) and from a release APK
built from a branch on 2026-12-11 with the same pinned torrent library (`torrentlib.properties`, SHA-256
`2c41044d…`).

## Short answer

- **One app, one listing, one bundle serves both.** Google recommends one package name for phone and TV,
  with an optional dedicated TV release track, and one Android App Bundle for both form factors
  ([distribute to TV](https://developer.android.com/training/tv/publishing/distribute),
  [dedicated tracks](https://support.google.com/googleplay/android-developer/answer/13295490)). Settee's
  manifest already has the shape Play wants for that: both launcher intents, a banner, and
  `touchscreen` and `leanback` not required.
- **An App Bundle is compulsory**, for new apps since August 2021 and for every TV app since June 2023
  ([app bundle](https://developer.android.com/guide/app-bundle)). Settee releases APKs only today.
- **Two hard blockers, both build-level, neither in the UI:**
  1. **The torrent library isn't 16 KB page aligned.** `libgojni.so` (both ABIs) has 4 KB `LOAD`
     segments (`align 2**12`); every other native library in the APK is `2**14`. TV apps must meet the
     16 KB rule since 1 August 2026 (TV-G6,
     [TV quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality)); phone updates
     that don't are refused from 1 February 2027
     ([page sizes](https://developer.android.com/guide/practices/page-sizes)).
  2. **`targetSdk 35` is too low for a new phone app.** Since 31 August 2026 new apps must target API 36;
     TV-only apps need only 34
     ([target SDK](https://developer.android.com/google/play/requirements/target-sdk)).
- **TV review risks in the UI, worth fixing before opting in:** PiP starts on its own when Home is pressed
  (TV-IE), the About pane opens a web browser (TV-WB), and the PiP window declares no usage type (TV-IC).
  Everything else on the Tier 3 checklist looks met or needs a check on a Google TV device.
- **Store assets:** 512 px icon and 1024×500 feature graphic (both required), at least two screenshots
  overall, at least one Android TV screenshot, and a 1280×720 TV banner
  ([preview assets](https://support.google.com/googleplay/android-developer/answer/9866151)). Tablet
  screenshots are optional.
- **x86 TV boxes:** Play's 64-bit rule only asks that each 32-bit ABI shipped has its 64-bit partner
  ([64-bit](https://developer.android.com/google/play/requirements/64-bit)). Settee ships ARM pairs for its
  own libraries, so leaving the torrent engine off x86 is allowed; such boxes just get
  `TorrentFailure.UNSUPPORTED_DEVICE` as today.

## 1. The TV quality checklist (Tier 3, what review checks)

Google's [TV app quality page](https://developer.android.com/docs/quality-guidelines/tv-app-quality) splits
criteria into Tier 3 (TV Ready, the baseline), Tier 2 (TV Optimized) and Tier 1 (TV Differentiated). It
calls Tier 3 the minimum submission requirements in its May 2026 change notes; Tiers 2 and 1 are for a
premium experience. Its FAQ says apps lacking the TV manifest entries "won't be considered a TV app"
and aren't reviewed for TV at all.

| ID | What it asks | Settee on `main` |
|---|---|---|
| TV-ML | `ACTION_MAIN` + `CATEGORY_LEANBACK_LAUNCHER` | **Passes.** `MainActivity` has both `LAUNCHER` and `LEANBACK_LAUNCHER` filters. |
| TV-MT | `android.hardware.touchscreen` (and other TV-absent hardware) not required | **Passes.** `touchscreen` and `leanback` are `required="false"`; no other hardware is declared. |
| TV-LM, TV-LB, TV-BN | Launcher icon; 320×180 banner plus at least a 160×160 xhdpi icon; banner contains the app's name | **Passes.** `android:banner="@mipmap/banner"`, `mipmap-xhdpi/banner.png` is 320×180 and reads "Settee". |
| TV-LO | Landscape without letterboxing or pillarboxing | **Likely passes.** `screenOrientation="fullUser"`, resizeable, Compose layouts drawn for 1080p TV. |
| TV-OV, TV-TR | Nothing cut off by overscan; fills the screen, opaque | Likely passes (`ScreenFrame`); confirm on a Google TV device. |
| TV-DP, TV-DM | Every function reachable by five-way D-pad; nothing needs a Menu button | **Passes by design** (D-pad first is a project rule). Worth a sweep for any touch-only control. |
| TV-DB | Back leads back to the TV home screen | **Passes.** Back from Home asks to exit, then `finish()`es (`ui/MainScreen.kt`). Whether review accepts the confirm step isn't stated. |
| TV-DL | Live TV on the Google TV Live tab must play frictionlessly | Not applicable: Settee doesn't feed the system Live tab. |
| TV-PS | `minSdk` 31 or lower | **Passes** (24). |
| TV-WB | Web content in `WebView` only; app "must not attempt to launch a web browser" | **Risk.** `AboutPane.openLink` sends `ACTION_VIEW` for the GPL text and the GitHub page (it falls back to a toast). A QR code or plain text on TV would avoid it. |
| TV-NP | Video must pause when the viewer switches out of the app | **Risk, tied to PiP below.** Leaving the player via Home goes to PiP and keeps playing. |
| TV-PC, TV-PP | Centre pauses and resumes, left and right seek; play/pause key toggles | **Likely passes.** `PlayerScreen` and `VodPlayerScreen` handle `DirectionCenter` and the media keys; confirm left/right seek in every player. |
| TV-BU, TV-BY | Keep the screen awake only during playback | **Passes.** `FLAG_KEEP_SCREEN_ON` is set and cleared with the player screens. |
| TV-IE | Don't enter PiP automatically, only by explicit user action | **Fails as written.** `MainActivity.onUserLeaveHint()` calls `maybeEnterPip()` when Home is pressed during playback. The player's own PiP button is fine. |
| TV-IC | PiP declares its usage type, title and subtitle | **Gap.** `PictureInPictureParams` sets only the aspect ratio. |
| TV-ME | Memory limits on low-RAM devices | Not measured against Google's limits; the 1 GB Stick work in `docs/PERFORMANCE.md` is the nearest evidence. |
| TV-G1 | App Bundles "mandatory for all new and existing TV apps" | **Fails today:** only APKs are built. |
| TV-G4 | At least one unaltered, high-resolution TV screenshot | Listing work. |
| TV-G5 | Sign-in details in Play Console if the app needs a login | **Applies in spirit.** Settee shows nothing without a source, so reviewers will need a working test source (see section 4). |
| TV-G6 | From 1 August 2026: 32- and 64-bit, and 16 KB page sizes | **Fails on 16 KB** (section 5). 64-bit passes. |

Not on the checklist any more: in-app search (TV-SB was removed in May 2026). Watch Next and home-screen
channels are not required: resume rows and recommendations appear only in Tier 1, through the Engage SDK
(TV-EC, TV-ER), and TV-PN only asks that resume items, if any, follow the guidelines.

## 2. Opting in to TV, review, and rejection

From [Distribute to Android TV](https://developer.android.com/training/tv/publishing/distribute):

- Steps: upload an AAB that supports TV; add at least one TV screenshot and a TV banner; mention
  "Android TV" in the description; then in **Setup > Advanced settings > Form factors**, add Android TV
  and agree to the review policy; then roll out.
- Review is against the TV quality criteria. States are Pending, Approved, Not approved, shown under
  **Android TV** on the app's Pricing and Distribution page.
- A rejection arrives by email to the developer account address "with a summary of the areas" to fix;
  upload a new version to be reviewed again.
- Once approved, the app appears on TV Play "immediately"
  ([TV quality FAQ](https://developer.android.com/docs/quality-guidelines/tv-app-quality)).

The [dedicated TV track](https://support.google.com/googleplay/android-developer/answer/13295490) is
optional but recommended; it needs TV screenshots on every store listing first, and the choice "can't be
changed" once made.

**A failed TV review can hold up phone releases.** The TV quality FAQ says listing updates publish "only
if all changes are approved", and suggests replacing a blocking form-factor artifact with an empty
submission. That is a reason to use the dedicated TV track, so a TV rejection doesn't stall the phone
release.

**How long:** no TV-specific figure is published. General review can take "up to seven days or longer in
exceptional cases" for some accounts
([publish your app](https://support.google.com/googleplay/android-developer/answer/9859751)); Google
advises a week's buffer
([managed publishing](https://support.google.com/googleplay/android-developer/answer/9859654)).

## 3. Store listing assets

From [Add preview assets](https://support.google.com/googleplay/android-developer/answer/9866151):

| Asset | Required? | Spec |
|---|---|---|
| App icon | Yes | 512×512 32-bit PNG with alpha, up to 1024 KB |
| Feature graphic | Yes | 1024×500 JPEG or 24-bit PNG, no alpha |
| Screenshots (any device) | At least 2 across all types | PNG or JPEG, up to 8 MB, sides 320 to 3,840 px |
| Phone screenshots | 2 to 8 | 16:9 or 9:16; four at 1080 px or more to be eligible for recommendations |
| Tablet and Chromebook screenshots | Optional | at least 4 if given, 1,080 to 7,680 px, 16:9 or 9:16 |
| Android TV screenshot | At least 1 to publish a TV app | dimensions not stated; TV-G4 wants unaltered, high resolution |
| Android TV banner | Yes for a TV-enabled app | 1280×720 JPEG or 24-bit PNG, no alpha |
| Preview video | Optional | YouTube URL |

Settee has none of the listing-sized assets. The in-app 320×180 banner is not the 1280×720 store banner.
Roborazzi's 1080p TV screenshots render with `PlaceholderArtwork`, so they wouldn't count as unaltered
shots of the real app; real captures from a TV are safer.

## 4. Phones and tablets on top of TV

- **Same listing, same bundle.** Nothing extra is needed in the manifest: Settee's `LAUNCHER` filter and
  `touchscreen required="false"` already let one bundle serve phones and TVs
  ([distribute to TV](https://developer.android.com/training/tv/publishing/distribute)).
- **Target API.** From 31 August 2026 new apps and updates must target API 36; TV and XR apps need 34
  ([target SDK](https://developer.android.com/google/play/requirements/target-sdk)). The page doesn't say
  which rule applies to one bundle serving both; assume 36. Settee targets 35.
- **What API 36 brings with it** ([Android 16 changes](https://developer.android.com/about/versions/16/behavior-changes-16)):
  orientation and resizability limits are ignored at `sw600dp` and up (Settee already uses `fullUser` and
  is resizeable, so little changes); edge-to-edge can't be opted out of; predictive back is on and
  `KEYCODE_BACK` is no longer dispatched (Settee uses Compose `BackHandler`, not key events, for Back;
  worth checking on an Android 16 phone).
- **Large-screen quality** is graded, not a gate. The
  [adaptive app quality](https://developer.android.com/docs/quality-guidelines/adaptive-app-quality)
  guidelines call Tier 3 (full screen, not letterboxed, basic keyboard and mouse) the baseline, and tie
  Tiers 2 and 1 to promotion and a badge. Nothing on the page makes them a condition of listing.
- **Phone experience.** Play states no extra phone checklist beyond core quality. The open question is
  Settee's own: whether its TV-first layouts are usable in portrait on a phone, since `fullUser` allows
  it. Phone screenshots may be 16:9 landscape, so the listing doesn't force portrait.
- **App access.** Play asks for "all required details to enable access" where the app is gated
  ([prepare for review](https://support.google.com/googleplay/android-developer/answer/9859455)). Settee
  needs a source before it shows anything, so the review needs a test source (for example a public M3U
  of free channels) described in App access. The page doesn't cover apps gated by user-supplied
  configuration rather than a login.

## 5. App Bundle, ABIs and the 27 MB torrent library

What Settee ships (`app/build.gradle.kts`, release APK):

| Library | ABIs | ELF `LOAD` alignment |
|---|---|---|
| `libgojni.so` (torrent engine, Go via gomobile, NDK r27) | `armeabi-v7a` 13.3 MB, `arm64-v8a` 13.8 MB | **`2**12` (4 KB)** |
| `libffmpegJNI.so` (Jellyfin's Media3 FFmpeg) | ARM pair only (x86 excluded) | `2**14` |
| AndroidX `graphics.path`, `datastore_shared_counter` | all four | `2**14` |

Measured with `objdump -p` on the pinned AAR's `jni/*/libgojni.so` and on the 2026-12-11 release APK.

- **64-bit: passes.** Each 32-bit ABI shipped (`armeabi-v7a`, `x86`) has its 64-bit partner
  (`arm64-v8a`, `x86_64`); Google says it "isn't required to support every 64-bit architecture"
  ([64-bit](https://developer.android.com/google/play/requirements/64-bit)). TV-G6 adds that TV apps
  support both 32- and 64-bit, which the ARM pair does.
- **16 KB: fails, for the torrent library only.** Google asks that `LOAD` segments be at least `2**14`
  ([page sizes](https://developer.android.com/guide/practices/page-sizes)). Its fix for NDK r27 and older
  is the linker flags `-Wl,-z,max-page-size=16384` and `-Wl,-z,common-page-size=16384`; NDK r28 aligns by
  default. `torrentlib/build.sh` pins NDK `27.3.13750724` and passes neither. Moving to NDK r28, or
  passing the flags through Go's external linker, should fix it; **unconfirmed** until a rebuilt
  `libgojni.so` is checked. The RELRO check passes already (its end, `0xcbc000`, is 16 KB aligned).
- **Deadlines:** TV apps since 1 August 2026 (TV-G6); phone updates from 1 February 2027
  ([page sizes](https://developer.android.com/guide/practices/page-sizes)). A first Play release now
  should meet both.
- **`useLegacyPackaging = true`.** Settee compresses native libraries so the APK stays small and the
  device extracts only its own ABI. Google offers this only as a fallback for AGP below 8.5.1 and warns
  it costs install space ([page sizes](https://developer.android.com/guide/practices/page-sizes)). With an
  AAB, Play generates per-device APKs, "only the code and resources that are needed"
  ([app bundle](https://developer.android.com/guide/app-bundle)), so a Stick-class box downloads only the
  ARM ABI it uses. The reason for the flag mostly goes away in the Play build, but it must still be
  16 KB-safe either way. Download size is far under the 4 GB limit.
- **x86 TV boxes** get Settee from the bundle without the torrent engine or FFmpeg, as now. Play doesn't
  require x86.

## 6. What this means for the map

Blocking before a TV opt-in:

1. Build and upload an AAB (a Gradle and CI change; release-please and the GitHub APK route stay).
2. Rebuild `libgojni.so` 16 KB aligned (NDK r28 or the linker flags) and add an alignment check.
3. Raise `targetSdk` to 36 for the phone side, and test edge-to-edge and predictive back.
4. Stop entering PiP automatically on Home (or limit it to phones), declare PiP usage metadata, and keep
   TV off the browser in About.

Listing work: icon, feature graphic, phone screenshots, at least one real TV screenshot, 1280×720 banner,
"Android TV" in the description, a test source in App access, and a dedicated TV track so a TV rejection
can't stall phone releases.

Not answered by Google's pages: a TV review time, and whether review accepts an exit confirmation on
Back. Policy questions (the updater's `REQUEST_INSTALL_PACKAGES`, exact alarms, full-screen intents,
torrents) belong to the policy research ticket, not here.
