# Architecture

This document explains the decisions that are not obvious from reading the code, and in
particular the ones made in direct response to how apps in this category typically fail.

## The shape of it

```
app/src/main/java/app/opentv/
├── core/           ServiceLocator — the whole dependency graph, one file
├── data/
│   ├── model/      Domain models, which double as Room entities
│   ├── db/         Room database and DAOs
│   ├── remote/     XtreamApi — the provider panel client
│   ├── parser/     M3uParser, XmltvParser — pure, streaming, heavily tested
│   ├── repo/       SourceRepository, CatalogRepository, EpgRepository
│   └── work/       SyncWorker — periodic background refresh
├── player/         PlayerController, PlaybackErrors
└── ui/             Compose screens and view models
```

Single module, single Gradle build. A multi-module setup would build faster in CI and is what
a team of ten would do. This is not a team of ten; it is a project whose survival depends on a
stranger with a broken channel being able to find the relevant code in under five minutes.

## No backend. At all.

OpenTV has no server. There is no account, no login, no cloud sync, no web dashboard for
editing your channel list from a browser.

This is the single most important architectural decision in the project, and it is worth being
explicit about why, because a web dashboard is a genuinely nice feature and users ask for it.

**A cloud dashboard has to be paid for every month, forever, per user.** An app funded by a
one-off payment or by donations cannot carry that. Every player that has tried has arrived at
the same place: the hosting bill grows with success, the revenue does not, and eventually the
servers go quiet — taking the app with them, because by then the app cannot start without
them. Users who paid discover that their "lifetime" purchase bought them a client for a
service that no longer exists.

So OpenTV stores everything on the device, in SQLite. The consequences are accepted honestly:

- Setting up a second TV means entering your details again. This is a real cost.
- Favourites and channel ordering do not follow you between devices.

And what is bought with it:

- The app costs nothing to run, so it cannot be switched off.
- Provider credentials never leave the device. Nobody has to trust the maintainers with them.
- It works with no internet connection to anything except your own provider.

If multi-device setup becomes painful enough, the answer is **export/import of a settings file**
— or, at most, optional sync through storage the *user* already owns and pays for. Never a
service the project has to fund.

## The EPG, and why it is written the way it is

A guide that quietly stops working is the defining bug of this app category. It is almost
always caused by the same implementation:

```
delete everything for this source
download the new guide
insert it
```

That is fine when it works. When the download stalls, the provider rate-limits, the box sleeps
mid-sync, or the XML is truncated, the user is left with an empty guide — and the only advice
anyone can give is "reinstall the app", which appears to help because it restarts the sync from
scratch. It fixes nothing. The next refresh fails the same way.

`EpgRepository` never deletes before it has the replacement:

1. Programmes are **written in batches of 500** as they stream out of the parser, each replacing
   the stored programme in its slot (`INSERT OR REPLACE` on the unique index over `(feedId,
   epgChannelId, startUtcMillis)`), so a refresh picks up the provider's corrections and a sync
   that dies at 60% leaves 60% of a *fresher* guide — strictly better than what was there. Not
   Room's `@Upsert`: parsed rows have `id = 0`, so its fallback `UPDATE … WHERE id = 0` matched
   nothing and kept the first download's details (#253).
