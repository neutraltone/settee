# Selling Settee on Google Play: the third parties' terms and the GPL

Research notes, 2026-12-14, for #833 (map #827). Question: do the terms of every third party Settee
uses allow it in a paid app (a one-off purchase of about £30 on Google Play, with the full source
public and free to rebuild), and what does the GPL ask of selling it?

**This is research, not legal advice.** It reads the published terms as they stood on the date
above and says where they are silent or couldn't be read. Where money or a written permission is at
stake, the answer is to ask the party, not to rely on this file.

What Settee uses was read from `origin/main` at `320b9abf`: `app/build.gradle.kts`,
`gradle/libs.versions.toml`, `torrentlib.properties`, `torrentlib/`, `app/src/main/assets/licences/`,
`ui/settings/AboutPane.kt` and `ui/settings/LicencesScreen.kt`, and the clients in `data/remote/`.
Quotes are short fragments; follow the links for the full text.

## Summary

1. **TMDB needs a commercial licence.** Its API terms name "charging users a fee for Your
   Application" as commercial use, which they allow only under a separate written agreement. TMDB
   publishes no price. This is the one hard blocker: a paid Play build can't use Settee's TMDB key
   as it is.
2. **TheIntroDB's terms couldn't be read**, and Settee's own code records them as allowing free,
   non-commercial apps only. Until TheIntroDB says otherwise in writing, treat it as needing
   permission or leaving the Play build. IntroDB, the fallback, allows commercial apps outright.
3. **OpenSubtitles looks fine with conditions** (one key for the app, viewers sign in for more than
   5 a day, the credit already shown), but its terms page refused automated reading, so confirm with
   them.
4. **epgshare01 has no terms**, only "LEGAL use only", and its guides are other people's listings.
   Low risk to link, but the paid build shouldn't present it as part of what's sold.
5. **Sentry, Stremio, the fonts and every bundled library allow it**, with conditions Settee mostly
   already meets.
6. **The GPL allows selling.** It asks for the exact source of each Play build, reachable from the
   listing and the app; Appropriate Legal Notices in About (a copyright line and "no warranty" are
   missing today); the OpenTV contributors' notices kept; and no extra restrictions on buyers.
7. **One gap is older than Play:** the Apache-2.0 and MIT libraries in the APK (AndroidX, Media3,
   OkHttp, Coil, ZXing, smbj, the Sentry SDK, Bouncy Castle, SLF4J) ask for their licence and
   notices to travel with it, and the Licences screen doesn't carry them. The GitHub build has the
   same gap.

## TMDB

Settee builds its own TMDB key into release builds (`app/build.gradle.kts`, `TMDB_API_KEY`) and uses
it for artwork, metadata, Title Logos, search and the TMDB ids TheIntroDB is asked by.

