# Privacy

Settee collects nothing about you. There is no analytics SDK and no telemetry. Settee has a
website, but the app never contacts it: scanning a QR code opens it on your phone. The only reports
Settee can ever send are crash and error reports, once you've turned them on, and an error report you
choose to send from an error's Report button: see [Crash reports](#crash-reports) below.

## What is stored, and where

Everything lives in a SQLite database in the app's private storage on your device:

- Your provider's address, username and password
- The channel, movie and series catalogue downloaded from your provider
- The guide (EPG)
- Your favourites, hidden channels and resume positions
- The addresses of the Stremio add-ons you've set up, which may hold a key of yours for a service the
  add-on uses, and the films and shows you've opened from them

None of it is uploaded anywhere. There is no account to create and no server to sync with.

## Who your device talks to

Your provider, at the address you entered. Channel logos and posters are fetched from whatever URLs
your provider puts in its catalogue, which are usually its own servers but may be third parties —
that is your provider's choice, not ours.

The others below. Some are asked only once you've set up a Stremio add-on, and those say so.

[TMDB](https://www.themoviedb.org), for the posters, synopses and cast your provider left out, and
the IMDb match that add-ons need. With no setup at all, after every catalogue refresh Settee asks
TMDB about every film and show in your catalogue, by title and year (or the TMDB id your provider
gave), and asks again whenever you open a title's page. These send the title being looked up and
Settee's own key. Once you've set up an add-on, Settee asks TMDB more:

- **What you type into Search**, as you type it, so Search can offer films and shows your provider
  doesn't carry. This is the one thing TMDB is sent that you wrote yourself.
- **A show's seasons and episodes** by its TMDB id, when you open a show you found that way.
- **A title by its IMDb id**, when a film or show you opened from an add-on on another of your devices
  arrives by sync, so this device can list it too. This happens with or without add-ons on this device.

None of it says who you are, though TMDB sees your device's IP address as any website does, and a
search shows TMDB what someone at that address looked for. A build made without Settee's key, such
as a fork, never asks TMDB.

**Your Stremio add-ons**, at the addresses you gave them, only once you've set one up. Opening a
film's or an episode's add-on streams, or playing one from Continue Watching or the Next Episode card,
asks every add-on that serves that kind of title for streams, by the title's IMDb id, and for an
episode its season and episode number too. So each add-on learns which titles you look up, from your
device's IP address. Settee also reads each add-on's manifest when you add it, and again later to
see what it serves. A stream you play comes from wherever the add-on's link points, not from Settee.

**People sharing a torrent**, only with Settings → Add-ons → Torrents on, and only once Settee can play
torrents. Playing one fetches it from other people sharing the same file. Settee passes none of it
on to them. Every one of them can see your device's IP address and which file it's
fetching. Settee turns Torrents off until you turn them on and asks you first.

[TheIntroDB](https://theintrodb.org) and [IntroDB](https://introdb.app), for when an episode's
credits start, so the Next Episode card comes up then rather than near the end. When an episode
starts, and again in the background for the episode after it, Settee asks TheIntroDB for that
episode by the show's TMDB id, season and episode number, and asks IntroDB the same by the show's
IMDb id only when TheIntroDB hasn't timed its credits. Unlike TMDB's lookups, these say which
episode you're watching: nothing else about you, though both see your device's IP address. What
they answer stays on your device, isn't synced, and is asked again only for an episode nobody had
timed, after a week. Turn off Settings → Display → Skip intros and credits and neither is asked.

[Sentry](https://sentry.io), for crash and error reports, only if you've turned them on, and for an
error report you choose to send from an error's Report button. See below.

## Crash reports

When Settee crashes or stops responding, it can send a report to Sentry so the bug can be found and
fixed. So can two errors Settee shows rather than crashing, because they usually mean a bug in Settee: a
provider's list that arrived whole but that Settee couldn't read, and Settee's own database failing to
open after an update. For the first, the report says where in Settee's code reading failed, never what
the provider sent. A list that arrives cut off is your provider's problem, and isn't reported.

Crash reports are **off until you turn them on**: on the last step of setting Settee up, in
Settings → Privacy, or by answering Send or Always send when Settee asks about a crash the next time
it opens. Until you answer, that crash is kept only on this device, with any web addresses and
MAC addresses in it already cut out, and Don't send deletes it. Say Don't send twice and it stops asking.
Turning reports on in Settings or during setup sends a crash that's being kept, as Always send would.
Settings → Privacy turns them off again at any time, and turning them off throws away any report still
waiting to go, and any crash being kept. A freeze or crash from while reports were off is never sent
later just because they're turned on, other than the one kept crash. The choice belongs to each
device: it isn't synced and doesn't depend on who's watching.

A report contains only:

- Settee's version
- the Android or Fire OS version
- the device model
- how much memory was free
- how much storage was free, and how much Settee's database takes, each to the nearest 100 MB
- whether the device's internet connection was going through a VPN: only yes, no or unknown, never
  which VPN app, server or address
- the screen that was open, by its name only (such as the guide, or a film's page), not which channel
  or title was on it
- a random id made when you first turn reports on, so ten crashes on one device can be told apart from
  one crash on ten devices
- the stack trace: which parts of Settee's own code were running, with any web addresses cut down to
  their path and anything shaped like a MAC address hidden
- an id for the exact build, the same in every copy of a release, so the stack trace can be matched
  to Settee's code

For a crash kept until you answer, the screen, the free memory and the versions are the ones from
when it happened, not from when the report is sent.

A report never contains your provider's address, username, password or MAC, the names of your
providers, profiles or channels, or what you were watching. Settee removes everything not on the list
above before a report leaves your device, rather than looking for things to take out, so nothing new
slips through. Sentry is set not to store your IP address, though like any website it sees it when the
report arrives. Problems with your provider, such as a stream that won't play, are reported only as
an error you were shown, with crash and error reports on or when you choose to send it, and never when
it's certainly not Settee's, such as a login it refuses (see [Error reports](#error-reports) below).

Only Settee's own release builds can send a report. A build made without Settee's Sentry key, such as
a fork or a developer's own build, never sends one, never asks, and never offers Report.

Reports are read by Settee's maintainer, and once a day by an automated check, an AI agent run by
the maintainer, that decides which crashes are worth looking into. A crash that keeps happening may
become an issue on Settee's public GitHub, written up from scratch to say what broke and where. A
report itself, or any part of one, is never posted.

### Settee's own services failing

With crash reports on, Settee also reports when one of the services it uses with its own key or
account turns down its request: OpenSubtitles, TMDB, IntroDB or TheIntroDB, or the check for a new
version on GitHub. That's a bug in Settee, such as a key that's been refused or a service that has
changed how it answers. A report contains only which service, what Settee was asking it to do (such
as signing in or searching), and the kind of failure (such as `http-403`, or a reply Settee couldn't
read), with the version and device details listed above. It never contains anything Settee sent or
the service answered: not what was searched for, not which film or episode, not your OpenSubtitles
username or password. Your internet being down, a service that's busy or briefly unavailable, a
service's own daily limit, your OpenSubtitles password being wrong and your OpenSubtitles sign-in
having expired are never reported.

### Slow journeys

With crash reports on, Settee also times a few things it does: opening the app until Home has its
first row, opening Movies or Shows until the first row shows, refreshing your catalogue, starting
something playing until its first picture, and going Back from a film or episode until its page shows.
It sends a report only when Settee's own part took clearly longer than it normally does on a Fire TV
Stick, not counting time spent waiting for your provider or the internet (only the waiting each of
these did itself, so something else downloading or playing at the same time doesn't hide it), and at
most once for each of these each time Settee is opened. When things are fine, nothing is sent and
nothing about the timing is kept. A report contains only which of these it was, how long Settee's own
part took and how long was spent waiting on the network (each rounded to a tenth of a second), how
much memory was free, the screen it was on, and what kind of provider it was (Xtream, M3U, Stalker or
Stremio), with the version and device details listed above. A report about going Back from a film or
episode also says whether its page was already open underneath or opened new, which of Settee's
background jobs were running (a catalogue refresh, the guide, or looking up film details), and roughly
how long Settee had been open (to the nearest 10 seconds, then minute). If it was still waiting 3
seconds after you pressed Back, and again at 10, Settee notes what its database threads were doing at
that moment, and the report carries that. Opening the app does the same while you wait for Home: 6
seconds after Settee started, then at 20 and at 60. Each note says, for each thread, whether it was
waiting for the database, running a database query, waiting for work or doing something else, and
where in Settee's, Room's or SQLite's code it was, as the names of the classes and methods and the
line numbers, like the stack of a crash. Threads are named only by fixed labels (`main`, Room's
`arch_disk_io_0` and so on, or just `thread`), never by their own names. For each of Room's database
threads that was running a query or waiting to, it also carries the query that thread had started, as
the fixed text written into Settee (such as
`SELECT * FROM channels WHERE source = ? AND streamId = ?`), with a `?` where each value goes: never
the values themselves, so never a name, title, address or login from your provider. These notes are
only taken with crash reports on, and are only sent with a report about a slow one: if the page or
Home shows in time, or you go elsewhere first, they're thrown away unsent, and if it shows before the
first of them, none is taken. It never contains your provider's address, name or login, what was
playing, or which channel or title.

### Refreshes that didn't finish

While Settee refreshes your catalogue or guide, it keeps a small note on the device of each refresh
running and how far it has got. A refresh that finishes, fails or is stopped deletes its note. If
Settee is closed before one ends (Fire OS stopping it, or the device restarting), the note is still
there next time Settee opens. With crash reports on, Settee then sends one report about it, and
deletes the note either way. With them off, the note is deleted and nothing is sent. A report
contains only:

- what started each refresh (such as the regular refresh, Refresh now, or opening Movies)
- the step it had reached (channels, movies and shows, the guide, matching it to channels, or series
  recordings)
- roughly how long it had run, and how long ago it started
- the least free memory while it ran, and whether Android said memory was low
- how many times Android asked Settee to free memory, by how urgently
- whether the device itself had restarted since
- roughly how big the refresh was: channels (to the nearest 1,000), guide entries (to the nearest
  10,000), what Settee downloaded meanwhile (to the nearest 10 MB) and how long the guide took
- the version and device details listed above

It never contains your provider's address, name or login, or any channel or title. A slow catalogue
refresh's report says how big it was in the same way. These count towards the 20 a day below.

### Error reports

Some errors that could be Settee's fault, such as films that won't load, a stream that won't play
or a sign-in that fails, are reported. **With crash and error reports on,** Settee sends the error as
it's shown, once (coming back to the same error on the same screen doesn't send it again while Settee
stays open), and the line of detail under it ends "Sent to Settee". **With them off,** the error offers
**Report**, which asks whether to send it: Send sends that one error and leaves reports off, Don't send
and Back send nothing, and Always send turns crash and error reports on and sends it. Once it's sent,
Report goes and the line of detail says "Sent to Settee". Errors that are certainly not Settee's, such
as no internet or a wrong password, are never reported either way, and a problem with your provider
that Settee doesn't show you as an error is never reported at all. A report
contains only what kind of error it was (the part of the line of detail after its code such as "P12",
not the sentence on screen), the line of detail under it (such as the kind of error, the HTTP status and the
stream's format, but not the code) with any web addresses and MAC addresses cut out, the screen it was on, what kind of provider it was (Xtream, M3U, Stalker or
Stremio), whether Settee sent it or you did, and the version and device details listed above, with the
random id only if crash reports have been turned on on this device. It never contains your
provider's address, name, username, password or MAC, the channel or title, or the stream's address.

Settee sends at most 20 reports a day from one device that aren't crashes or freezes: these four
kinds and the two errors Settee shows rather than crashing, all together, so one device having a bad
evening can't crowd out everyone else's. The count starts again each day (by UTC, not your midnight).
Past it, the rest of that day's are dropped, never kept to send later, and an error you send still
says "Sent to Settee". Crashes and freezes don't count towards that, and are never held back by it.

## Cleartext HTTP

The app allows plain HTTP (`usesCleartextTraffic="true"`). The overwhelming majority of IPTV
panels are HTTP-only; refusing them would make the app useless to most of the people it is for.

Be aware of what that means: **on an HTTP connection, your provider username and password are
sent unencrypted**, and anyone able to observe the network between you and your provider can
read them. This is a property of how these services are built, not of Settee. If your provider
offers an HTTPS endpoint, use it.

## Uninstalling

Removing the app removes the database and everything in it.

## Reporting a privacy problem

Open an issue. If it involves something you would rather not post publicly, say so in the issue
without the details and a maintainer will arrange somewhere better.
