# What Settee must declare on Play's Data safety form, and what its privacy policy must say

Research notes, 2026-12-14, for #832 (map #827). Question: for every service Settee calls and everything
it stores, what goes on Google Play's Data safety form, and what must the privacy policy say?

Settee's behaviour is read from `main` at `320b9abf`. Play's rules are read from Play Console Help.
Where Play's text doesn't settle a case, the notes say so and give the reading they rely on. This is
planning, not legal advice: the owner fills in the form and answers for it, as Play says the developer
"alone" is responsible for the declarations.

## Short answer

- **Declare three things for sure, all optional:** crash logs, diagnostics and a device or other id,
  all from Sentry, all opt-in, collected but not shared (Sentry processes them for Settee).
- **Declare two more to be safe, optional:** in-app search history (typed Search text sent to TMDB
  once an add-on is set up) and "other actions" in App activity (which title or episode is being
  watched, sent to TheIntroDB, IntroDB, OpenSubtitles and TMDB). They go to third parties that don't
  work for Settee, so they count as **shared** too.
- **Don't declare** the viewer's own provider, Stremio add-ons, OpenSubtitles sign-in, torrent peers,
  LAN sync, the NAS or the phone pairing page. These are the viewer's own accounts and devices, which
  Play's Google Drive example leaves out, or transfers the viewer starts on purpose. Provider logins
  stored on the device aren't "collected": Play only counts data sent off the device.
- **Encrypted in transit: Yes**, because everything declared goes over HTTPS. That answer only holds
  while provider traffic stays undeclared, since a lot of it is plain HTTP.