- **Commercial use needs a written agreement.** The
  [API Terms of Use](https://www.themoviedb.org/api-terms-of-use) (last updated 20 October 2023),
  section 1.A: the licence "does not permit any commercial use". Section 2.A lists, as commercial
  use, "Charging users a fee for Your Application", and allows it only under a written agreement
  with TMDB; without one it is "a material breach".
- **The FAQ agrees.** The [developer FAQ](https://developer.themoviedb.org/docs/faq): the API is free
  "for non-commercial purposes", and a project is commercial "if the primary purpose is to create
  revenue for the benefit of the owner". Commercial users contact sales.
- **No published price.** [API for Business](https://www.themoviedb.org/api-for-business) is a
  contact form. Figures of about US$149 a month circulate on third-party sites; none is on TMDB's own
  pages, so none is relied on here.
- **Attribution** (section 3): TMDB's logo, less prominent than the app's own marks, and the notice
  that the app "uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by
  TMDB". The FAQ puts it in an About or Credits section. Settee already does this
  (`TmdbAttribution` in About, `assets/licences/TMDB.md`).
- **Other limits:** nothing cached longer than 6 months (1.C); everything deleted on termination
  (1.D); TMDB may end the licence "at any time for any reason" (1.D).

**For a Play build:** needs a licence or a change. The options are a commercial agreement with TMDB,
or a Play build without Settee's TMDB key. (Letting each buyer enter a personal key is not covered
by the terms either way, and Settee dropped that on purpose; it would need TMDB's view.) Without
TMDB, TheIntroDB loses its lookup key too, since it's asked by TMDB id.

## OpenSubtitles

Settee builds in one app key (`OPENSUBTITLES_API_KEY`); viewers may sign in with their own
OpenSubtitles account for more downloads, and About credits "Subtitles provided by OpenSubtitles.com".

- **Terms page unread.** opensubtitles.com's terms and consumer pages answered HTTP 403 to automated
  reading, so the commercial clauses, if any, weren't seen.
- **What the help centre says.** [About the API](https://opensubtitles.tawk.help/article/about-the-api):
  "API access is free for everyone"; 5 downloads a day without an account, 20 with a free one; paid
  packages are aimed at people "developing commercial applications". [Pro
  packages](https://opensubtitles.tawk.help/article/pro-packages) are for apps whose users "do not need
  to enter login credentials". So the free API doesn't exclude commercial apps; a paid tier exists
  for apps that want to spare viewers a sign-in.
- **One key per app.** The [REST API docs](https://opensubtitles.stoplight.io/docs/opensubtitles-api/e3750fd63a100-getting-started)
  say the key is for developers and that apps making users create their own will be banned (read via
  search snippets: the page renders only in a browser). Settee already follows this.
- **Commercial traffic is expected.** Their [blog, 26 August 2024](https://blog.opensubtitles.com/?p=2292)
  gives the new API's support for "increased traffic from commercial applications" as a reason for it.

**For a Play build:** allowed with conditions, as far as could be read: keep the one built-in key and
viewer sign-in, keep the credit, and stay within the free quotas or buy a Pro package. Ask
OpenSubtitles to confirm a paid app on the free consumer tier, since the terms page itself wasn't
read.

## TheIntroDB

Asked with no key at `api.theintrodb.org/v3/media` by TMDB id (`TheIntroDbClient.kt`).

- **Terms not found.** theintrodb.org renders only in a browser, and none of its pages, its
  [OpenAPI document](https://theintrodb.org/openapi.yaml) or its
  [GitHub organisation](https://github.com/TheIntroDB) carried terms of use or a data licence.
- **Settee's own note.** `TheIntroDbClient.kt` (from #517) records that its terms "allow free,
  non-commercial apps" that ask from the viewer's device. Its source wasn't traced, but it is the only
  reading on record and it would rule out a paid build.
- **Limits that were found:** 30 requests per 10 seconds per IP and 5,000 `/media` reads a day
  unauthenticated, per the OpenAPI document. The same document says `/v2` and `/v3` are frozen and
  "no longer extended", with `/v4` the only documented version: Settee's v3 calls will need moving
  regardless of Play.

**For a Play build:** needs a licence or a change until TheIntroDB confirms in writing (its
Discord, linked from its [GitHub organisation](https://github.com/TheIntroDB), is its contact) that a paid app may ask it. If it won't, the
Play build asks IntroDB only.

## IntroDB

Asked with no key at `api.introdb.app/segments` by IMDb id (`IntroDbClient.kt`).

- **Commercial apps allowed.** [IntroDB's terms](https://introdb.app/docs/terms) list "Commercial apps
  with reasonable usage" among permitted uses, and forbid crawling for bulk data and exceeding
  reasonable rate limits. Access can be revoked for violations.
- **Attribution:** "appreciated but not required" for API use; required for the ODbL data export.
  Settee credits it anyway (`timings_attribution` in About).
- The ODbL is incompatible with the GPL ([FSF licence list](https://www.gnu.org/licenses/license-list.html)),
  but that doesn't matter here: Settee doesn't ship IntroDB's data, it fetches timings at run time.

**For a Play build:** allowed as is.

## epgshare01 (and the Freeview guide)

Settee lists built-in guide feeds (`EpgRepository.BUILT_IN_FEEDS`): epgshare01's UK, US, Canada and
Australia files, and dp247's Freeview guide on GitHub.

- **epgshare01 publishes no terms, licence or commercial rule.** Its [home page](https://epgshare01.online/)
  says it provides free EPG "for LEGAL use only", doesn't support piracy, and won't answer questions
  about player apps. The listings themselves are compiled from broadcasters' and platforms'
  schedules; epgshare01 grants nothing in them, and nobody could grant Settee a licence through it.
- **Freeview-EPG** ([dp247/Freeview-EPG](https://github.com/dp247/Freeview-EPG)) is GPL-3.0 code whose
  README describes its XMLTV data as "for personal use", scraped from public websites.

**For a Play build:** allowed with conditions, on a reading of silence rather than permission: the
app only fetches public URLs on the viewer's behalf and ships none of the data. To keep the paid
build from looking like it sells guide data, present these as third-party feeds the viewer chooses
(not "Settee's guide"), and don't name them in the store listing. Asking epgshare01 costs nothing.

## Sentry

Opt-in crash reports (ADR 0009, 0010) through `sentry-android-core` 8.67.0, sent with a DSN built in
from CI.

- **The SDK is MIT** ([getsentry/sentry-java](https://github.com/getsentry/sentry-java)).
- **The service.** Sentry's [terms](https://sentry.io/terms/), section 2.1, let a customer use the
  service "only for its internal business purposes"; monitoring your own app's errors is that.
  Nothing found limits the free plan to non-commercial use. The [pricing page](https://sentry.io/pricing/)
  describes the free Developer plan as one seat and 5,000 errors a month, "For solo devs working on
  small projects", which is audience, not a restriction. Section 17 limits no-charge access to a
  period Sentry designates; the free plan is presumably that designation, but the terms don't say.
- Which plan Settee's Sentry account is on wasn't checked here (it's the owner's account).

**For a Play build:** allowed with conditions: watch the free plan's 5,000-error monthly quota
against the extra installs (the key is already rate-limited to 30 events an hour, ADR 0009), and move
to a paid plan if Sentry ever designates the free one differently.

## Stremio

Settee talks to Stremio add-ons with its own client (`StremioClient.kt`); it doesn't ship Stremio's
SDK or code.

- **The protocol and SDK are open.** [stremio-addon-sdk](https://github.com/Stremio/stremio-addon-sdk)
  is MIT, "Copyright © 2019-2026 Smart Code OOD". Stremio's [terms](https://www.stremio.com/tos),
  section 1.3, call add-ons the work of "independent third-party developers", built on "an
  open-source SDK / protocol".
- **The name and logo are Stremio's.** Section 7.10 lists "logos, trademarks, domain names" among its
  protected content, needing "the prior written consent of the Provider" to reproduce. The terms'
  "personal, non-commercial use only" (7.5) governs using Stremio's own service, which Settee doesn't.

**For a Play build:** allowed with conditions: keep "Stremio" to plain descriptive text inside the
app (as now: "Stremio add-ons you've set up yourself"), use no Stremio logo, and keep it out of the
Play title, icon and anything suggesting endorsement. Whether the listing may mention it at all is a
listing question for the map ("Not yet specified").

## The GPL-3.0

Settee is GPL-3.0-or-later; the OpenTV contributors keep their copyright. Text: `LICENSE` in the
repository, as at [gnu.org/licenses/gpl-3.0](https://www.gnu.org/licenses/gpl-3.0.html).

- **Selling is allowed.** Section 4: "You may charge any price or no price for each copy". The FSF's
  [GPL FAQ](https://www.gnu.org/licenses/gpl-faq.html#DoesTheGPLAllowMoney) answers whether you may
  sell copies with "Yes, the GPL allows everyone to do this." (gnu.org refused automated reading on
  the day; the wording was checked against a [GNU mirror](https://ftp.gwdg.de/pub/gnu/www/licenses/gpl-faq.html).)
  The flip side, also section 4 and 10: every buyer may give away or rebuild it, and so may anyone
  with the source.
- **Source for each build sold (section 6).** A Play download is object code offered "from a
  designated place"; section 6d asks for equivalent access to the Corresponding Source "at no further
  charge", and lets it sit on another server (GitHub) if there are "clear directions next to the
  object code". In practice: a source link in the Play listing's description and in the app (About
  already has "Source code"), and the source of *each* Play version, tagged at the commit it was
  built from, kept available for as long as that build is offered. "Corresponding Source" includes
  the scripts that build it (section 1), so `torrentlib/` and its build script, already in the repo,
  count.
- **Built-in keys.** Corresponding Source is "source code" needed to build, install and run the
  work. API keys and the Sentry DSN are credentials, not source; leaving them out of the public
  repository is how GPL apps generally ship, and a rebuild without them works with those services
  off. Nothing found settles this formally, so it's flagged, not resolved.
- **Appropriate Legal Notices (sections 0 and 5d).** An interactive work must show a copyright
  notice, that there is no warranty, that it may be conveyed under the GPL, and how to see the
  licence. About has a Licence row (GNU GPL v3.0, linking to gnu.org) and "Based on OpenTV", but no
  copyright line and no "no warranty" statement. Both are gaps today, Play or not.
- **Keep the OpenTV contributors' notices.** Section 4 and 5a: keep every file's copyright header and
  mark changes. CLAUDE.md already forbids renaming them.
- **No further restrictions (section 10).** The Play build may not add terms that stop buyers
  copying, sharing or modifying it: no EULA beyond the GPL. Play's
  [Developer Distribution Agreement](https://play.google/developer-distribution-agreement.html)
  (effective 15 September 2025), section 5.3, grants buyers a licence of its own and lets a developer
  add an EULA; it is a floor, and adds no copying restriction the GPL forbids. Many GPL apps sell on
  Play on this basis.
- **"Installation Information" doesn't apply.** Section 6's duty to hand over signing keys covers
  User Products (consumer hardware); an app sold on its own isn't one, so Play App Signing is fine.
- **Play's warranties.** DDA section 11.1 has the developer warrant holding the IP rights in the
  product, and 11.2 the right to distribute third-party material. The owner holds the OpenTV
  contributors' code under the GPL's licence, not as owner; compliance with the GPL is what gives the
  right to distribute it. A wording point to be aware of, not a known blocker.

**For a Play build:** allowed with conditions: source per Play version with directions in the listing
and the app, copyright and no-warranty lines in About, OpenTV's notices kept, no EULA.

## Bundled parts

Their licences, and whether any conflicts with the GPL or with selling through Play:

| Part | Licence | GPLv3 compatible? | What it asks of a sold copy | Shown in Licences today? |
|---|---|---|---|---|
| AndroidX, Compose, Room, WorkManager, DataStore, Media3 ([androidx/media](https://github.com/androidx/media)), OkHttp, Coil, ZXing, Kotlin and coroutines | Apache-2.0 | Yes ([FSF list](https://www.gnu.org/licenses/license-list.html)) | A copy of the licence, and any NOTICE text ([Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) section 4a, 4d) | No |
| smbj 0.15.0, and its asn-one | Apache-2.0 (smbj's POM and file headers) | Yes | As above | No |
| Bouncy Castle, SLF4J, MBassador (smbj's dependencies) | MIT | Yes | The copyright and permission notice in all copies | No |
| Sentry SDK (`sentry-android-core`) | MIT | Yes | As above | No |
| FFmpeg, via Jellyfin's `media3-ffmpeg-decoder` | LGPL-2.1-or-later (built without GPL or nonfree parts) | Yes | Licence text, and where its source is: `assets/licences/FFMPEG.md` | Yes |
| anacrolix/torrent and its Go libraries, in `libgojni.so` | MPL-2.0, plus Apache-2.0, MIT, ISC and BSD-style | Yes (MPL-2.0 via its secondary-licence clause) | Licence texts and where the MPL source is: `TORRENT.md`, `torrent-licences.txt` | Yes |
| Young Serif, Alegreya Sans | SIL OFL 1.1 | Shipped as an aggregate, not linked | The OFL text; the fonts may be "sold with any software" but not "sold by itself" (OFL conditions 1 and 2) | Yes |
| TMDB logo | TMDB's mark, used only to attribute | n/a | TMDB's attribution rules, above | Yes |

Nothing bundled forbids selling or distribution through Play. The gap is that the Licences screen
names only the fonts, FFmpeg, anacrolix/torrent and TMDB, so the Apache-2.0 and MIT notices that
should travel with the APK don't (the GitHub build too). The fix is a generated list of every
runtime dependency's licence in the app. (`app/build.gradle.kts` keeps the Sentry Gradle plugin from
adding its own dependency list to the APK; that's about what Sentry receives, and doesn't stop a
licence list of Settee's own.)

## What this means for the Play build

| Party | Verdict | Terms cited | What it means for a Play build |
|---|---|---|---|
| TMDB | Needs a licence or change | [API Terms](https://www.themoviedb.org/api-terms-of-use) 1.A, 2.A, 3; [FAQ](https://developer.themoviedb.org/docs/faq) | A commercial agreement (unpublished price), or the Play build ships without Settee's TMDB key and loses artwork, logos, search and TheIntroDB lookups |
| OpenSubtitles | Allowed with conditions (unconfirmed) | [About the API](https://opensubtitles.tawk.help/article/about-the-api); [Pro packages](https://opensubtitles.tawk.help/article/pro-packages); [REST docs](https://opensubtitles.stoplight.io/docs/opensubtitles-api/e3750fd63a100-getting-started) | Keep one built-in key, viewer sign-in and the credit; confirm with OpenSubtitles, since its terms page wasn't readable |
| TheIntroDB | Needs a licence or change | No terms found; [OpenAPI](https://theintrodb.org/openapi.yaml); Settee's note in `TheIntroDbClient.kt` | Written permission for a paid app, or the Play build asks IntroDB only; v3 is frozen either way |
| IntroDB | Allowed as is | [IntroDB terms](https://introdb.app/docs/terms) | Keep usage reasonable and the credit |
| epgshare01 (and Freeview-EPG) | Allowed with conditions (no terms) | [epgshare01](https://epgshare01.online/); [Freeview-EPG](https://github.com/dp247/Freeview-EPG) | Offer them as third-party feeds the viewer picks; don't sell or list them as Settee's guide |
| Sentry | Allowed with conditions | [Terms](https://sentry.io/terms/) 2.1, 17; [pricing](https://sentry.io/pricing/); SDK MIT | Fine on the free plan within 5,000 errors a month; ship the SDK's MIT notice |
| Stremio | Allowed with conditions | [Terms](https://www.stremio.com/tos) 1.3, 7.10; [SDK](https://github.com/Stremio/stremio-addon-sdk) MIT | Descriptive mentions only; no logo, nothing in the title or icon, nothing implying endorsement |
| GPL-3.0 (Settee, OpenTV contributors) | Allowed with conditions | GPL-3.0 sections 0, 4, 5, 6d, 10; [FSF FAQ](https://www.gnu.org/licenses/gpl-faq.html#DoesTheGPLAllowMoney); [Play DDA](https://play.google/developer-distribution-agreement.html) 5.3, 11 | Source of each Play version tagged and linked from the listing and the app; copyright and no-warranty lines in About; OpenTV notices kept; no EULA; anyone may rebuild and give it away |
| Apache-2.0 and MIT libraries | Allowed with conditions | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) 4; MIT notice clause; [FSF list](https://www.gnu.org/licenses/license-list.html) | Add their licences and notices to the Licences screen (a gap in the GitHub build too) |
| FFmpeg (LGPL), anacrolix/torrent (MPL-2.0) | Allowed as is | `assets/licences/FFMPEG.md`, `TORRENT.md` | Already carried, with their sources named |
| Fonts (OFL 1.1) | Allowed as is | OFL 1.1 conditions 1, 2 | Already carried; never sell the fonts on their own |