2. Once a feed's download has **finished**, what that feed stored before it and the download
   contradicts goes (`deleteSuperseded`, #352). Replacing slots can't do this on its own: when a
   provider moves a programme from 20:00 to 20:05 its replacement takes a new slot, and the old row
   would stay, show as on now and draw over its successors in the grid. So for each channel the
   download listed, it deletes the feed's rows written before the sync started (ids are
   `AUTOINCREMENT`, so the highest id beforehand is the watermark) that overlap the span the
   download's programmes cover on that channel, earliest start to latest end. Per channel, because a
   feed that leaves a channel out this time hasn't said anything about it; only programmes written
   count towards the span, so what the parser skipped as too old doesn't widen it; and what lies
   before the span (already aired) or after it (past this download's horizon) stays.
3. Everything else goes **by age** (`deleteEndedBefore`), never by source, and only **after** a
   pass that downloaded a guide, once its programmes are written: the step above is the only other
   deletion, and it only removes what a finished download has just replaced. A pass that finds every
   feed within its refresh window, as most launches do, prunes nothing (#844): on the Fire TV Stick
   the prune is the slowest write a launch makes, and nothing new has arrived to replace what it
   drops. It deletes 2,000 rows at a time, each batch its own transaction, picked in `id` order.
   Guides are written channel by channel, so a day's ended programmes lie on almost every page of the
   table: one `DELETE` held SQLite's write lock for about a minute on the Stick. Batches picked by
   end time revisit those scattered pages again and again (514 MB of WAL on a model guide against
   54 MB in `id` order); in `id` order each batch rewrites pages near the last.
4. A failed sync, or one cut off part way, deletes nothing: what it wrote stays, and so does
   everything it didn't get to. It returns the reason.

A provider's feed can have **several addresses** (#505): a playlist's `url-tvg` may list more than one
guide, kept comma-separated in the source's one guide address (`GuideAddresses`; only an M3U source's is
split, since an Xtream login's address is one the viewer typed). `syncFeed` reads each in turn, and the
feed succeeds if any of them gave programmes. `deleteSuperseded` only gets the spans of the addresses
read in full, widened across them where two cover the same channel: one that failed or was cut off has
said nothing about what replaces the rest, so the programmes it gave last time stay until they age out
(`deleteEndedBefore`, which runs after any pass that downloaded a guide). A failed address beside a working one
is only logged (docs/ERRORS.md says why). When every address fails, the feed fails with the first
address's reason.

`XmltvParser` streams via `XmlPullParser` and emits programmes to a callback. A week of guide
data for a large provider is comfortably 150 MB of XML; nothing about that fits in the heap of
a cheap TV stick, and `String`-based parsing is an OOM waiting to happen. The parse and the
database writes run side by side (#749): the parser hands 500-row batches through a small bounded
queue to a writer coroutine, each batch its own transaction, so neither waits on the other and a
slow database holds the download back instead of filling the heap. A guide cut off part way still
gets every batch parsed before the break written, then reports the failure.

**Guide parsing is deliberately lenient about entities, and only about entities** (#347). Scraped
guides carry bare `&`s and HTML entities (`&nbsp;`, `&eacute;`) that strict XML stops at, every
sync, losing every channel after them. `LenientEntityStream` rewrites them in the byte stream
before KXmlParser sees it: a bare `&` becomes `&amp;`, HTML's Latin-1 and typographic entities
become numeric references, any other unknown entity comes through as literal text, including
ones a guide declares in its own DOCTYPE: resolving those needs KXmlParser's DOCTYPE processing,
which would let a hostile guide expand entities until the Stick runs out of memory. KXmlParser's
relaxed mode was rejected because it also tolerates broken structure, so a guide cut off part way
could pass as whole and prune programmes it never replaced. When a feed does fail part way, the
channel aliases read before the failure are still saved, like the programmes already written.

**Times are stored as UTC epoch millis, always.** `XmltvParser.parseXmltvTime` normalises the
`+0100`-style offsets that XMLTV uses, treats a missing offset as UTC rather than guessing the
device zone, and converts to local time only at draw time. It works the time out with arithmetic
(days from the civil date, digits read in place), not a `Calendar` per timestamp, which was over a
fifth of a big guide's parse (#749); `XmltvTimeArithmeticTest` holds it to `Calendar` over many
generated times. `XmltvTimeTest` changes the JVM's
default zone between assertions specifically to catch the "works on my machine, an hour out on
yours" bug.

`core/ViewerTime` is the one place a UTC millis becomes a local day: the guide's day windows (later
days midnight to midnight as calendar dates, so a clock-change day is 23 or 25 hours). `core/ViewerClock`
is the one place one becomes words: every clock time and day label on screen (the guide, its header
and preview, Search, the Live day label and Recordings, through `ui/LocalTimes`) and in error and Test
connection sentences. It reads the app's current language, the zone and the 12/24-hour choice each
time it draws, since a language change recreates the activity but not the process. Day labels come
from a skeleton (`EEEdMMM`) the language orders itself, never a fixed `"EEE d MMM"`. The device's
clock setting decides 12 or 24 hours everywhere, error sentences included, and with none chosen the
device's own language does, not the app's (#645). Neither reads the JVM's zone: callers pass the
graph's `ServiceLocator.Graph.zone`, which `DeviceZone` keeps up to date from Android's time-zone
broadcast, so travelling or changing zone redraws without a restart, and a test passes its own zone
to the graph (`zoneOverride`) instead of changing the JVM's default. `ViewerTimeTest` pins the windows
around both clock changes and in a 45-minute-offset zone; `ViewerClockTest` the language, order and
clock; `ViewerZoneTest` the broadcast; `GuideDaysTest` and `LiveBrowseTest` the guide's days end to end.

### Channels meet their guide by name

With no guide id from the provider, `EpgMatcher` joins a channel to a guide channel by the key
`ChannelNameNormalizer` makes of each name: lowercase letters, marks and digits in any script,
with the region prefix, quality tags and decoration gone, so `UK| BBC ONE FHD` and `BBC One` both
key to `bbc1`. Each script stays as written (no transliteration), but one name spelled two ways
meets itself: composed and decomposed accents, full-width letters, superscript and small-capital
decoration all fold first.

A name with nothing left once its prefix and tags go (`RU| HD`, `4K`) has an empty channel key
(#345). Its rows stay separate channels and get no guide by name, only a provider id or a manual
override: falling back to the raw name would key every such row of a region alike, and match them
to whatever guide channel shares their tags. Guide and category matching still use that fallback
(`Normalized.groupKey`), where a name of only tags is the guide's own and does say something.

Matching reads and cleans every channel's name, so a guide pass only redoes it when something it
reads has changed: a guide downloaded, a moved built-in guide's channel list dropped, or channels
saved since it last ran. That last is a stamp kept in `AppSettings` and compared with the sources'
`lastCatalogSyncMillis`, so channels a refresh saved before the process went are still matched
(#582). A pass that skips it still counts the working guides from the stored matches. A channel's
name key, its `groupKey` with the region dropped, is stored and indexed as `nameKey`: the lineup
finds every region's rows of a Channel in one indexed lookup, where a suffix match on `groupKey`
read every channel once per favourite. Change `groupKey` through `Channel.withGroupKey`, which
keeps the two in step.

### An open guide while a sync writes

Each batch re-runs every Room query on `programmes`, so an open guide used to regroup and rebuild
its rows hundreds of times during one sync (#257). Two things stop that:

- `EpgRepository.observeWindow` and `observeNow` are `settled()` (`data/repo/SettledListings.kt`):
  the first listings straight away, then the latest at most every two seconds, ending on the
  finished listings, and never the same listings twice in a row. Not a plain `debounce`: that
  delays start-up and shows nothing new until a long first download ends. Settled in the
  repository, not the screen, so anything else that watches the guide gets the same.
- `guideBuilds` (`ui/ProgrammeIndex.kt`) times the guide's next rebuild for more listings from the end
  of the last build, not from when the listings arrived: building "All channels" for a big
  provider outlasts the pause on a Fire TV Stick, and paced from arrival it rebuilt back to back.
  New channels and a new window's first listings never wait.

### Every table is observed from the moment the database opens

Before a Room `Flow` emits its first value, its tables must be observed: if nothing observes one yet,
Room installs that table's triggers first, in a write transaction. So a screen's first read could wait
behind whatever long write held the lock, and on the Stick the launch's guide prune held it for a
minute while the first screen stayed black, waiting on Profiles and sources (#844). The graph keeps
every table observed from when it builds the database (`OpenTvDatabase.observeEveryTable`, on
`appScope`). The long writes wait for the triggers to be in before they download or write anything,
through `Graph.awaitEveryTableObserved`: `CatalogueRefresh`, which every refresh goes through, and the
launch's `FirstOpenWork`, whose normaliser catch-up rewrites every channel and whose NAS sync merges
other devices' bundles. So no first read needs the lock behind them. Waiting there rather than when the database is built
keeps opening it off the main thread, which is often the first to ask for it. The tables come from
`sqlite_master` rather than a list kept by hand, so a new table is covered without anyone remembering
it; one Room doesn't know, such as a migration's leftover, is skipped, since naming it would stop Room
observing any. If observing fails anyway, refreshes go ahead rather than wait for ever. It
collects Room's own invalidation flow rather than calling `addObserver`, which blocks until the
triggers are in: that can't run on the main thread, and in a virtual-time test it deadlocks the one
thread Room's queries run on. The cost is a trigger firing for every row written: on the Mac model
a 40,000-channel catalogue refresh and a 2,000-channel, 9-day guide write each took 10–15% longer.

## Every Catalogue Refresh goes through one module

`data/repo/CatalogueRefresh` is asked by every trigger: the periodic worker, a manual refresh, adding a
provider, opening Movies or Shows, app launch and Guide settings. It decides what each fetches and in what
order, so the triggers can't drift apart.

- **Freshness is per provider and recorded by every VOD fetch,** so opening Movies straight after a
  refresh downloads nothing, and a provider added since the last fetch is still fetched. A list that failed
  or came back with nothing at all isn't recorded, so the next open tries again; saving a provider clears
  its record, because its login may now be another account's.
- **Each part of a provider (live, VOD) has one download at a time.** A second request with the same login
  details shares the running one's result, and a provider's parts take turns. Downloads run in the module's scope, so the first to ask
  leaving a screen doesn't take the download away from the others.
- **New Episode detection is waited for by refreshes nobody is watching and launched by ones a viewer is.**
  Each caller's own rule, whoever started the download they're sharing. Detection takes the provider's turn,
  so its panel requests don't overlap another download from that provider.
- **A VOD download with a login the provider no longer has doesn't run, or count as fresh if it already had.**
- **`RecordingEngine` books one rule's airings at a time,** because booking checks for a row and then inserts one.
- **`RecordingEngine` starts one capture per channel id at a time,** so a double press of Record joins the
  recording already running rather than opening a second connection, which a one-connection line refuses
  or bans. Each Quality has its own id, so HD and SD still record side by side. It's its own lock, not
  the booking one: a rule's booking holds that while it starts an airing that's on now, and a Kotlin
  `Mutex` can't be taken twice.
- **Manual refreshes run as background work,** so they outlive the screen, which watches `state` instead.
- **The periodic and manual refreshes run as a foreground worker (`setForeground`, typed `dataSync`),**
  because as ordinary work they're JobScheduler jobs, which Android stops at ten minutes, and channels plus
  a big guide on a Fire TV Stick take longer (#817). If Android refuses the foreground service (12+, from
  the background), the refresh runs as ordinary work. A manual refresh Android stopped anyway reruns as
  `ManualAgain`, keeping the guides it downloaded since the viewer pressed Refresh.

## Catalogue refresh preserves what the user did

`ChannelDao.replaceCatalogue` merges rather than wipes: it reads only what it keeps of the stored
channels (`ChannelUserState`: the row id, `hidden`, `sortIndex`, custom name and both guide ids, not
names or URLs, so a large catalogue isn't held twice while it merges), carries those across to the
incoming rows by `streamId`, updates the rows it matched and inserts the rest (not Room's `@Upsert`,
whose failed INSERT a row was most of a refresh's work; see `updateOrInsert`), and only then
deletes channels the provider no longer lists. A `streamId` handed to it twice is saved once, as its
last listing; `M3uParser` never hands it one twice (see below). Movies and series save the same way (`VodLists`): each saved title is stamped with the
refresh, in the same transaction, and once a whole list is saved `RetiredTitles` deletes the source's
titles with an older stamp, and a deleted series' episodes. A list that fails or is cut off throws
before anything is saved, and an empty one deletes nothing. A series' episodes are matched the same way
when its `get_series_info` reply lists any: the stored ones it leaves out are deleted. Before a title
goes, its resume points move to a Version of it that's left (ADR 0007), and only with none left are they
deleted with it, so no position points at a deleted title. Favourites live in their own per-Profile table,
matched by source name and provider id (not stream URL, which Xtream changes with the live format
and the password), so a channel dropped and re-listed keeps them.

A channel left out of one refresh is still deleted, and comes back as a new row with a new id. So
that it comes back as the viewer left it (#333), what they set on it (`sortIndex`, custom name, both
guide ids) is kept in `channel_edits` by source name and `streamId` just before the delete
(`deleteStaleKeepingEdits`), the same shape as `channel_hidden_changes`, and the merge applies it to a channel
that arrives with no stored row. Series links and reminders record their channel by source name and
`streamId` too: their `channelId` is a cache of the row, relinked at the end of every refresh, and
one whose channel is still missing stays listed and books nothing until it returns. Keeping deleted
rows marked gone was rejected: every channel query would need to leave them out.

This is why `M3uParser` works so hard to produce a **stable** `streamId`. A channel with a
`tvg-id` is `tvg:<tvg-id>`; one without is `url:` plus an FNV-1a hash of its whole URL rather than
`String.hashCode()`, and a URL listed twice is kept once, as its first listing. An unstable id
means every refresh looks like a completely new set of channels, and the user's favourites, hidden
channels, custom names and ordering silently vanish.

Channels that share a `tvg-id` (regional variants, or a playlist that puts `0` on every channel)
are all kept (#500). The first listed keeps `tvg:<tvg-id>`, exactly the id it had when the parser
dropped the rest, so nothing a viewer set on it moves; each later one gets `tvgrepeat:` plus a hash
of the `tvg-id` and its name, and its ordinal among repeats when the name repeats too, so a rotating
URL token doesn't change it. Every one keeps the shared `tvg-id` as its `epgChannelId`, so they all
match the guide. Giving every channel a `tvg-id`-plus-name id was rejected: it would have moved the
id of every channel already stored. The cost is that if a provider reorders its repeats, a
different one becomes "first" and the two swap what the viewer set on them. Hashing the URL
without its query string, which would survive rotating tokens, was rejected for the same reason:
it would move every stored no-`tvg-id` channel whose URL has a query.

### Episodes load lazily, with two exceptions

A series' episodes are fetched when it is opened (`CatalogRepository.openSeries`, and
`ensureEpisodes` for its other Versions), never during catalogue sync: one `get_series_info` per
show across a 10,000-show catalogue would take hours. That one reply also back-fills a bare row's
details, so opening a show asks its panel once, and its episodes are stored before TMDB is asked. The first exception is New Episode detection. Whenever the catalogue's shows are merged, every
show whose `last_modified` moved forward goes to `ViewerLibrary.newEpisodes`, which fetches the
episodes only of shows some Profile on the device is caught up on, one at a time. That is normally
a handful of calls, not the catalogue. A refresh (the worker, or Refresh in settings) waits for it.
The Movies and Shows re-sync as the app opens launches it instead, so its spinner isn't held, but
can't skip it: once the stored times have moved, a later refresh would never see that show again.

A show kept from an add-on (ADR 0011) has no panel: `fetchEpisodes` asks TMDB for its seasons instead,
appended to one show request rather than one request a season, and stores them through the same
`storeEpisodes`, so local ids, `firstSeenMillis` and retired episodes behave as a Provider's do. Each
episode's id is the show's IMDb id plus season and episode (`tt…:1:3`), what add-ons are asked with;
Specials and episodes not yet aired are left out, as no add-on has them and Up Next mustn't point at
one. They have no stream URL, but what tells the show page that OK opens the add-on picker is their
source (`AddonsSourceId`), since a Provider's episode can lack one too.

A Provider's show gets the seasons TMDB lists that it doesn't carry the same way (#683): once the
Provider's episodes are stored on opening its page, `AddonSeasons` keeps an Add-ons copy of the show,
keyed by IMDb id and with the Provider's TMDB id, so ADR 0007 groups it, and only when TMDB lists a
season none of the Provider's Versions has. The copy keeps the seasons no Provider's Version carries
plus those it kept before (`addonSeasonsKept`), so it never duplicates the Provider's seasons, and a
season the Provider adds later stays as the copy's Version of it, progress and all. The page's Versions
fetch leaves a Provider's show's copy to `AddonSeasons`, so it never races the Provider's own fetch.

The second is sync. Progress from another device can name an episode this one hasn't stored, so the
position also carries its `seriesId`, and `WaitingProgress` fetches that series in the background
after `SyncEngine.apply` has returned, so no sync screen waits on a provider. Each series is fetched
once per run, however many positions or peers name it, and a failed fetch stops the rest for that
source, so a provider that's down costs one timeout. A run fetches at most 25 series, and skips
disabled sources. No position is stored while it waits: the peer's bundle still carries it, so a
later sync tries again. Only an episode the provider's answer left out is noted, so it stops being
asked for. The fetched episodes are dated back to the position rather than now, because they're new
to this device, not to the viewer, and mustn't show as New Episodes (ADR 0004).

A title kept from an add-on travels the same way, under the Add-ons source's name and its IMDb id.
A receiver that never kept it, even one with no add-ons and so no Add-ons source yet, hands its film
positions, episode positions and starred Favourites to `WaitingProgress`, which keeps the title from
TMDB's look-up by IMDb id (`AddonTitles.keepSyncedFilm`/`keepSyncedShow`), fetches a show's episodes
from TMDB when a position is on one, then merges the positions. A Favourite is stored by name and id
on arrival already and lists once its title is kept. TMDB down, or no TMDB Key, stops the run for a
later sync; an IMDb id TMDB doesn't know is noted, like a missing episode, so it isn't asked again.

Episode lists carry no time the provider added each episode, so each row records when this device
first stored it (`firstSeenMillis`). A New Episode is an Up Next first seen after the Profile
Watched the episode before it. That is worked out on the fly rather than stored per Profile, so it
works for every Profile and needs nothing synced. A re-fetch matches rows by provider episode id,
keeping the local id that resume points use and the first-seen time.

### TMDB fills in the background, and again every six months

With Settee's built-in TMDB Key, the background pass after a catalogue sync (`MovieGenres` for films,
`SeriesTmdbPass` for series) asks TMDB about every title once, 200 at a time with a minute's rest
between, and asks again once its answer is six months old: posters and casts change, and a title TMDB
had no match for may have one since. The same pass asks the provider `get_vod_info` about each film it
hasn't answered about, at least a second apart (#591): back to back, a fast panel saw about 240 requests
a minute, and providers throttle or block busy accounts. TMDB isn't held to that gap, and what's found is
saved 50 at a time, since every write wakes each watcher of the table. Each title stores when TMDB
last answered (`tmdbAnsweredAt`), a match or not; a refresh carries it across like every other looked-up detail, and a title TMDB couldn't
be reached about keeps its old date, so it's asked again next time rather than in six months. TMDB only
fills what the provider left empty, the second time as the first. Opening a series asks at once when
its details are missing or that old, so a series the pass hasn't reached still fills in. In a build
without a key nothing is asked, and nothing TMDB filled in is cleared or aged out.

The same details request carries up to three Title Logos in the language in use (#659): their paths
are stored on the row (`titleLogos`), and a refresh keeps them, but nothing downloads them here. The first
time a Hero shows the title, `CoilTitleLogos` looks at each through Coil and remembers which is light
(`titleLogo`), so only titles someone looks at cost a logo download, not a whole catalogue on a 1 GB Stick.
After launch work, `TitleLogosAhead` makes the same choice for a capped set of titles likely to be opened
(Continue Watching, recently played, Favourites, the first cards of Home's and For you's rows), one at a
time and onto the disk cache only, asking TMDB at once about any in the set the pass hasn't reached (#795).
A card taking the Highlight, and the player, then promote the chosen logo from the disk into memory
(`TitleLogos.promote`, never from the network), so the Hero that opens next finds it ready.
New logos from TMDB drop that choice. Logos got ready are kept in memory, at most 6 MB of them
(`TitleLogoMemory`), beside Coil's own memory cache: on a 1 GB Stick backdrops pushed them out of that one
between two visits to a title, and the Hero only shows a logo already in memory. Both are emptied once
Settee is out of sight. When the language in use changes (`TitleLogoLanguage`, checked as
each screen opens), every title's logos and choice are cleared and the titles TMDB matched are dated the
epoch, so the pass asks again in the new language without losing what TMDB filled in.

The key is Settee's, set at build time like OpenSubtitles' (`TMDB_API_KEY`, from the release secret or
`local.properties`, into `BuildConfig`), and `ServiceLocator` hands it to the catalogue's `TmdbClient`.
Viewers never enter one. It can't be hidden in an APK and needn't be, since TMDB rate-limits by IP
address. It may be TMDB's v3 API
Key or its v4 Read Access Token; `TmdbClient` sends whichever it is the way TMDB wants, from one place.

### Trending is fetched daily and matched when shown

Trending (`data/repo/Trending`) is TMDB's weekly trending films and TV, its top 100 of each (five pages),
kept as ids in TMDB's order with when they were fetched, in the app's preferences rather than a table, so
no migration, and per device, never synced. Opening Home, Movies or Shows asks again once the saved list is a
day old, and a list replaces the saved one only once all of it has come, so offline the last stays.
While Home's rows are kept (a Stick left on Home), `Trending.keepFresh` sleeps in a delay until a list
next falls due, or an hour after one that didn't come, rather than a WorkManager job: the lists matter
only while shown, and a delay the Stick slept through is caught up by the next opening. The
ids are matched to the catalogue each time the list, the Parental Lock or the titles' grouping changes
(not on the table's every write: the details pass writes for hours), through `picksWithTmdbIds`, so at
most 100 bound variables: one cover per title, locked categories left out, at most 20, no row under 5.
Home, Movies and Shows hold a Trending row's place while it's matched whenever the saved list has 5 ids or more, a
look that costs nothing; a list whose titles the Providers lack drops its place once matched. A stored
Home arrangement written before the Trending rows gains them just above Because you watched
(`HomeArrangement.decode`), not at the end, where a Profile that arranged Home would never see them.

## Home opens without catalogue-sized work

What Home, Movies and Shows draw first is read from Room, with no network call before it, and
nothing on that path reads a whole catalogue table (#582):

- `TitleIndex` groups films and shows into titles in memory (ADR 0007). It starts when the first
  screen opens (`OpenTvApp.onFirstOpen` calls `start()`), so it's done while the viewer picks a
  Profile. It doesn't start when it's made: a sync with nobody looking makes it too, and grouping
  a whole catalogue then takes memory from that sync on a 1 GB Stick.
- Grouping waits for writes to settle, but never more than a few seconds into a stream of them:
  a film-details lookup writes batches for minutes, and a plain debounce held the first grouping
  until it stopped. After each grouping the next waits out a gap (`regroupGapMillis`, #588), so
  steady writes regroup now and then. Lists that show each title once stop waiting for the first
  grouping after 3 s and show every row until it comes.
- Continue Watching looks up every card's title at once, so an ungrouped index costs one wait,
  not one per card.
- Played episodes are joined to their positions by the id read out of `mediaKey` (`ep:<id>`),
  which finds each episode by its primary key. Building `'ep:' || id` per episode read the whole
  table.

Even so, a cold start on a Stick takes seconds to build Home's rows, most of it the process
starting. So each Profile's last finished Home is kept (`HomeSnapshots`, #595) and drawn with the
quick checks' first answer: each row still on its way shows the saved cards in place of its
skeleton, and the fresh row replaces them when it comes. The saved Live Preview is a still tile and
the saved Because you watched stands in until theirs come. A Profile's first Home since Settee
started draws all of it. Every later return (a player, the background, any other screen) draws it
too, from a copy kept in memory, but leaves out Continue Watching, Because you watched and the Live
Preview, which wait for their fresh value: a player has probably just changed them, and drawn old
they'd put the Highlight on a card about to move (#192, #762). One rule for every return, with no
flag for whether a player closed.

- A file per Profile in app storage, not a table: nothing queries it, it would need a migration
  whenever its shape changed, and sync never sees it. It keeps only what cards draw and their row
  ids, never a stream URL (ADR 0004); anything that plays reads the row again by id, which a
  refresh keeps.
- Saved only once every row has come and Home has stayed put for 2 s, never while rows are still
  loading. Passed over after a week, under another schema version or file format; the copy in
  memory too. Removing a Profile forgets its file and copy and removing a provider forgets them all, since Room can give a new
  Profile or provider's rows the ids a saved card holds.
- The Highlight stays on its title when fresh rows replace saved ones because shelves follow the
  card's key (source and provider id), which saved cards share with fresh ones.

Movies and Shows keep their suggestion rows (Recommended and the genre rows) the same way
(`VodFeedSnapshots`, #754), a file per Profile and kind under the same rules. A cold start's first
build of each kind draws them before reading the catalogue, less titles started (and shows
dismissed) since, then rebuilds behind them and saves the result. They're saved with the
`VodFeedsKey` they were built from: when it matches the key worked out now, nothing is rebuilt.
Each build logs how long it waited for the titles' grouping and then took to pick
(`adb logcat -s VodFeeds:I`).

## SQLite's bound-variable limit is a real constraint here

Two queries are written in a non-obvious way because of it, and both are marked in the code.

SQLite caps the number of bound variables in a statement — 999 on older Android versions,
32766 on newer. A real IPTV catalogue has thousands of channels and a large playlist has tens
of thousands. So neither of these works, despite being the natural thing to write:

- `DELETE FROM channels WHERE streamId NOT IN (:everyCurrentId)` — replaced by a sync-stamp
  comparison (`Channel.lastSeenMillis`), which has no limit.
- `SELECT * FROM programmes WHERE epgChannelId IN (:everyChannelId)` — replaced by a
  time-window query with grouping done in memory by the caller.

Both would pass every test written against a small synthetic dataset and fail on exactly the
providers where it matters most.

The `IN (:streamIds)` lookups that do exist (`ChannelDao.byStreamIds` and the batch form of
`hiddenChangesFor`) only ever see one chunk of a refresh, 500 ids at most, which
`replaceCatalogue` enforces itself rather than trusting its caller's batch size.

## Search matches a stored, folded form of each name

SQLite's `LIKE` ignores case for A–Z only, and Android's SQLite gives an app no way to add a function of
its own to fold with. So each channel, film and show stores a search form of its name beside it, and
Search matches that with a substring `LIKE … ESCAPE '\'`, the viewer's words folded the same way and
their `\`, `%` and `_` escaped. `data/parser/SearchForm` is the only place folding is defined:
accents removed (NFKD), case folded with the root locale (never the device's, so a Turkish `i`
folds as anywhere else, and `ß` becomes `ss`), curly quotes and dashes made plain.

- A channel's form holds its provider name and its tidied display name, apart by a line break that
  no folded search can contain, and its custom name is a second column, so a renamed channel is found
  by either name straight away.
- Every write of a name writes its form: the DAOs' `insertAll`, `updateAll` and `upsertAll` make
  them from the row's names, and the catalogue merge makes them before comparing with what's stored,
  so a row a refresh left as it was isn't rewritten. Write through those, not the raw `…Rows` methods.
- Full-text search was rejected: it matches words from their start, not anywhere in a name, which
  would change what Search finds. No index either: a substring `LIKE` can't use one.
- The migration that added the columns (22 → 23) fills them with the live `SearchForm`. Changing how
  `SearchForm` folds leaves stored forms on the old folding until each row is written again, so
  a change to it needs a migration that refills them.

## Playback

`PlayerController` owns exactly one `ExoPlayer` for the lifetime of the screen and only ever
swaps its media item.

The naive implementation of "change channel" releases the player and builds a new one. On a
low-end box that is slow enough that a user holding channel-up queues several constructions and
teardowns, and the codec ends up in a state where nothing plays until the app is force-stopped.
That is the entire mechanism behind "changing channels too quickly causes streams to fail", and
it is self-inflicted.

So: requests are debounced (350 ms), an in-flight switch is cancelled the moment a newer one
arrives, and the player is `stop()`ed rather than released. Holding channel-up costs one actual
tune — the one you stopped on.

That only holds if the screen asks for the wait. The live player's `LiveTuner` (#451) moves to
each Channel a zap or a typed number reaches straight away, so the banner names it, but passes
`debounce = true`; picks from the channel list, a Quality and the first play pass `false`. Zaps
and picks run one at a time, each moving from where the last got to: launched side by side the
zaps all read the channel still playing, and a held key lost steps. Only a Channel that lands
(picked, or still there when the wait is over) becomes the last channel, "Last channel" in the
channel list, and a candidate for the watch history; the ones passed on the way never do.

### Behind another app

Fire TV Sticks mostly can't do picture-in-picture, so pressing Home mid-programme leaves the
player behind the next app. Left alone it carries on there: its sound over the other app's (the
full-screen players ask for audio focus; a muted preview never does, or it would pause the
viewer's music), and live TV holding the provider's connection that a single-connection account
needs for another TV. `WhenBehindAnotherApp` acts when the activity stops outside
picture-in-picture, by setting `PlayerController.behindAnotherApp`: a film or episode pauses and
saves its resume point, and stays paused on the way back; live TV stops rather than pausing so
the connection closes, and tunes the channel in again on return. The hold lives in `PlayerController`, not the
screens, because every way a stream starts goes through `play()`: an automatic restart, a step
down, a zap finishing or a link arriving after Home was pressed would otherwise start the sound
again behind the other app. Neither releases the player. It collects the lifecycle rather than
reading it in composition, because Compose draws no frames while the activity is stopped.

### Sound no decoder here can play goes through FFmpeg

A Fire TV Stick into a stereo screen has no decoder for AC-3, E-AC-3, DTS or TrueHD, and can't pass them
through, so torrents, web releases and plenty of IPTV channels played in silence (#685). The full-screen
players' `SetteeRenderersFactory` adds Media3's `FfmpegAudioRenderer` (Jellyfin's build, LGPL;
`assets/licences/FFMPEG.md`) after the device's own audio renderer, never before it
(`EXTENSION_RENDERER_MODE_PREFER`): ExoPlayer gives each track to the renderer that handles it best, the
first on a tie, so AC-3 still passes through to a TV that takes it, with its surround, and a box with its
own Dolby decoder still uses that. The muted Live Preview never gets it.

FFmpeg's sound has its own sink, which mixes it down to stereo with `Downmix`'s coefficients: dialogue kept
clear, the bass channel dropped, never louder than full scale. They're Settee's own because Media3's
`ChannelMixingMatrix.create(6, 2)` throws (still in 1.9.0), and Fire OS's own mixing of multichannel PCM
isn't something to rely on across boxes.

`SizeLimitedTrackSelector` then prefers, within the language the usual rules pick, a track the device plays
itself over one only FFmpeg can, even one with more channels: decoding in software costs a weak box's
processor, which playback needs for the picture. Language still comes first. Once FFmpeg can play a stream's
sound, it counts as supported, so `StreamGuard` no longer steps down or says there's no sound; both are left
for sound even FFmpeg can't decode. A Media3 bump has to wait for Jellyfin's matching release; if Jellyfin
ever stops publishing, building `decoder_ffmpeg` in CI is the fallback.

### Torrents play through the engine, not a local server

An add-on's torrent (#670, ADR 0014) reaches the player as an ordinary `MediaKey.AddonStream` whose
link is a magnet link, the file to play as its `so`, so it travels through routes, carry-on and the
error panel exactly as a web link does. `PlaybackSources` hands it on as a `Playable.Ready` carrying its
`TorrentRequest`, and refuses it while the Torrents switch is off. The film and episode player's
`PlayerController` starts the app's one `TorrentEngine` on it and routes `magnet:` to
`TorrentDataSource`, which reads byte ranges straight from the engine; each read raises the pieces under
the read position, so a seek fetches where it landed. The usual approach, a local HTTP server the player
fetches from, was rejected: any app on the box could reach it, and it's one more thing to run and stop.

The engine runs only while a torrent plays: the controller stops it, which deletes its pieces, when it
plays something else, stops or is released, but only if it started it, since the engine is the app's.
Turning Torrents off stops it too (`ServiceLocator.torrentEngine`), and leftovers from a crash go at the
next start (`OpenTvApp`). A torrent has no restarts by itself. The engine has its own limit on finding
people and its file list, and the player one of 3 minutes on it playing (`StartUpWatch`), which stops it; its failures (`TorrentFailedException`) have their
own sentences, Pick another stream and, but on a device that can't run it, Try again.

A film that fits in the free space is kept whole, and the rest of it is fetched after the window. Of a bigger one, only a window around the viewer is, and
the parts farthest from it are deleted once more is held than the window needs (ADR 0014); skipping back to one
fetches it again, and the player says so. The engine is `AnacrolixEngine`, over the Go code in `torrentlib/`,
whose rules on what to keep, delete and fetch first (`torrentlib/window`) are tested without a network.
A `.pr` build also logs its readings (`TorrentReadings.kt`, docs/PERFORMANCE.md).

### Retries are tuned for IPTV, not for CDNs

ExoPlayer's default policy gives up almost immediately on a 403 or a 5xx. That is right for a
CDN and wrong here: a provider under load returns 403, 429 or 503 for a few seconds and then
serves the stream perfectly. Users experience the default as "this channel doesn't work" when
it demonstrably works on the second attempt.

`PlayerController`'s `IptvLoadErrorPolicy` retries those, and reads that fail or drop (from a
provider, the NAS or a recording), with exponential backoff (500 ms doubling to 8 s, 5 attempts);
then the player restarts silently, up to two times. `401`, `404` and `410` are **not** retried —
those will not fix themselves.

Whether anything else is retried is left to ExoPlayer's own policy, which deliberately doesn't
retry a stream that won't parse, a cleartext refusal or running out of memory. Providers often
answer an expired account or a blocked channel with HTTP 200 and an HTML page, and backing that
off, then restarting, kept the spinner up for about 50 seconds before the error showed (#255).
ExoPlayer means not to retry a missing file either, but it looks for a `FileNotFoundException`, and
its own file and content sources wrap theirs in a `DataSourceException`, so a recording whose file
had gone spun through every backoff first. So `IptvLoadErrorPolicy` gives up on
`ERROR_CODE_IO_FILE_NOT_FOUND` itself, and `SmbDataSource` reports a NAS file that isn't there with
that code too (#475).

`PlaybackRecovery` decides the restarts: a stream that won't parse from the start isn't restarted
silently, but Retry stays on offer, as it does for running out of memory; one that played and then
broke is restarted, since that's more likely a bad segment than an HTML page. A format this device
can't decode gets neither, and nor does a finished recording whose file has gone, unless it's on a
USB drive, where plugging the drive back in brings it back, so Retry stays (#475). The limit of two
silent restarts stops only the restarts: Retry stays on offer after them, because the viewer may
have since stopped the stream on their other device, and it starts the count afresh with two more
silent restarts (#460).

A live stream can also simply end, with no error: a provider closes the TS connection cleanly when
another device on the account connects or a session runs out, and an HLS playlist gains
`EXT-X-ENDLIST` when a channel goes off air. ExoPlayer reports that as finished, which is right for a
film and left live TV on its last frame with nothing to say why (#472). So a live stream that ends is
treated as a dropped connection: restarted silently, up to two times, then
`PlaybackErrors.Stopped.STREAM_ENDED` with Retry. Playing again in between doesn't clear that count,
as it does a failure's, because a playlist that ended replays its last few minutes and would restart
for ever. Endings more than ten minutes apart don't count together, so a panel cutting the session
off every so often is restarted every time. `RestartCounts` keeps both counts; only the controller's
own restarts keep counting, and anything a screen asks for, the same channel picked again included,
starts them afresh.

### Live HLS plays as far behind the edge as its playlist asks

Settee sets no live offset of its own (`PlayerController`). It used to set 10 s on every live item, and
on HLS that overrides the playlist's own `HOLD-BACK`, or, without one, three segments' worth (about 30 s
for an IPTV panel's 10 s segments). Playing 10 s behind the edge means no more than about 10 s can ever be
buffered, whatever `BufferPlan`'s maximum says. Panels often stop adding segments for a while and then
publish the backlog at once, so a 15 to 30 s pause at the provider stalled the picture for 5 to 19 s
(#129). With the playlist's offset the same pauses don't stall at all, at the cost of watching about 15 s
further behind live, including where going back to live after a pause lands. `LiveStallTest` plays a
mock provider that pauses, through the real controller. Live DASH follows its manifest's
`suggestedPresentationDelay` now too, or Media3's default when there's none, instead of the same 10 s.

Two things this doesn't change, both Media3's. After a stall the player stays behind by however long it
stalled: with no `HOLD-BACK` in the playlist, Media3 pins live playback to normal speed, so it never
catches up. And a playlist that hasn't changed for 3.5 target durations (35 s) is "stuck"
(`PlaylistStuckException`), which `PlaybackRecovery` restarts like any failure that came after playing.
Raw MPEG-TS streams never used the offset.

### Errors say what to do

`PlaybackErrors` turns playback failures into a sentence and a detail line, and `ErrorWording`
does the same for everything else. `ERROR_CODE_IO_BAD_HTTP_STATUS` tells a viewer nothing; "your
account may be in use on another device, so stop it there and try again" tells them what to try.

This matters more than it sounds. The alternative habit — hiding the error's kind because users
complained about seeing it — treats the symptom while the stream still fails, and removes the
only diagnostic the user had. So it isn't hidden, it moves: `ErrorMessage` draws the problem's code
(`ErrorCode`, such as `P12`), then the failure's kind, the HTTP status and the stream's format, in a
quiet line under the sentence. Sentence and line are built from
the failure's type, never an exception's message, which can carry a provider URL, login or MAC.

[`docs/ERRORS.md`](ERRORS.md) lists every failure, its stable code, its string and its detail line.

### Downloaded Subtitles are drawn by Settee, not side-loaded into ExoPlayer

A subtitle fetched from OpenSubtitles could go to ExoPlayer as a `SubtitleConfiguration` on the
media item. It doesn't, because of Timing: a side-loaded track's times are fixed when the item is
prepared, so every 0.1-second step would mean replacing the media item and buffering again, where
the viewer needs to watch the lines move as they adjust. Instead `DownloadedSubtitleCues` parses
the SRT once (with Media3's own `SubripParser`) and the film player draws the lines at the
player's position plus the offset, in a `SubtitleView` styled as the stream's own. Entries showing at
once in the same place are joined into one cue, since `SubtitleView` would draw separate ones over
each other. The stream is never touched, so picking a subtitle can't lose the position, and while one
shows the stream's text is switched off. In the subtitle list they're ordinary rows;
`chooseSubtitle` weighs them against the stream's tracks when a title starts, the stream's own track
winning in a language.

OpenSubtitles is Settee's one bundled key (`BuildConfig.OPENSUBTITLES_API_KEY`, from a repository
secret or `local.properties`, never committed): its terms ban apps that make viewers bring their
own. A build without one has no `ServiceLocator.openSubtitles`, and with it nothing that offers
OpenSubtitles. The files and their index live in `filesDir/subtitles` rather than Room: they never
sync, are files anyway, and a table would cost a migration for what one JSON index does.

### Up Next comes up at the credits, placed from the start

The Next Episode card comes up 3 seconds into an episode's credits (#517), from timings TheIntroDB
has (by TMDB id), or IntroDB (by IMDb id) when TheIntroDB hasn't timed the credits. `UpNextCue`
decides where; `NextEpisodeCountdown` counts 15 seconds from there.

The timings are used as the databases give them, not measured back from the stream's end, which was
the first plan. Measuring the household provider's copies showed they line up with the databases' at
the start and differ in length at the end (end cards, a missing ident), so measuring from the end
put the card out by the whole difference. Timings that can't fit the stream (starting after it ends,
in its first half, or more than 12 minutes before its end) are thrown away: a card in the middle of
a scene is worse than one 30 seconds before the end. IntroDB's scene-after-credits rule of thumb
(credits ending well before the stream) misfired on a measured episode, so only a database's own
marking of a scene after the credits holds the countdown, and only where its credits fit; TheIntroDB's
credits timed in two parts aren't taken as one, since it doesn't say what's between them. TheIntroDB
is never sent the stream's length: given it, it picked another cut and put one episode's credits 107
seconds early. A show's other episodes count towards its usual credits length only where their
credits fit the length the provider gave them, which keeps out another cut's timings.

The answers are kept in `episode_timings`, a cache that isn't synced, once they're settled: credits
timed or confirmed absent, or every database asked having answered. A database that couldn't be
reached is never kept as "nothing timed". Lookups run beside playback, so a slow or missing network
only leaves the card at 30 seconds before the end.

## Defensive parsing of Xtream responses

`XtreamApi` reads `JsonElement` by hand instead of deserialising into `@Serializable` data
classes, and every accessor returns null rather than throwing.

Xtream Codes is not a standard. Different panel builds return the same field as a number, a
quoted number, an empty string, `null`, or omit it. `stream_id` alone flips between `12345` and
`"12345"`. Strict deserialisation means one unusual field aborts the parse of the entire
catalogue, which the user experiences as "the app won't load my channels" with nothing to go on.

It is ugly. It is correct. Do not "clean it up" into typed models without a very large corpus
of real panel responses to test against.

The big lists (live channels, movies and series) never arrive whole. `XtreamApi` saves each reply
to a temp file as it downloads and hands it back as a `CatalogueList`, which reads one array
element at a time (`decodeToSequence`) and gives the caller 500 at a time. A large panel's list is
tens of megabytes, and holding it as a string, a JSON tree and the parsed rows at once ran a Fire
TV Stick's 128 MB heap out. Each list is saved in one transaction across its batches, and decoded
*before* that transaction opens. For live channels, cleaned too: `CatalogRepository` stages each cleaned
batch to a temp file (`StagedBatches`, one batch a line) and only once the whole reply has decoded
does `ChannelDao.replaceCatalogue` open the transaction, merge the staged batches in turn and delete
stale channels after the last. Decoding a 60,000-channel list inside the transaction held SQLite's
writer the whole time, and playback-position and guide writes queued behind it. A reply cut off
partway throws while staging, so nothing is saved, and the staged file is deleted on success and on
failure alike. Films and shows are still decoded inside their transaction: staging them the same
way was tried (#750) and measured slower on the Stick, 37.0 s against 44.6 s for the phase on a big
provider, with the guide and the time after a refresh no better for the writer being free sooner
(docs/PERFORMANCE.md).

Similarly, `syncXtream` treats VOD as optional: plenty of accounts are live-TV only, and a 404
on `get_vod_streams` must never cost the user their channel list.

## Every move to a new screen is made from the screen that asked

While the screen-change animation runs, the screen being left is still drawn and its card or button can
keep the highlight. So a second OK before it has gone used to open the page or player again: two copies
on the back stack, two streams starting for a moment, and Back landing on the copy (#499).

Every forward move from a screen's callbacks therefore goes through `FromScreen`
(`NavController.from(entry).open(route)`), which acts only while that entry is still on top, the same
`ifStillOn` rule that guards Back from the players. The entry is the one the screen's `composable` was
given; the main screen's is `Routes.MAIN`'s, since KeptShell draws it beside the `NavHost`. The options
panel ties its moves to the screen of the card that opened it (`LocalLifecycleOwner` there is that
entry), not to whichever is on top when it opens. Work that must happen only if the move does, such as
handing a title over to Details, goes in `open`'s `before`.

`launchSingleTop` was considered and left out: with the guard, a second press can't reach a player
already on top, and it would merge a reminder's live player into the one under it.
`PlayerNavigationTest` fails if a bare `navigate` appears in `MainActivity`, `SettingsRoutes` or
`ProviderRoutes`.

## Right-to-left: keys go by Start and End, drawing by Mirrored

Arabic and Persian lay the screen out right to left. Compose mirrors layouts, `padding(start = …)`
and `focusProperties { start / end }`, but not the remote's keys, `FocusDirection.Left`/`Right`,
`moveFocus`, or anything drawn or moved by hand.

- **Keys:** a handler reads Left and Right through `ui/design/LineKey.kt`: `key.alongLine(layoutDirection)`
  gives `LineKey.Start` or `End` (null for Up and Down), and `LineKey.focusDirection` turns one back
  into the physical `FocusDirection`. A plain `requestFocus()` enters a group at its leftmost child,
  the far end of a row in right-to-left, so a row is entered with `enterRow`, from its start. The one
  exception is the seek bar: a timeline runs left to right in every language, so Left is always back.
- **Drawing:** `ui/design/Mirrored.kt` turns "towards the end" and "from the start" into screen
  directions for a `translationX`, a clip, a gradient or a band drawn at an x: `towardsEnd`,
  `startEdge`, `startStripLeft`, `startToEndGradient`. Anything placed by a raw x in a `drawBehind` or `Canvas` goes
  through it, or it stays on the left in right-to-left.

## Dependency injection

`ServiceLocator` is a hand-rolled container. Hilt is the conventional choice and is
deliberately not used: it adds an annotation processor, a build-time graph and a class of error
message that is genuinely hard to read, in exchange for wiring about a dozen objects. For a
project hoping for drive-by contributions from people fixing their own bugs, "you can read the
whole graph in one file" is worth more than the ceremony.

## Testing

The parsers are pure functions over strings and streams, which makes them cheap to test
exhaustively — and they are where the bugs that ruin someone's evening actually live. Every
malformed case in `M3uParserTest` is something that should cost the user one channel, never the
whole playlist.

### Setting up a UI or view-model test: `TestGraph`

There is one way to set up a test that reaches the app's graph, screens or view models:
`app/src/test/java/app/opentv/TestGraph.kt` (ADR 0008). It builds the `ServiceLocator.Graph`, swaps
it in for the app's own for the length of the test, counts every piece of background work the
graph starts, and stops it all at the end. A test settles, then checks; it never waits a set time.

```kotlin
private val compose = createComposeRule()          // from junit4.v2; not a @Rule: TestGraph runs it, inside itself
@get:Rule val testGraph = TestGraph(compose)       // without a screen: TestGraph()
private val app = testGraph.app
private val graph = testGraph.graph                // what ServiceLocator.get returns during the test
private val db = graph.database                    // on disk with WAL, deleted at teardown
```

Its settings: `name` (its own settings file and database, for a test that changes settings, or one
of two devices), `http`, `clock`, `decoders`, `statements` (hears every SQL statement),
`openRecordingFile`, `captureReconnectMillis`, `swapIn = false` for a second graph, and
`virtualTime = true` for a test with no screen and no hold.

- **View models:** `testGraph.viewModel { FooViewModel(app, graph) }` (one per class per test, as a
  screen's store makes it) or `testGraph.track(vm)`. Never clear or stop them yourself.
- **Settling:** with a screen, any assertion or `compose.waitForIdle()`; without one,
  `testGraph.awaitIdle()`. Assert straight after: `compose.onAllNodes(m).onFirst().assertExists()`
  for "it appears", `assertCountEquals(0)` for "it's gone".
- **A view model's state:** `testGraph.firstWhenIdle(vm.state) { pred }`. Keep a
  `testGraph.launch { vm.state.collect {} }` first when the flow has to stay drawn across a clock
  move (`WhileSubscribed`, a debounce on `viewModelScope`). A test that calls a view model's suspending
  functions in turn runs them in `testGraph.runOnMain { }`.
- **Repository tests** (Room, no view model or screen) run in real time, `= testing { }`, or in
  virtual time with `TestGraph(virtualTime = true)`, its `database` (Room on the test dispatcher)
  and `testGraph.runTest { }`. Never `runTest` over a database on Room's own threads: its virtual
  clock skips ahead while a read is still out on one.
- **Clocks:** `testGraph.advanceBy(ms)` moves the main looper's clock between two settles (delays on
  `viewModelScope`). Compose's own delays (`LaunchedEffect`, `produceState`) move with
  `compose.mainClock.advanceTimeBy(ms)`; `waitForIdle` doesn't skip them. The graph's own timers
  under three seconds count as work and fire as soon as nothing else is running; longer ones are
  work resting, and don't hold a settle.
- **Loading states:** `testGraph.hold()` holds reads of the catalogue's rows (movies, series,
  episodes, channels) until `release()`; held reads don't count as busy, so the screen can be checked
  showing its skeleton. A read still held after ten seconds carries on and fails the test at
  teardown for the forgotten `release()`. A test's own wait on a graph thread (a fake server holding a request) parks
  on a `TestGraph.Held` instead of a latch, or every settle would wait for it.
- **Two graphs** (a panel and the app, two sync devices): give each a rule with an explicit `order`,
  lower is outer, and `compose.registerIdlingResource(other)` before showing a screen built on the
  one that isn't passed `compose`.

When a check runs before the work it's about, the work is on something the graph doesn't count:
usually production code on raw `Dispatchers.IO`/`Default` instead of the graph's
`dispatchers`. Dump the threads at that point (`Thread.getAllStackTraces()`): a frame on a
`DefaultDispatcher-worker` with no `TestGraph$Work.run` below it is the one to plumb. A request
hanging on a real socket on a graph thread keeps the graph busy for ever; hold it with a fake
instead. Teardown fails the test, not the next one, when work doesn't stop within ten seconds.

`detektTestWaits` (run by `tools/check/check.py quick` and the detekt check) fails a test that
uses `Thread.sleep`, Compose's `waitUntil` family, `ServiceLocator.get`, a manual main-looper idle or a
Compose rule from outside `junit4.v2`.
The few uses that genuinely can't move (ExoPlayer readiness in `TestPlayers`, `ManagerServerTest`'s
paced request and its "nothing is saved meanwhile" window, `TestGraph`'s internals; ADR 0008 says
why) are in `app/detekt-baseline.xml`; a new test gets no entry there.

Production code reached through the graph takes its `AppDispatchers` (a class's `dispatchers`
parameter, defaulting to `Dispatchers.IO` and `Default`), never the shared dispatchers by name, or
a settle can't see its work. A server's plain threads aren't counted: a test that sends it a request
does so on one of the graph's threads (`ProviderRoutesTest`), or waits for the server's state to
say it's arrived (`PairingServerTest`).

Things worth testing that are not yet covered, and would be very welcome contributions:

- `EpgRepository.sync` against a mid-stream failure, asserting the old guide survives
- `XtreamApi` against captured real-world panel responses (with credentials stripped)