- **Deletion: Yes** is defensible for Sentry (it deletes errors after 30 or 90 days by plan). It can't
  be promised for what TMDB and the others keep. See [Deletion](#deletion).
- **`docs/PRIVACY.md` falls short** on nine points: it opens "Settee collects nothing about you", which
  contradicts the form; it leaves out OpenSubtitles, the guide feeds and LAN sync and SMB; it has no
  developer name, privacy contact or retention period; it isn't titled a privacy policy; and the app
  doesn't link to it. See [Gaps](#gaps-in-docsprivacymd).
- **Not a Data safety point, but a blocker:** the GitHub self-updater must not ship in the Play build.

## Play's rules that decide it

From [Provide information for Google Play's Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469)
(below, "the Data safety page"):

- **Collection** is "transmitting data from your app off a user's device". That covers data sent to
  third parties as well as to the developer, and data sent by SDKs.
- **Sharing** is transferring user data collected from the app to a third party.
  It's **not** sharing when it's:
  - from a specific user-initiated action the user would reasonably expect, or after prominent
    disclosure and consent;
  - to a **service provider** that "processes it on behalf of the developer";
  - for legal reasons;
  - **fully anonymised** data.
  The user-initiated exemption is listed under sharing only; collection has no matching exemption.
- **Not collection:** data processed only on the device; data sent end-to-end encrypted, unreadable
  by anyone but sender and recipient. **Ephemeral** processing (held in memory only for one request)
  still goes on the form, but isn't shown on the listing.
- **The Google Drive FAQ** (under "Completing the Data safety form"): if the viewer uploads to their
  own drive or cloud account, under that provider's terms, and the app "never collects or accesses
  the data", it need not be declared. This is the nearest rule Play gives for a server the viewer
  picks, and the reading below leans on it.
- **Pseudonymous data still counts**, such as diagnostics tied to a device id.
- **IP addresses** aren't a data type of their own. They're declared by what they're used for: used to
  work out where someone is, they're Location.
- **Optional** means every user can decline, opt in or opt out, so both opt-in and opt-out
  qualify. Anything core to the app is required.
- **Encryption in transit** is one answer for all collected data. **Deletion** counts if there's a
  way to ask for it, or if data is deleted or anonymised automatically within 90 days.
- **Every app**, including one that collects nothing, completes the form and gives a privacy policy link.

The data types that matter here (all from the Data safety page's list):

| Category | Type | Play's description |
| --- | --- | --- |
| App info and performance | Crash logs | crash counts, stack traces, related crash data |
| App info and performance | Diagnostics | load time, latency, frame rate, technical diagnostics |
| Device or other IDs | Device or other IDs | ids tied to a device, browser or app (MAC, Firebase installation id, advertising id) |
| App activity | In-app search history | what the user searched for in the app |
| App activity | Other actions | other activity, such as gameplay or likes |
| Personal info | User IDs | account ids, numbers or names tied to a person |

## Per service

"Collected" and "shared" use Play's definitions above. "Exempt" names the rule that keeps it off the
form. Every service sees the device's IP address. None of them is used for location, so IP isn't
declared anywhere.

### Services that work for Settee or that Settee chose

| Service | What it gets | Collected / shared | Optional | In transit | Deletable |
| --- | --- | --- | --- | --- | --- |
| **Sentry** (crash, error, service-failure and slow-journey reports; ADR 0009, 0010) | Stack traces (crash logs). Free memory, timings, network wait, screen route name, provider kind, database thread samples (diagnostics). A random install id (device or other ID). App, OS and device model. Sentry isn't set to keep IP (`isSendDefaultPii = false`, `CrashReports.kt`). | **Collected.** Not shared: Sentry is a service provider processing for Settee. | **Yes**, opt-in (setup "Not now" has the highlight; Settings → Privacy; Send / Always send). One error report can be sent from Report with reports off: still optional. | HTTPS, TLS ([Sentry security](https://sentry.io/security/)) | Automatically: errors are kept 30 days on Developer, 90 on Team and Business ([retention](https://docs.sentry.io/security-legal-pii/security/data-retention-periods/)), so within Play's 90 days on any plan. |
| **TMDB**, catalogue lookups (`TmdbClient`) | Titles and years from the provider's catalogue, Settee's key, after every refresh and on opening a title's page. Posters from `image.tmdb.org`. | Catalogue-wide lookups aren't about the viewer: not user data. **Opening a title's page** says what the viewer looked at: counted with "other actions" below. | Lookups: no (any build with the key). | HTTPS | Not by Settee: TMDB's own logs. |
| **TMDB**, add-on features (`TmdbAddonLookups`) | **What the viewer types into Search**, as they type. A show's seasons by TMDB id. A title by IMDb id when one arrives by sync. | **In-app search history: collected and shared.** TMDB isn't acting for Settee, so the service-provider exemption doesn't fit. The viewer typed the search, but doesn't expect it to go to TMDB, so the user-initiated exemption is weak. | **Yes**: only once an add-on is set up. | HTTPS | Not by Settee. |
| **TheIntroDB, IntroDB** (`TheIntroDbClient`, `IntroDbClient`) | Which episode is starting (show's TMDB or IMDb id, season, episode), and the next one. | **Other actions: collected and shared.** Pseudonymous (IP only), which Play still counts. | **Yes**: Settings → Display → Skip intros and credits, on by default (opt-out counts as optional). | HTTPS | Not by Settee. |
| **OpenSubtitles**, searches and downloads (`OpenSubtitlesClient`) | Which film or episode (TMDB id, or title and year; season and episode), with Settee's key and the viewer's token. Automatic only when signed in with auto-download on. | **Other actions: collected and shared**, as above. | **Yes**: the viewer signs in or searches. | HTTPS | Not by Settee. |
| **GitHub**, update check (`UpdateChecker`) and the APK download | Nothing but the request and a fixed `User-Agent`. | No user data. **Must be left out of the Play build anyway**: Play bars an app that "may not modify, replace, or update itself" outside Play ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379)). | - | HTTPS | - |
| **Built-in guide feeds**: epgshare01 and the GitHub-hosted Freeview feed (`EpgRepository.BUILT_IN_FEEDS`) | A plain download of a public XMLTV file. Turned on automatically when a provider's channel names carry a region tag (`REGION_TO_FEED`). | No user data (IP only, not used for location). | - | HTTPS | - |
| **settee.netlify.app** (`HelpTopic`) | The app never contacts it: help opens on the phone from a QR code. | Not the app's traffic. | - | - | - |

### The viewer's own accounts, devices and choices

| Service | What it gets | Why it isn't declared | In transit |
| --- | --- | --- | --- |
| **The provider** (Xtream, M3U, Stalker) and the images its catalogue points to | Address, username, password or MAC, what's played. Stored in the app's private database. | The viewer's own subscription, under the provider's terms; Settee's developer never sees it. The Drive FAQ's reasoning. Storing it on the device isn't collection (on-device processing). | **Often plain HTTP** (`usesCleartextTraffic="true"`). See [Risks](#risks). |
| **Stremio add-ons** (`StremioClient`) | The title's IMDb id, season and episode; the add-on's address, which may hold the viewer's key for another service. | Addresses the viewer entered, as with the provider. Also user-initiated (opening a title's streams). | Whatever the add-on's address uses. |
| **OpenSubtitles sign-in** (`OpenSubtitlesAccount`) | The viewer's username and password, sent to OpenSubtitles; the password is sealed with the Android Keystore on the device. | The viewer's own account at a third party, used only to sign in to it. Medium confidence: it's Settee's integration and key, so a cautious owner could declare Personal info → User IDs as shared. | HTTPS |
| **Torrent peers** (`player/torrent/`) | The device's IP and which file it's fetching, to everyone sharing it. | Off until the viewer turns Torrents on, after Settee asks: a specific, user-initiated, consented transfer, so not sharing. The data goes to peers the viewer chose to use, not to Settee. | BitTorrent's own protocol |
| **LAN or Tailscale sync** (`sync/SyncServer`, `SyncClient`) | Profiles' favourites, positions and names, to another of the viewer's devices, with a pairing code. | The viewer's own devices, started by the viewer, no third party. | **Plain HTTP** on the local network (`SyncClient` builds `http://…/export`). |
| **NAS (SMB)** (`recording/SmbClient`, `sync/NasSync`) | Sync bundles, recordings and diagnostics, with the viewer's NAS login. | The viewer's own storage: exactly the Drive FAQ case. | SMB, encryption not forced (smbj's defaults: only if the NAS insists). |
| **Phone pairing page** (`pairing/`) | The provider details the viewer types on their phone, to the TV. | Data coming onto the device, not leaving it. | Plain HTTP on the local network. |

## Draft Data safety answers

**Data collection and security**

- Does your app collect or share any of the required user data types? **Yes.**
- Is all of the user data collected by your app encrypted in transit? **Yes** (Sentry, TMDB,
  TheIntroDB, IntroDB, OpenSubtitles are all HTTPS).
- Do you provide a way for users to request that their data is deleted? **Yes**, on Sentry's automatic
  deletion within 90 days, plus a contact for asking sooner. See [Deletion](#deletion) for the catch.

**Data types**

| Data type | Collected | Shared | Ephemeral | Required or optional | Purposes |
| --- | --- | --- | --- | --- | --- |
| App info and performance → Crash logs | Yes | No | No | Optional | Analytics (app stability) |
| App info and performance → Diagnostics | Yes | No | No | Optional | Analytics |
| Device or other IDs | Yes | No | No | Optional | Analytics (telling one device's ten crashes from ten devices') |
| App activity → In-app search history | Yes | Yes (TMDB) | Yes for Settee's own part: it isn't kept | Optional | App functionality |
| App activity → Other actions | Yes | Yes (TMDB, TheIntroDB, IntroDB, OpenSubtitles) | As above | Optional | App functionality |

Everything else (location, personal info, financial info, messages, files, contacts, web browsing,
installed apps) is **not collected**. Play billing's payment details aren't declared: Play's FAQ leaves
out financial data the payment service collects when the app never sees it.

**The leaner alternative.** An owner could argue the two App activity rows away: the lookups carry no
account, are what any metadata app does, and the user-initiated exemption covers typed searches. Play
gives no example that settles it either way, and under-declaring is the riskier mistake (Play enforces
declarations that don't match behaviour). The cost of declaring is one line on the listing, "shares app
activity", which the privacy policy can explain. These notes recommend declaring.

### Deletion

The deletion question is about data the developer collects. Sentry's reports are deleted
automatically within 90 days, which Play counts. What TMDB, TheIntroDB, IntroDB and OpenSubtitles log
is under their own terms, and Settee can't delete it. Two honest ways out:

1. Answer **Yes**, and have the privacy policy say exactly that: Settee's reports are deleted within
   90 days, and lookups sent to those services are kept under their own policies (with links).
2. Answer **No**. Accurate, but the listing then says users can't ask for deletion.

These notes lean towards 1. A report can only be traced to a device by its random install id, so the
policy should also say how to ask for a device's reports to be deleted early (give the id, shown or
copyable in Settings → Privacy, if the app shows it; at the moment it doesn't).

## What Play requires of the privacy policy

From the User Data policy ([Play Console Help](https://support.google.com/googleplay/android-developer/answer/10144311)):

- **Where:** in the Play Console's privacy policy field **and** inside the app, as a link or as text.
- **Form:** an active, public, non-geofenced URL, not a PDF, not editable by others, and clearly
  labelled as a privacy policy (for example "privacy policy" in its title). Required even for an app
  that touches no personal data.
- **Content:** developer information and a privacy point of contact or a way to send enquiries; the
  kinds of personal and sensitive data the app accesses, collects, uses and shares; who it's shared with;
  secure handling; retention and deletion. It must name the entity on the Play listing, or the app.
  It must cover all of the app's data handling, not only what the Data safety form shows.
- **Sensitive data:** "authentication information" is personal and sensitive user data, to be handled
  securely, including sending it with modern cryptography such as HTTPS. Selling it is banned; a
  transfer the user starts isn't a sale.
- **Prominent disclosure and consent:** needed only where collection falls outside what a user would
  reasonably expect. It must be in the app during normal use, before collection, with an affirmative
  action to consent. Settee's crash report opt-in already meets this (ADR 0009: "Not now" has the
  highlight, and leaving the question isn't consent).
- **Account deletion:** only for apps that let users create an account in the app. Settee has none;
  signing in to OpenSubtitles is the viewer's own account elsewhere, so this doesn't apply.

## Gaps in `docs/PRIVACY.md`

The policy is hosted at `settee.netlify.app/docs/privacy`, built from `docs/PRIVACY.md` by
`site/scripts/privacy-page.mjs`. Against the rules above:

1. **It opens "Settee collects nothing about you."** Once the form says crash logs, diagnostics, an id
   and app activity are collected, that line contradicts it. (The ticket's "OpenTV collects nothing" has
   since become "Settee collects nothing", with the same problem.) Lead with what is collected instead.
2. **Not labelled a privacy policy.** The page is titled "Privacy". Title it "Privacy policy".
3. **No developer information or privacy contact.** It names no developer or entity matching the Play
   listing, and the only contact is "Open an issue", which needs a GitHub account and is public. Add the
   developer's name as on Play and an email address for privacy questions.
4. **Services missing from "Who your device talks to":**
   - **OpenSubtitles**: the sign-in (username and password sent to it), searches by title or episode,
     downloads, and that the password is sealed on the device. It's only mentioned under service failures.
   - **The built-in guide feeds** (epgshare01 and the GitHub-hosted Freeview feed), turned on
     automatically by channel names' region tags.
   - **The update check on GitHub** (or, for the Play build, a line saying Play handles updates).
   - **TMDB's image server** for posters and logos.
   - **LAN or Tailscale sync and the NAS**: what each carries and that both stay between the viewer's own
     devices and storage.
   - **The phone pairing page**: it's described in the app, but not in the policy.
5. **No retention or deletion policy.** It says uninstalling deletes local data, but not how long Sentry
   keeps reports (30 or 90 days by plan), how to ask for early deletion, or that third parties' logs are
   under their own policies.
6. **Secure handling is only half there.** The scrubbing is described in detail; transport isn't.
   Say which traffic is HTTPS (Sentry, TMDB, the intro services, OpenSubtitles), and that provider
   traffic, LAN sync and the pairing page may be plain HTTP. (The cleartext section covers providers
   only.)
7. **Who it's shared with, in one place.** List the third parties that receive app activity (TMDB,
   TheIntroDB, IntroDB, OpenSubtitles) and Sentry as the processor for reports, with links to their
   policies, and say nothing is sold.
8. **The AI triage of reports.** It says an AI agent run by the maintainer reads reports daily. If that
   agent's model runs at an outside service, that service receives report contents: name it, as a
   processor, or say it runs locally.
9. **No link from the app.** Settings → Privacy has only the crash report switch, and `HelpTopic` has no
   privacy entry. Play wants a link or the text in the app. On a TV the practical options are a
   `HelpTopic` QR code to the policy page, or the policy text itself in Settings → Privacy.

Once Settee is paid on Play, the policy should also say that Google handles the purchase and Settee
never sees payment details, and declare anything a licence check (such as Play Integrity) sends if one
is added.

## Risks

- **Provider logins over plain HTTP.** The User Data policy treats authentication information as
  sensitive and asks for modern cryptography in transit. Settee sends provider passwords over HTTP
  whenever the provider's address is HTTP, which is most panels. These notes read that traffic as the
  viewer's own account, not Settee's collection, but a reviewer could still see it as insecure handling
  of credentials. Mitigations: prefer HTTPS when a panel offers it, warn when it doesn't, and keep the
  cleartext section in the policy.
- **The App activity rows are a judgement.** Play has no example of an app sending titles to public
  metadata APIs. Declaring them is the safe side.
- **Anything new that leaves the device** (an SDK, a licence check, a new lookup service) changes the
  form: Play's form describes every version on Play, and any version requiring a data type makes it
  required.

## Sources

- Google Play Console Help, [Provide information for Google Play's Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469)
- Google Play Console Help, [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311)
- Google Play Console Help, [Device and Network Abuse policy](https://support.google.com/googleplay/android-developer/answer/9888379)
- Sentry, [Security](https://sentry.io/security/) and [Data retention periods](https://docs.sentry.io/security-legal-pii/security/data-retention-periods/)
- Sentry, [Android data collected](https://docs.sentry.io/platforms/android/data-management/data-collected/)
- Settee on `main` at `320b9abf`: `docs/PRIVACY.md`, `docs/adr/0009-*`, `docs/adr/0010-*`,
  `core/CrashReports.kt`, `update/UpdateChecker.kt`, `data/remote/` (TMDB, OpenSubtitles, TheIntroDB,
  IntroDB, Stremio), `data/repo/EpgRepository.kt`, `core/HelpTopic.kt`, `player/torrent/`, `sync/`,
  `recording/SmbClient.kt`, `pairing/`, `site/scripts/privacy-page.mjs`
