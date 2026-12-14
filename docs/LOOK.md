# Settee's look

What Settee looks like and how it behaves on a TV. Build tickets point here, so nobody has to dig through closed decision tickets, and the prototypes never merge. The reasons behind each decision are on the tickets linked at the end.

Designed for a Fire TV Stick at ten feet with a remote, on a 960 x 540 dp screen. Dark only. Phones and tablets are kept possible, but get no design of their own.

Anything that moves has to pass the performance budget in [Motion and cost](#motion-and-cost).

## Feel

Warm and calm: a comfortable room that stays out of the way. Live TV, the guide and Home are quiet, dense and quick. Movies, Shows and details pages are big on artwork and space. Calm describes the look, never the pace, so no transition ever makes the viewer wait to press the next button.

Never a sideloaded IPTV box, a stretched phone app or a storefront.

## Press limits

No design may exceed these on a Daily route.

| Route | Limit | Tier |
|---|---|---|
| Pick up the first Continue Watching card | 1 | Daily |
| Favourite show to playing | 3 plus moves along the row | Daily |
| Next episode | 0, it plays on its own | Daily |
| Channel list during live playback | 1, or 2 if the bar is showing | Occasional |
| Home to the Live tab | About 3 | Occasional |

A Live Preview adds one Down to the Home routes. It must always be obvious where the Highlight is, and watch status must show on the cards the viewer chooses from.

## Voice

A calm, capable friend, writing for the viewer as "you". Technical terms appear only in setup, with a plain line explaining them. British English, sentence case, short sentences and contractions. Exclamation marks only when really warranted, and no em dashes.

- **Terms:** "provider" for the service, "EPG source" for guide data in setup only, "Movies", and "Season" for part of a series.
- **Errors:** a friendly sentence saying what happened and what to do next, and whose end it's on when known. No apologies or jokes. A small, quiet line under it always starts with the problem's code (such as `P12`), then what kind of failure it was, the status and the format, and never a provider URL, username, password or MAC. An error that might be Settee's fault is reported (ADR 0010): with crash and error reports on it goes as it's shown, and the quiet line ends "· Sent to Settee"; with them off, Report is in the error's own row of buttons, never a row or a note of its own under it. Help ends the quiet line, right after the code it explains (`C2 · Connect  ⓘ Help`), never among the error's buttons, so they hold only what acts; it's quiet until the Highlight reaches it, and opens a Side Panel with the code's page as a QR code. Coming onto the error with the remote lands on its buttons, and Help is Up from them (on a live channel, where Up and Down change channel, Right from the last button). Where the error's own action is a full-width row, such as Try again in Settings, Help sits beside the row, Right from it. An error with no buttons gets no Help.
- **Empty states:** what will appear here, plus the one thing to do about it if there is one.
- **Wordplay:** one or two lines at most, on the welcome and setup screens only.
- **Settee itself:** no subject where the sentence works without one, then "Settee", and "we" only where it reads warmer. Never "I".

### Example wording

Check each against what the app can actually tell.

- **Welcome:** "Welcome to Settee. Let's get you settled in."
- **Add your provider:** "Settee plays the TV you already pay for. It doesn't supply channels, so start by adding your provider."
- **Privacy:** "Your provider details stay on this device. Settee has no accounts and no server of its own."
- **Home, empty:** "What you watch and favourite will show up here."
- **Recordings, empty:** "No recordings yet. Press Record while you're watching, or pick a programme in the guide."
- **Providers, empty:** "No providers yet. Add the service you already pay for to get started."
- **Category, empty:** "No channels in this category."
- **Can't connect:** "Can't reach your provider. Check this TV is online and the address is right." Phones say "this device".
- **Timed out:** "Your provider stopped responding. It may be busy, so try again in a moment."
- **Web page instead of video:** "Your provider sent a web page instead of video. The link may have expired, so try refreshing your provider in Settings."
- **Bad stream:** "This channel's video is damaged and won't play. That's at your provider's end, so try another channel."
- **Anything else:** "This didn't play. Try again, or pick something else."

## Identity

A settee that's also a TV: its back is the screen, with an old TV's aerials on top and a tiny, cute face on the screen. It always sits in its coral tile, in plum on coral, including on Settee's own dark background.

- **App icon:** the mark on coral, for rounded, round and square launchers. API 24-25 has no adaptive icons, so it needs a PNG fallback. On a Fire TV this is the tile people see: Fire TV Home draws a sideloaded app's icon on a grey tile and ignores its banner (checked on the Stick against TiviMate; Appstore apps such as Downloader get full tiles from Amazon's listing).
- **TV banner:** 320 x 180 on coral, the mark beside "Settee" in Young Serif. It must carry the name. It's a PNG, for the Android TV and Google TV launchers that show banners.
- **With the name on a dark screen:** the tile beside the name in cream.
- **Debug build:** the icon and banner carry a "DEBUG" badge, cream Alegreya Sans Bold on a plum pill with a coral gap around it, and the launcher calls it "Settee Debug", so it can't be mistaken for the release build installed beside it. The badge runs across the foot of the icon rather than in a corner: inside the adaptive icon's safe circle, a corner only has room for type too small to read on Fire TV Home. These live in the debug source set alone, so a release build's icon never changes.
- **Local release build:** a release build made without the release keystore, as on the owner's Mac, carries the same badge saying "RELEASE" and is called "Settee Release", so it can be told apart from both the real release and the debug build. Its pill is wider by as much as the word is longer, so its letters are the same size as DEBUG's. These live in `app/src/local`, which only that build uses.
- **Artwork:** `tools/launcher-art/mark.py` writes every copy of the mark from [the prototype's SVG](https://github.com/neutraltone/settee/blob/prototype/153-identity/prototype-screenshots/153-identity/settee-icon.svg), and "Settee" is drawn as shapes, not live text (`outline_wordmark.py`). Change the artwork there and run `tools/render-launcher-art.sh`.

## Tokens

Plain constants in `ui/design`.

### Colour

| Role | Value | Notes |
|---|---|---|
| Background | `#1A1416` | |
| Surface | `#281F22` | Text 14.2:1, quiet text 7.3:1 |
| Raised | `#362A2E` | Text 12.1:1, quiet text 6.3:1 |
| Rule | `#45373B` | Decoration only |
| Text | `#F8EFEA` | 16.0:1 on Background |
| Quiet text | `#BDABA8` | 8.3:1 on Background |
| Accent | `#FF8F6B` | 8.1:1 on Background |
| On accent | `#2A130B` | 7.9:1 on Accent |
| Recording | `#FF5A5F` | Only for capturing right now. 6.0:1 on Background, 4.5:1 on Raised |

Recording red means one thing: something is being captured now. A row in progress shows a red dot and the word "Recording", and the dot turns On accent while the row has the Highlight. Failures, series links and clashes are never red.

Watched episodes step back by colour, never alpha. On-video colours for the players are set with the player tickets.

### Type

| Role | Face | Size |
|---|---|---|
| Display | Young Serif | 54 sp |
| Hero | Young Serif | 32 sp |
| Screen title | Young Serif | 28 sp |
| Section | Young Serif | 18 sp |
| Synopsis | Alegreya Sans Medium | 18 sp |
| Title on a card or row | Alegreya Sans Bold | 16 to 17 sp |
| Body and labels | Alegreya Sans Medium | 16 sp |

- **Size floor:** 16 sp for all text, checked by a test on the type tokens.
- **Figures:** lining, with `fontFeatureSettings = "lnum, tnum"`, wherever a number appears.
- **Shipping the fonts:** the exact Google Fonts files, Young Serif 3.003 and Alegreya Sans 2.004, unmodified, not subset and never turned into code. Young Serif on upstream `master` has been redrawn much thinner, so pin 3.003. Ship Young Serif Regular and Alegreya Sans Medium and Bold.
- **Licences:** rely on the fonts being an aggregate alongside the app, not on the OFL being compatible with the GPL. Ship each upstream `OFL.txt` in the APK and the repo with its version, source commit and hash, and add a row on the About screen.
- **Other languages:** Young Serif doesn't cover Russian, Ukrainian, Bulgarian, Greek or Vietnamese, so titles in those locales, and titles written in those letters on any interface, use Alegreya Sans Bold. Arabic, Persian, Hindi, Thai, Chinese, Japanese and Korean stay on the system fallback.

### Shape and space

| Role | Value |
|---|---|
| Guide cells, sidebar rows | 2 dp corners |
| Episode thumbnails | 7 dp corners |
| Cards, episode rows, rail items | 10 dp corners |
| Buttons | Pill |
| Screen margin | 48 dp at the sides, 27 dp top and bottom |
| Gap between cards | 12 dp |
| Gap between rows | 14 dp |

### Motion

| Role | Value | Notes |
|---|---|---|
| Arrive | `CubicBezierEasing(0.23, 1, 0.32, 1)` | For something coming into view: fast at first, settling gently, so it's nearly in place by the time the eye gets there. Compose's own ease-out starts too slowly to feel like a response. |
| Slide in | `CubicBezierEasing(0.32, 0.72, 0, 1)` | For a panel sliding in from an edge by its own width: fast off the mark, settling gently. Not Arrive, which over a 400 dp panel covers a third of the width in the first frame and reads as a jump. |
| Panel slide | 200 ms | How long a Side Panel takes to come in. |

Anything that uses a curve still has to pass [Motion and cost](#motion-and-cost) on the Stick.

## Highlight

Two treatments, because they suit different surfaces.

- **Cards and the Live Preview:** a 4 dp coral ring with a 2 dp dark edge inside it, plus a lift. The dark edge keeps the ring visible on warm, white and printed artwork.
- **Lift:** 1.05, or 1.03 on Home's large first card. Anything bigger cuts the ring off at the row's edge. Leave room for it in the row's padding.
- **Glow:** one, 14 dp, on the highlighted item only.
- **A row picked up to move** (Settings → Display → Home rows): the card ring on a Raised fill, lifted 1.02, with ordinary text, so it never looks like a coral Highlight. A quiet line, "Up and down to move, select to place", shows while it's held.
- **Progress on a highlighted card:** inset 6 dp, inside the dark edge, with the text moved up clear of it.
- **Guide cells, sidebar rows, rail items, buttons and episode rows:** a solid coral fill with dark text.
- **Help:** an aside, never the screen's main action, so at rest it has no fill: a question-mark icon and "Help" in Quiet text. With the Highlight it's a coral button like any other. The one button that rests without a fill; its icon says it can be pressed. It sits next to what it explains: after an error's code, right after a form's title, or beside the row an error's action is. Its icon is 24 dp after the words before it (the pill's own room, then 6 dp), never pushed to the far end of a line. In Settings' rows and an error's Side Panel it's a row like the others.
- **The player's previous, play or pause and next:** bare icons with no fill, cream at rest, that turn coral with the Highlight. The one exception to the fill, so the transport reads as a group apart from the filled Subtitles and Audio buttons.
- **Text on artwork:** a gradient across the lower part of the card, dark early, so the first line of a two-line title has at least 0.75 of Background behind it.
- **Every fade follows its text, not the art.** Wherever text sits on artwork (cards, the Movies and Shows backdrop, a details page's hero), the fade under it is at least 0.7 of Background under its words and 0.9 under quiet text, enough for 4.5:1 on a white picture, and clears only past the text.

## Rail

Home, Live TV, Movies, Shows and Recordings, with Search at the top, and the Profile and Settings at the foot. Home is always where the app opens.

- **Closed:** icons only, 48 dp from the screen's edge with no panel behind them, on a 104 dp rail. The current tab stays marked.
- **Open:** when the rail has the Highlight, the panel appears with a label for every item, and pushes the content along. The icons stay where they were. It closes when the Highlight leaves.
- **Keys:** Left enters on the current tab, Right returns to the item left, OK on a tab moves the Highlight into it, and Back is unchanged.
- **Slides open and shut.** The panel slides while it draws, and the content beside it changes size only once, never on every frame. Animating the rail's width made the slide stutter on a Stick. Drawn this way, it ran at 8-12 ms a frame.
- **Already open when a screen appears with the Highlight on it,** however it got there. Only the viewer's own move into the rail slides it open.

## Home

From the top: Live Preview only when live TV was the Profile's last playback, Continue Watching, Because you watched, Recently added shows, Recently added movies, Favourite shows, Favourite movies, Favourite channels. No hero, and no Favourites item on the rail. Letting the viewer reorder the rows is for after 1.0 ([#212](https://github.com/neutraltone/settee/issues/212)).

- **Continue Watching:** landscape cards, 186 dp wide, with the first 300 dp wide when there's no Live Preview. Home opens on the first card, and on the first card of whatever row leads when Continue Watching has none. The picture is a frame from the title where the provider has one: the episode's own still, else the show's wide backdrop; a movie's wide backdrop, else its cover. The title keeps to one line, cut off at rest, and scrolls while the card has the Highlight. With the large first card, the row's cards hang from the top, right under its title: on a shared bottom edge the smaller cards sat under an empty band.
- **Because you watched <title>:** one row of portrait covers, like the film or show the Profile most recently finished: the newest film or episode it watched past 93%, an episode standing for its show. Films suggest films and shows suggest shows, chosen as More like this is (see Details), up to 20 and never the title it's based on. It changes only when the Profile finishes something else, and there's no row when it has finished nothing or nothing matches. Its covers and statuses are Recently Added's.
- **Recently Added:** two rows, shows then movies, each the 20 the providers added most recently, newest first. A title the provider never dated is left out. Release dates aren't used because providers fill them unreliably, and the rows aren't called New, so they can't be confused with a New Episode.
- **Covers:** Because you watched, Recently Added and Favourites use portrait covers, 118 dp wide, with the title on a dark fade at the foot of the art, and the title's Quality in the top corner when its name has one. On Because you watched and Recently Added, a quiet status says where the Profile is: `S4 E3` over `22 min left`, `22 min left`, `S4 E4` (Up Next), `New episode` or `Watched`, with a thin progress bar along the bottom edge for anything part-watched. An unstarted title shows only its name.
- **Favourites:** two rows, shows then movies, each the most recently favourited first. A Favourite shows only its title: where the Profile is with it is Continue Watching's job. A show opens its series page, and a movie its movie page.
- **Favourite channels:** their own row of 118 dp square tiles, the same width as the covers and square like Live TV's logos. The logo is fitted with a margin on a plain surface, with no text over it, since logos are busy and often white. The channel's name and what's on now sit underneath, and the second line is left out when the guide has nothing. Channels aren't mixed into Favourites, so they add no moves on the way to a favourite show.
- **Live Preview:** one selectable block, with one Down to the first Continue Watching card. It takes about 140 dp, which pushes the rows below further down the screen, so check this.
- **Provider banner:** above every row, only while an enabled provider's last refresh failed in a way only the viewer can put right (a login or account turned down, or a bad address). A Surface strip with Card corners and a 4 dp Accent edge on the left, Synopsis type, 18 dp side padding and 10 dp top and bottom, and one button, Open Providers, which opens Settings › Providers on that provider's row. One provider is named with the failure's sentence; several are counted. It never has the detail line or a dismiss: it goes when its cause does. It doesn't take Home's opening Highlight; Up from the first row reaches its button.
- **Moving between rows:** Up and Down always leave the row, and coming into a row land on the card the viewer was last on there, or on its first card if they haven't been there yet. It never goes by position, which took Down from the large first card to the second Favourite.

## Shows and Movies

A backdrop with the highlighted title's name, status and synopsis over it, then rows of portrait covers.

- **Opens:** on the first cover of the first row, which is where OK on the tab in the rail lands. There's no search bar, because Search is on the rail.
- **Backdrop:** changes once the Highlight has rested on a title for about 400 ms, not on each press, so moving quickly along a row doesn't load a backdrop for every title. Changing on each press cost a few frames on a Stick. Loading the new backdrop still costs something, and can land on the next press, so measure it again when it's built, including a press just after it changes.
- **Title Logo:** the highlighted title's Title Logo takes the place of its written name when there's a suitable one, changing together with the backdrop after the rest, and fading as the name does. Chosen as on Details (below). Whether it shows is decided as the new name starts to fade in, after the last one has faded out, not when the backdrop changes (#795); a logo not ready then leaves its written name there, and shows from the next time the Highlight rests on it.
- **Gradient:** moves with the text, and stays dark under the whole text column (a little over half the width), clearing only past it. Fading out from the art's edge left the synopsis's line ends at under 2:1.
- **Rows:** "For you" keeps the tab's rows. There's no Popular row, because the app has no popularity data.
- **Grids:** any other category opens its whole grid, with the same covers as the rows. A grid reads only what its cards show, not each title's full details, so a category of thousands opens quickly and stays light on a 1 GB Stick.
- **No blank covers while scrolling:** covers are fetched about four rows ahead in the direction the viewer is moving, so a normal pace of scrolling never shows a blank card. Holding Down as fast as the remote repeats may still outrun it.
- **One cover per title:** a film or show shows once however many Versions the provider lists, grouped by TMDB id (ADR 0007). The same goes for Home's rows, Search and a person's page.
- **Quality badge:** one per cover, top right, at least 16 sp. It says the best known Quality among the Versions this device can play: **4K**, **FHD** or **HD**, or **CAM** when only cam copies play. An untagged best says nothing, so there's no badge. When nothing plays here, as with a title whose only Versions are 4K on a Stick, it's the **4K** that can't, so the viewer sees why before opening it.
- **Measure** the largest category on a real provider on a Stick: frame times while scrolling, and memory. If it misses the budget, stop before merging and decide with the numbers whether to page from the database now or in a follow-up. Don't fall back to not animating.

## Categories Sidebar

On Live TV, Movies and Shows. Tucked away until Left from the leftmost item opens it on the current category, so it adds no press on the way to a card. It slides open and pushes the content (on the guide, it may slide over it instead: see Sliding), and Right closes it.

- **Rows:** each tab chooses its own pinned rows, then every provider's categories, each provider's in its own order, with no provider switch. Movies and Shows pin For you, which is the tab's rows. Live TV pins Favourites, then All channels. The sidebar opens on the first pinned row that shows everything (For you, All channels) when no category is picked. Categories hidden on this device are left out.
- **Always open:** the channel manager shows the sidebar open all the time, with Search for channels as its pinned row and the locked categories included, since Parental Lock doesn't hide them from managing.
- **Picking a category** leaves the Highlight on it. Right then moves into the content and closes the sidebar.
- **Sliding:** each tab has to pass the budget when it's built. Movies and Shows are built like Home, so a push should pass. The old guide couldn't: moving it cost about 25 ms a frame. The rebuilt guide pushes too, drawn as a layer while it moves, until it's measured on the Stick. If it misses the budget, the sidebar slides over the guide there instead of pushing it.
- **Size:** 214 dp, with solid coral rows when highlighted and the current category in coral otherwise. A name too long for one line is cut off at rest and scrolls on the highlighted row, so "UK | SKY SPORTS FOOTBALL HD" and "… UHD" can be told apart.
- **Find a category:** a text field at the top. Up from the first row reaches it, and Down returns to the list. Like every text box, the keyboard stays shut until OK. Typing a few letters narrows the list, and it shows how many of how many are showing, counting only categories the viewer can see.
- **To fix:** Right lands on the nearest row, not the one the viewer left.

## Side Panel

Every question, choice and notice opens in a Side Panel: down the right of the screen, 400 dp wide, solid Surface over what's there, with nothing dimmed behind it. Back closes it. There are no dialogs in the middle of the screen.

- **Slides in** from the right edge (the left in right-to-left languages) by its own width, in 200 ms on Slide in, never faded. The Highlight is on it from its first frame, so presses act during the slide, and new content in an open panel doesn't slide it again. The player's choice panels (Subtitles, Audio, Quality, Aspect ratio) do the same.
- **Closes at once.** Back takes it away in one frame, with no slide out, so nothing stands between Back and the screen under it.
- **On the Stick** it drops no frames: a Settings panel and Subtitles over live TV each drew about 12 frames in the 200 ms slide after the two that build the panel, one per refresh, and it looks smooth. Over live TV each frame often took about 22 ms to draw, which doesn't drop one (see [Motion and cost](#motion-and-cost)). If a later change makes it drop frames, the slide goes (the panel slide set to 0 ms), rather than getting slower. With the system's animations removed the panel just appears.
- **Choices** are the panel's rows. A list of options starts on its first row, or on the ticked one when it picks a setting.
- **Prompts** that need explaining have a title, then a short body paragraph, then their choices as rows.
- **Confirmations start on the safe choice,** such as Stay or Keep recording, and Back takes it too, so a stray OK changes nothing. Play from start (under Details) is the exception: it starts on Resume, but Back only closes it, since playing isn't what Back asked for.
- **Offers** start on what they offer, such as Turn on and pause or Allow.
- **Warnings** of something about to happen on its own, such as the screen switching to a recording, start on the way out, such as Keep watching. Back only closes them, and what was going to happen still does.
- **Long notes,** such as release notes, scroll inside the panel and never take the Highlight. It starts on the main choice, such as Got it or Update, where Up and Down scroll the notes. Once they reach their end, Down carries on to the other choices.
- **Progress** in a panel shows real progress only, as a percentage and a bar.
- **Errors** in a panel follow Voice: the sentence, then the quiet detail line, then the way on, such as Try again.
- **Send a report?** opens from an error's Report: a body saying what a report holds and that Always send turns crash and error reports on, then Send, Don't send and Always send. It starts on Send, as the crash question does, since the viewer just asked to report this one error. Back, like Don't send, sends nothing. Once it's sent, Report goes from the row, the Highlight goes back to the error's main action (Try again, or its first button), and the quiet line ends "· Sent to Settee".

## Details

A hero with a full backdrop, title, status, synopsis, Resume and Favourite.

- **The Hero from the first frame, when the opener had the title** (#766). Opened from a card (Home, the Movies and Shows tabs, Search, More like this on Movie Details, a person's page) or by Back from the film or episode player, Details draw the Hero at once from the title as the opener had it: backdrop (or the poster), title, meta line, and synopsis and credits if it had them. Where the buttons go, a blank pill stands for each button the page always has (a film's Play, Favourite and Mark watched; a show's Play and Favourite), each the size of its button as the row would fit it (see [Skeletons](#skeletons)); none of the pills takes the Highlight. The row lands without moving when its buttons are those ones: a film that resumes, has a Quality or Add-on sources button, or a show whose main button names an episode, widens or adds to it as it lands. Below the Hero, Movie Details show More like this as its placeholder row, and Series Details show nothing until their stored episodes are read. When the stored title differs, its text replaces the handed-over text in place. Details opened by id alone (from an item's options, or Android restoring the app) wait as below.
- **No Highlight until the buttons appear.** While Details' buttons are unknown, nothing can take the Highlight: the main button could still turn from Play into Resume under it. Back still leaves. When the buttons appear, the Highlight goes where it always does: the main button, or Favourite when nothing plays, or back where the viewer left from.
- **Drawn from what's stored, at once** (#757). Movie Details and Series Details never wait on the network: they draw from the title as stored, bare or filled in, and the provider and TMDB are asked in the background as they open. What they find redraws Details in place. Leaving doesn't cancel that request: it runs to the end and saves what it finds, so the next visit has it.
- **Title Logo** (#659): the title's own name drawn as artwork, from TMDB, in place of the written title, on Movie Details, Series Details and the Movies and Shows tabs' Hero, nowhere else. Series Details' compact title, shown while the Episode List has the Highlight, Home's cards, Continue Watching, Search and the players keep the written title.
  - **Which:** only a logo in the language in use, the app's or the device's when the app follows the device; none in another language, and none with no language, which is often a symbol with no name in it. TMDB's first three in that language are kept, in its order. The first time a Hero shows the title it uses the first that's light, so a light logo beats a dark one TMDB ranks higher, and remembers the choice on this device. "Light" means the average brightness of the logo's visible pixels is at least 40%: gold, orange and white lettering are light, black, navy and pure red aren't. With none light, the written title. SVG first; one that won't draw falls back to the PNG of the same logo, then to the written title.
  - **Size:** fitted, keeping its shape, inside the box the written title takes: as tall as its lines (two on Details, one on the tabs) and at most 480 dp wide, so a 6:1 wordmark and a 1.7:1 stacked logo take the same space. The room a written title leaves under its letters (the 7 sp between Hero type's size and its line height) stays clear under the logo too, so it doesn't sit tight against the line below.
  - **Never over text being read.** Whether the Hero shows the logo is decided once, when it first draws the title. A logo that isn't ready then, still to be chosen or loaded, leaves the written title for that visit and shows from the next. That includes Details drawn at once from a handed-over title, and the content taking over from them.
  - **Ready on the first visit, where it can be** (#795): the logos of the titles likely to be opened next (Continue Watching, the last played, Favourites and the first cards of Home's and For you's rows) are chosen ahead in the background, onto the disk only. A card taking the Highlight, or a title playing, loads its chosen logo from the disk into memory, so its Hero finds it ready. A title not chosen ahead costs nothing until its Hero chooses it, as before.
  - **Labelled** with the written title, for TalkBack and VoiceView. There's no setting. Builds without a TMDB Key, titles without a suitable logo and languages TMDB has none for show the written title. Changing the language in use clears the stored logos, and TMDB is asked for them again in the new one.
- **Late details never move the Highlight.** The synopsis, credits line and Cast may arrive after Details are up. The Hero's text is anchored at the bottom above the buttons, so it grows upwards, and on Movie Details the Cast row appears under the buttons. They appear in a single frame, with no rise.
- **The buttons arrive together, from stored data only:** on Movie Details the stored resume point and stored Versions, on Series Details the stored episodes, the main episode and the Versions. Two may come later, both after Play or Resume, so the button the Highlight starts on never moves: the Quality pill, which may appear or change as a bare film gains a TMDB id and its Versions regroup (ADR 0007), and Series Details' Cast button, once the cast arrives.
- **The backdrop cross-fades** from the cover standing in for it to the wide backdrop, over 250 ms on the Arrive curve, once the backdrop has loaded. The first picture pops in, and so does the backdrop with the system's animations removed. **Frame-timed on the Stick (2026-12-10, release build, #756):** in two runs, Back from the player to a bare film's Movie Details, the fade drew 19 and 20 frames over about 300 ms, each on its vsync apart from one missed vsync at the start of each (frames of 30 and 46 ms). Those land where the late synopsis and Cast row are laid out, inside the one layout-change frame [Motion and cost](#motion-and-cost) allows. The rest took 6-23 ms a frame. The owner watched it on the Stick and kept it. If it ever looks wrong, `BACKDROP_FADE_MILLIS` to 0 in `DetailHero.kt` makes the backdrop pop in, as it did before.

- **A film's page** is the same hero, with a credits line of the first three billed and the director, and More like this beneath it. The row's title and the tops of its covers show under the hero, saying there's more. Down reaches the row and scrolls the hero up; Up brings the whole hero back. While the row is being picked it shows as For you's placeholder row, and the hero leaves its room whether or not any films turn up, so nothing moves. The row is chosen as every More like this is (below).
- **More like this** comes from stored data only, so it never waits on the network to draw. It's picked once per visit, on both Details, and doesn't change while they're up: TMDB recommendations that arrive meanwhile are used next time. On Series Details, a More like this pill that had no suggestions at opening may appear late; it's last, so it moves nothing. In a build with a TMDB key, it's the library's titles TMDB recommends, which arrive with the title's details in the request already made, every six months: its own provider's first, then in TMDB's order. Genre matches fill the rest of the row after them, and are the whole row without a key, for a title with no TMDB id or none stored yet, or when TMDB recommends nothing the library has: its own provider's first, then those sharing the most genres, then by For you's score, where a rating of 9.5 or more counts as average and a recent addition gets a lift. A title with no genre gets others from its category. One cover per title, never the title itself.
- **A film's people:** beneath the buttons, a Cast row of pills, everyone billed. Beneath that, Director, Writer and Studio side by side as columns, each a heading over its names as pills, one under another; a column only when the film has someone for it. They come between the hero and More like this, so it's the Cast row's heading and the tops of its pills that show under the hero. Down from the buttons reaches the Cast row and brings it all into view; Down again reaches the columns, Left and Right move between them, and Down from a column's last name reaches More like this. OK on a name opens their page; a studio's page is its films. Only TMDB knows writers and studios, so a film has those columns only in a build with a TMDB key; without one, the director is the first name of the provider's field, which lists the whole directing crew.
- **Quality pill:** after Play on a film's page and a show's (for the whole show), and in the film and episode player's pills, labelled "Quality". It lists only Versions that differ in Quality, language, subtitles, sound or being a cam copy, as "4K", "HD · German", "HD · Italian subtitles", "CAM" or "Other"; identical copies are one entry. The one playing is ticked, and one this device can't play is greyed out and the Highlight passes over it. With fewer than two entries there's no pill. The word "Version" never appears on screen. Choosing in the player carries on from the same moment.
- **Mark watched:** on a film's page, after Favourite and before Add-on sources, which stays last: Mark watched, or Mark unwatched on a Watched film. OK marks it at once, with nothing asked. The page stays, the Highlight stays on the button as its label flips, the status changes, and Resume becomes Play.
- **A film's and a show's buttons** stay on one row, and no label is ever cut. Where they don't all fit (a longer language at a larger font size), the button with the Highlight keeps its whole label and all the others show their icon alone. All of them, not just the longest: dropping the longest labels took them from whichever words happened to be long in that language, which read as random. As the Highlight moves along the row, the button it lands on gets its label back, and a button shown as its icon alone is as tall as the others. A row of cut labels reads as squashed, and a label is only needed to say what OK will do. The player's pills (Pills, under Player) fit the same way.
- **Play from start:** holding OK on a film's Resume, Menu on it, or a long press by touch asks "Play from start?" in a Confirm panel, with Play from start above Resume and the Highlight on Resume. Back closes it without playing. OK on Resume still resumes at once. Not on Play, nor where Resume opens the add-on picker.
- **Another language:** Settee never switches language on its own. When only a Version in another language plays, Play asks in a Confirm panel first, and saying yes makes it that Profile's choice for the title.
- **Nothing plays here:** Play is off, and a quiet line under the buttons says "This TV can't play 4K". The Highlight starts on Favourite instead.
- **A show's cast:** a Cast button after Favourite opens a side panel listing everyone billed, and OK on a name opens their page. Not a row of pills as on a film's page: a row beneath the buttons would take the Down that reaches the episode in progress.
- **A person's page:** their name, then a grid of everything in the library with them in it, the same covers as a category's grid: films they're in or directed, then shows they're in, each best-rated first. The Highlight starts on the first cover, and OK opens that title's page. With nothing in the library, it says so.

- **Opens on Resume.** One Down reaches the episode in progress. The list opens already scrolled to that episode, so the Down moves the Highlight onto it without the list jumping.
- **Season pills:** a row under the hero. Up from the episodes reaches them, and Down from the buttons passes them. Moving the Highlight onto a pill selects that season at once, with no OK. The row scrolls sideways to keep the highlighted or selected pill in view, with a cut-off pill at the edge showing there are more, and follows when Down carries on into another season. Options on a pill marks the season watched or unwatched.
- **Specials:** Season 0 is labelled "Specials" and comes after the last season.
- **More like this on a show's page:** a pill after the last, Specials included, when the show has any suggestions. Moving the Highlight onto it selects it at once, as a season pill does, and the episode list's place shows them as a grid of the same portrait covers as a category's, shows only. Down reaches the grid's first cover, Up from its first row reaches the pill, and Back from anywhere in it moves the Highlight to the pill. OK on a cover opens that show's page. Options on the pill does nothing: there's nothing to mark watched. Under the last season's last episode, More like this's title and the tops of its first covers show faded out downwards, out of the Highlight's reach, as the next season's first episode shows under any other season's last, and Down from that episode selects More like this and reaches its first cover; without suggestions, it stops there. Down from the buttons still reaches the episode in progress. The pill is last, so having it or not moves nothing else.
- **One season:** a show with only one season has no pill row, and Up from its first episode reaches the buttons. With suggestions it has a pill row of its season and More like this.
- **Episodes:** a vertical list of one season at a time, with the thumbnail on the left, showing status. Going into the list moves the hero away in one step, leaving the title and the pills, and going back up past the pills returns it. Down from a season's last episode carries on to the next season's first, which shows under the last faded out downwards, out of the Highlight's reach, so the list says where Down goes; Up from a first episode never goes back a season, which is Up to the pills, Left, then Down.
- **Back** from anywhere in the episodes moves the Highlight to the selected season's pill. Back from the pills or the hero leaves the page.
- **Season, never "series"** for part of a show. That includes "2 seasons" on cards.
- **Artwork fades in** when it loads, rather than popping in, as long as that passes the budget.

## Player

Movies, episodes and live TV share one layout.

- **First press:** the title and one row: pause or play as a bare icon (coral with the Highlight), the seek bar, then Subtitles and Audio as filled icon buttons. On an episode, Previous episode and Next episode sit either side of pause: `|<  ▶  >|  seek bar  Subtitles  Audio`. A close button sits at the top right. The Highlight starts on the seek bar.
- **Along the row:** Left and Right move the Highlight from one to the next, the bar included, and stop at the ends. From the bar, Left reaches Next episode (or pause, on a film), then pause, then Previous episode; Right reaches Subtitles, then Audio. So Next episode is three presses from a bare picture: OK, Left, OK.
- **On the seek bar:** OK picks it up. The thumb grows in coral with the time in a bubble over it, and the rest of the row dims. Left and Right then move the thumb only, faster the longer they're held, and the picture stays put. OK puts it down and jumps there; Back puts it down where it started, and goes no further. Left alone for three seconds, it goes back as with Back. The Highlight stays on the bar each way. OK on the bar never pauses: that's OK on pause, or the remote's play/pause key.
- **Episode buttons:** an episode's first has no Previous, and its last no Next, rather than a button that does nothing. A series still loading when the episode starts gets its buttons the next time the controls open, never while they're up. Either button leaves the episode's progress as it was (not Watched, unlike Play now on Up Next), and the other episode starts at its resume point, or at the start if it's Watched. If the button the Highlight was on goes, as on reaching the last episode, the Highlight moves to pause. The remote's next and previous keys do the same with or without the controls showing.
- **Media keys:** rewind and fast-forward skip 15 seconds at once wherever the Highlight is, putting the bar down if it was picked up. Live TV's bar, when live pause can rewind, works the same way.
- **Down** from the bar moves the Highlight to Subtitles. The less-used buttons come up as pills whenever the Highlight leaves the bar for a button, and Down from any button reaches them. **Up** reaches close.
- **Pills:** on movies and episodes, Quality (where the Versions differ), Sleep timer, Mark as watched and Options. On live TV, Record, Quality, Aspect ratio, Sleep timer, Pop out (where the device has it) and Options. They stay one row, never wrapped, and no label is cut. Where they don't all fit (a longer language at a larger font size), the pill with the Highlight keeps its whole label and all the others show their icon alone, as a film's buttons do (Details); with the Highlight elsewhere on the controls, every pill is its icon. On a phone held upright even that has no room, so there the row scrolls instead, every label whole, and the Highlight brings each pill into view; no other row of pills scrolls. As the Highlight moves along the row, the pill it lands on gets its label back, and a pill shown as its icon alone is as tall as the others. The Options pill is there either way: it's what Menu opens, and on live TV it holds Favourite, which has no pill of its own, not a place for pills that didn't fit.
- **Subtitles and audio:** a panel on the right, with the current choice ticked.
- **Up Next:** a card in the bottom right with a still, the episode, a countdown, Play now and Watch credits. It comes up 3 seconds into the credits where TheIntroDB or IntroDB has timed them, or where the show's usual credits length puts them, or else 30 seconds before the end, and counts down 15 seconds from there (#517). A seek into the credits counts down all 15 seconds from where it lands, so the player never moves on before any of what the viewer chose to see; one into the last 15 seconds brings no card, and the episode plays out as it does after Watch credits. Back on the card does what Watch credits does. After Watch credits the episode plays to its end and then the Next Episode plays, since the viewer chose to see the credits, not to stop watching; with Play next automatically off the player closes at the end instead, since the viewer already turned the card down. With it off, a card still up when the episode ends offers Back in place of Watch credits, as there are no credits left to watch. Before a scene after the credits it comes up without a countdown, and the episode plays to its end before moving on. It comes up without a press, as Skip intro does, so it eases in rather than cutting into the picture: it fades in as it rises 24 dp into place, over 250 ms on the Arrive curve, once each time it appears and not again as the countdown ticks. The Highlight is on Play now from its first frame, so OK during the rise plays at once. It leaves in a single frame, however it goes. With the system's animations removed it just appears. It hasn't been frame-timed on the Stick yet. If any frame of the entrance misses, the entrance goes, rather than getting slower.
- **Skip intro:** while playback is inside an intro or recap timed by TheIntroDB or IntroDB, a **Skip intro** or **Skip recap** button sits in the bottom right, where Up Next goes, with the Highlight, so OK skips to the end of it (#518). A recap and an intro within 5 seconds of each other get one button, named in the order they play: **Skip recap and intro** or **Skip intro and recap**. It goes 10 seconds after it came up, or when the stretch ends, and Back puts it away for the rest of the stretch without leaving the episode; bringing up the controls inside the stretch brings it back at the right above the row, level with the title, and Up from anywhere on the row reaches it instead of close. It never skips by itself. The timings are used as the database gave them, and nothing is offered when they can't belong to the stream: ending past its end, starting in its second half, or with credits timed that don't fit it. It rises 16 dp into place over 250 ms on the Arrive curve, like Up Next. A menu or track panel open as it arrives keeps the Highlight.
- **Still watching:** centred over a dimmed picture, with Keep watching and Stop. The dim and the prompt fade up together over 300 ms on `SetteeMotion.Arrive`, once each time it's asked, with the Highlight already on Keep watching so OK works from the first frame; it goes at once. With the system's animations removed it just appears. It hasn't been frame-timed on the Stick yet. If any frame of the fade misses, the fade goes, rather than getting slower.

This focus design, the picked-up bar included, has never been tried with a remote, so try it first and change it if it doesn't work.

## Live TV

- **Changing channel:** a small card in the corner with the logo, channel, programme, how far through it is and a line for what's next. It can't take the Highlight, so the remote carries on as it would with the picture alone. A channel with no guide just loses those lines.
- **Channel list:** a solid left panel with the last channel pinned at the top, and rows with the logo, name and what's on. Moving through it never changes channel; OK does. Left opens it in one press while the controls are hidden. While they're up, Left belongs to them, so it's Back and then Left.
- **Guide:** ruled and square, with the times in a header above a strong rule and the day in its corner. The current programme is bold, and later ones are quiet. Left from the first column opens the Categories Sidebar, except when the guide has moved on from now: then Left goes back to now first, and the next Left opens it. A category picked there starts at its first channel and the day's start. It's Live TV's only layout.
- **Where OK on Live TV lands:** the channel last watched, or the first channel of the current category when there's none (All channels on a fresh start). While the channels load, nothing on the tab can take the Highlight, so it stays on Live TV in the rail and moves once, when they arrive. Any press before then wins.
- **Preview band:** above the guide, the highlighted channel playing muted (when Live Preview is on in settings) beside the highlighted programme's title, time and synopsis, or what's on now while the Highlight is on the channel. Nothing in it can take the Highlight: OK on a channel watches it, and OK on a programme opens Programme Details.
- **Days:** today runs from now to midnight, and each later day from midnight to midnight, so the days follow on. Right past a row's last programme moves to the next day, onto that row's first, and Left before a later day's first goes back a day, onto its last. A row with nothing on that day lands on its channel, and Right from there goes on a day. Left before now just moves to the channel. The guide goes up to six days ahead, and opens on today whenever Live TV does.
- **Nothing to show:** Favourites with none, or a category whose every channel is hidden, says so with a Choose a category button, which opens the sidebar. Without it there'd be nothing on the tab to take the Highlight, and no way to the sidebar.
- **Programme Details:** a panel on the right, in the same family as the player's subtitles panel. The programme's title, channel, time and synopsis sit at the top, with its actions beneath as rows: record or stop, watch from the start on catch-up, remind me or switch automatically, record the series, watch the channel. Record from and Quality (the chosen provider's) are rows showing the current choice, and OK swaps the panel for that choice with the current one ticked. There's no Cancel: Back closes it.
- **Channel manager:** the Categories Sidebar always open on the left, and the category's channels beside it. Each row has the logo, name, and Showing or Hidden, and OK switches between them. Favourite is in the row's options (hold Select), so each row has one target. There's no Done button: Back leaves.

Up and Down still zap while nothing is showing, and Right opens the Quality picker when the channel has more than one. Typing a channel number still works on remotes with number keys, but nothing on screen is designed around it: there's no on-screen number pad.

## Settings

Two panes: sections on the left, their settings beside them, so nothing has to be opened to see what's inside.

Sections are Providers, TV guide, Channels, Display and playback, Recording, Parental lock, Your devices, Add-ons, Manage on phone or laptop, Diagnostics, and About. There's no Light theme.

- **Moving between the panes:** highlighting a section shows its settings straight away, with no OK. Right or OK moves into the pane, and Left comes back to the sections. Back from the pane goes back to the sections, and Back from the sections leaves Settings. Settings opens on Providers, and coming back while the app runs returns to the section it was on.
- **Each pane** opens with its title and one hint line in the [Voice](#voice).
- **Only rows**, each with one target: a switch, a value, an action or an item in a list (`ListRow`, with `Switch`).
- **The one exception is a code block:** something to read off the TV and type or scan on another device, such as Manage on phone or laptop's QR code and address, or the code while sharing to another device. It sits at the top of the pane, the Highlight skips it, and rows follow below it.
- **Anything bigger than a row** opens as its own screen from a row, such as the channel manager, the font licences or Edit provider. Back returns to that row.
- **Picking a value:** OK opens a panel on the right with the current choice ticked and highlighted. Choosing closes it, and so does Back.
- **Typing text:** the row shows the current value, never a password or key, and OK opens an entry screen with the device's keyboard and a Save. Where the phone manager can set it too, the row says so.
- **Row options:** a row with more than one thing to do does the main one on OK. The rest are in its options, opened by holding Select or pressing Menu, in the same right-hand panel.
- **Removing** a provider, a Profile, a TV guide source or an add-on asks first, in that panel: "Yes, remove <name>" and "Keep it", with the Highlight starting on "Keep it". Back also keeps it.
- **A setting that belongs to the Profile** shows a quiet line under the value, such as "For Sam".
- **Diagnostics:** a "Save a report to your NAS" row first, then a row for each part of the report (Database, Storage, Memory, Opens, Errors, This device) with its gist as the note. OK on any part opens the full report, a screen of its own scrolled from its Done button, to photograph when there's no NAS. A part that couldn't be gathered shows its sentence and detail line, never an empty value.
- **Parental lock:** with a PIN set, the pane shows one row, "Enter your PIN", until it's entered, then the settings until the app closes. With no PIN, it shows the settings and a "Set a PIN" row. The PIN has its own number entry. The categories to lock are on a screen of their own, behind a "Locked categories" row that says how many are locked: a big provider has hundreds of them. That screen opens on the first category, and has Find a category at the top, which works as the [Categories Sidebar](#categories-sidebar)'s does.

Profiles, behind the Rail's Profile, is a screen of its own built from the same parts: a row per Profile and an "Add a profile" row. OK renames a Profile, and switching to it and removing it are in its options.

## Who's watching?

A row of cards, one per Profile, under the screen title, starting on whoever watched last.

- **Cards:** 160 dp square, each the Profile's initial in cream Display over a frame from the last film or episode they played (the episode's still, else the show's or film's wide backdrop), under an even 0.6 shade of Background. A Profile that hasn't played anything still in the catalogue shows the initial on Raised.
- **Never locked:** the frame never comes from a Parental-Locked category, even while the session is unlocked. This is what everyone in the room sees before anyone has said who they are.
- **Highlight:** the card treatment, ring, lift and glow, like any other card. The name sits under the card, outside the lift, so names stay in line, and turns coral with its card.

## Onboarding

One page: the welcome and the choice of provider together.

- **Set up from your phone comes first,** where the Highlight starts. The three ways of typing it on the TV sit under it.
- **The QR screen** keeps today's flow: the code, six digits, and an address for when the camera won't scan.
- **The page on the phone** isn't designed yet. Give it the same colours and type.

### Setting up

Once a provider is saved while none was saved before (a fresh install, or after every provider was deleted), on the TV or from the phone, a setup screen comes up instead of Home, and stays until the library is ready to browse. Adding another provider later from Settings works as it does today, in the background.

- **The screen:** the waiting TV (the mark in its tile once setup finishes), a line of wordplay ("Plumping the cushions."), a line saying what's happening now, and a progress bar beneath it. Nothing else.
- **The steps,** in order, each named only while it runs:
  1. "Adding your channels", which also proves the login works. It always runs.
  2. "Loading the TV guide", only when Live TV is switched on: the guide is only for live channels. If Live TV is switched on later, the guide arrives with the next refresh.
  3. "Fetching movies", only for a provider that has them (Xtream) and only when Movies is switched on.
  4. "Fetching shows", the same, for Shows.

  Today movies and shows wait until someone opens their tab, so setup fetches them up front. The guide comes before them because the one viewer the order reaches is the one who leaves for Live TV once the channels are in: everyone else waits for every step, so the order doesn't change when setup finishes.
- **A count once a step is done** replaces its line for a moment, where the app knows one: "1,204 channels added", "Guide found for 980 of your channels", "6,400 movies found", "1,100 shows found".
- **Film details aren't waited for.** Genres, cast and directors are looked up one film at a time, which takes far too long on a big library. They carry on in the background, as they do today, and the finished screen says so.
- **The bar covers the whole setup,** shared between the steps that apply to this provider, as long as each took on a Stick with a big provider: channels 15%, guide 61%, movies 16%, shows 8% (#224). Within a step it moves only on real progress, such as how far through a guide or a saved list it is; a step that can't tell fills its share when it finishes. It never goes backwards, and never shows full before setup is done.
- **Setup always shows it's working.** A provider's guide may give no size (the one measured didn't), so its share can't move. The line counts what each step has found so far ("Loading the TV guide: 41,200 programmes so far", "Fetching movies: 6,400 found so far"), and the bar's fill beats like a heart the whole time: a soft band runs from its leading edge back to the start, a strong beat then a softer one, then a rest. The beat says only that something is happening, never how far.
- **The steps run one after another,** never two at once: two big downloads compete for a Stick's 1 GB and its network, and the bar's shares would mean less.
- **Nothing to press while the channels load.** There's no Highlight, and OK, the arrows and Back do nothing; there's nothing to watch yet. The Home button still leaves, as Android always allows.
- **Watch live TV now** appears once the channels are in, unless Live TV is switched off, when there's no button and setup holds until it's finished, with the Highlight on it: by then live TV really works, while movies and shows don't yet. It and Back go to Live TV, with the guide and the movies and shows carrying on in the background and channels filling in their programmes as the guide arrives. A big provider's guide can take minutes on a Stick, so nobody is held there. No button promises more than is ready, so there's no way to Home before setup is done. Once someone leaves, they hear how it went the way adding a provider in the background tells them today, and nothing new.
- **If Settee is closed partway,** it doesn't come back to setup. With the channels in, it opens on Home, the guide arrives with the refresh at launch, and movies and shows when their tab is opened, as for any provider. Before the channels are in there's no provider yet, so it opens on the provider choice again.
- **If the login fails,** it goes back to the form with the error, as today.
- **If the guide or the movies fail,** setup still finishes. The finished screen says which part didn't load and that Settee will try again on the next refresh, worded as in [Voice](#voice). Movies and shows also load when their tab is first opened, as they do today, so a failed or skipped fetch, or Movies or Shows switched on later, still gets them.
- **Finished:** "You're all set." with a summary line ("1,204 channels, 6,400 movies and 1,100 shows. Film details will keep filling in while you watch."), and one button, **Take me to Settee**, with the Highlight on it. OK switches straight to Home, as every screen change does, with its first Highlight. Back does the same. When setup finishes with the screen up, "You're all set." rises 12 dp and fades in over 400 ms (`SetteeMotion.Arrive`), and the summary and any lines saying what didn't load follow 80 ms behind; it's drawn, not laid out. The button doesn't move or wait, and keeps the Highlight throughout: OK during the rise goes straight to Home. If the screen opens already finished, the text is simply there, and with the system's animations removed it appears at once. It hasn't been frame-timed on the Stick yet. If any frame of the rise misses, the rise goes, rather than getting slower.
- **The phone page** says "All done. Carry on on your TV." once the channels are in and the login is proven, so the viewer looks up at the setup screen. A failed login shows its error on the phone, as today.
- **Motion:** the bar's fill may slide between values if it passes [Motion and cost](#motion-and-cost) on the Stick; otherwise it jumps. The heartbeat is drawn, not laid out, so a beat redraws only the bar. On the Stick it looked smooth when watched through a whole Setup, but it hasn't been frame-timed; the simpler pulse it replaced was (5 ms median, worst frame 15.5 ms).

## Recordings

One list, with Coming up, Recorded and Series links as headings, and a heading with no rows hidden. Recordings have a channel logo but no artwork, so they're rows, not cards.

- **Coming up:** bookings and reminders together, soonest first. A reminder shows a bell instead of a logo, and says so if it will switch to its channel by itself. A booking says so when it overlaps another on the same provider, or when its storage may not have room for it, with roughly how long there's room for ("Room for about 40 minutes, so it may not fit"). Both notes are in the row's quiet colour: coral is only for what the remote can press.
- **Recorded:** a recording in progress first, then newest first. Failed ones stay here and say what went wrong. One that was cut short plays like any other, with its length and size, and says why it stopped under them, as a failed one does.
- **Series links:** A to Z.
- **Rows:** OK plays, watches live or retries. Everything else is in the options panel. Anything there that removes the row asks first, starting on "Keep it": Delete because it can't be undone, and cancelling a booking, a reminder or a series link because it's gone until it's set up again from the guide.

## Waiting

Row and grid screens, and Details' buttons, wait with **skeletons**; everything else waits with the **aerial TV**. Work in the background shows in the **corner**.

### Skeletons

Home, Movies, Shows and Live draw their own shape while their rows load, so the cards fill in where they'll be rather than the screen arriving all at once (#581). Details do the same for their buttons while their Hero is drawn from a handed-over title (#826).

- **The look:** a row's real title over blank cards in Surface with Card corners, each the size of the card it stands for (a cover, a Continue Watching card, the large first one, the Live Preview's picture, a guide row's channel cell and programmes), as many as reach the screen's edge. A row's skeleton is exactly as tall as the row, so nothing moves when it lands. A category still loading is a grid of blank covers, and the guide a column of blank channel cells beside blank programmes of a few lengths. Details' buttons still loading are blank pills in Surface, each the size of its button, fitted to the row's width as the real row fits its labels, so they shrink with a large font or a long translation as the buttons will.
- **From the first frame,** with no delay: the shape holds the real layout, so fast data reads as cards filling in, not a flash.
- **Which rows:** only those a quick check of the Profile's own small tables says will have cards (a film In Progress or an episode not marked Unwatched, any Favourites of that kind, live last played for the Live Preview), never the cards' own slow reads, so a skeleton row never disappears and moves the rows below it. Recently Added always has one. A row the Profile hid never does, and nor does Because you watched, which starts from the row it last had.
- **Live:** skeleton guide rows only when channels are on the device and the guide is still being built from them, as on every cold start. With no channels on the device (a first sync, a failed load, no provider) Live says why in words.
- **One slow pulse,** one layer over a skeleton's blank cards: its opacity eases between full and 65% and back every 1.8 s, about the aerial TV's beat. Never a shimmer across the cards: alive from the sofa, not a flashing light in a dark room. Like the aerial TV it keeps moving with the system's animations removed, the same essential-motion exception.
- **The opening card can take the Highlight:** the first card of whichever row leads the screen while it's a skeleton (on Home, the Live Preview, Continue Watching or whatever row comes first; For you's top row on Movies and Shows) and the first row of Live's guide. It stands outside the pulse, so the Highlight on it holds steady. OK does nothing on it, and nothing else in the skeleton can take the Highlight, so Right and Down find nothing; Back and the tabs work. When the real row arrives the Highlight is already in place, on its first card. When a skeleton with the Highlight goes without cards (Continue Watching coming back empty), the row now leading takes it, skeleton or cards; if the viewer had moved it off, it stays where they put it. Every other skeleton card is out of the Highlight's reach, but for the one below.
- **Coming back to a picked card:** on Home, when the row the viewer picked from is loading again, that row's first skeleton card holds the Highlight, wherever the row is, and the picked card takes it when the row lands. If the viewer moves off it first, the Highlight stays where they put it. If the row comes back empty or has gone, the next row down with cards takes it, or else the nearest above; with no cards anywhere yet, it waits on the skeleton now where the row stood.
- **Series Details opened for the first time,** with no episodes stored, follow the opening card's rule (#757). Play is in place from the first frame with the Highlight on it, and OK does nothing until the episodes arrive. The Episode List is a skeleton of blank episode rows under the one slow pulse. When the episodes land, Play plays the main episode with the Highlight already on it. If the fetch fails, the error with Try again takes the list's place, Play goes and the Highlight moves to Favourite; if it answers with no episodes, Details say so. The same goes for a show kept from an add-on, whose episodes come from TMDB.
- **Never the corner:** building a screen is what the skeleton shows. The corner is for background work only.

### The corner

What Settee is doing in the background, in the top-right corner of the main screen (#583).

- **What it says,** each only while it runs: "Refreshing your channels", "Refreshing movies and shows" and "Refreshing the TV guide", a Catalogue Refresh's steps, whatever started it; and "Syncing with your other devices" while the NAS sync runs as the app opens. Never a failure: those stay on Providers, Guide settings and the tabs' own messages. Never film details filling in, which can take hours on a big library and would never leave.
- **The look:** one line tall, quiet Mushroom Body words on Surface with Card corners, and the small aerial TV before them. The guide is the only work that knows how far through it is, so it alone shows a short bar after its words in place of the TV, filled from the download's real share, empty until the first share arrives. No percentage. Words and bar stay as they were while it fades out.
- **Where:** inside the screen margin, top right. Row titles start at the left, so it sits in the first row's title band, clear of the row's highlighted card and its ring. At the foot it covered the ring of a card in the last row, and as a line along the bottom it pushed every row up when work began. It's drawn over the screen, so nothing moves when it comes or goes, and the Highlight never reaches it. Never on Live TV: the programme details fill its top right, and Live's own messages say when the channels or guide are on their way, in their own words rather than the corner's.
- **When:** only once there has been work for a second, since most refreshes finish sooner and a line that blinks reads as a flicker. The second counts from when the work began, not from each step, so a refresh of quick steps still shows. It fades in over 250 ms on the Arrive curve and fades out as the work ends. Each step and job has its own line: when they overlap, the newest shows, and the older comes back once the newer ends.

### The aerial TV

The aerial TV: the TV from the mark, with its face on the screen and coral arcs rising from its aerials, fading as they spread. It's drawn in cream rather than in its tile, because the arcs need the dark screen behind them.

- **Full size,** about 48-64 dp, centred with what's loading named under it: the players while they buffer, live and on demand, phone pairing's two waits, and Setup while it works. Three arcs rise in turn over about 1.8 s, and the eyes blink about every 4 s.
- **Small size,** at text height, in the corner of the main screen, and at the end of a row whose thing is being fetched, such as an OpenSubtitles result downloading: no face, thicker aerials, one arc. A row already done shows its icon there instead (Downloaded, for a subtitle already on the box).
- **On the Highlight,** at the end of a highlighted row, it's drawn all in plum, as the row's text is: coral arcs would vanish into the coral and leave a TV that looks stuck.
- **Always animated,** even when the system's animations are removed. It and the skeletons' pulse are the exceptions in Settee: the motion is the only sign that the app isn't frozen, and WCAG counts a loading indicator as essential motion.
- **Drawn, not laid out:** a frame redraws only the indicator, so it stays within the budget below.
- **Details before their stored row is read** show only the background, with no words: the read usually takes a frame or two. If it ever takes over 500 ms, the full-size aerial TV appears. When the opener handed the title over, the Hero shows instead, and only the buttons wait, as skeleton pills ([Details](#details)).
- **Nothing at app start.** The wait before Profiles have loaded shows only the background: it's usually a frame or two, and anything drawn there would flicker. From then on, the screens' skeletons show the wait.
- **A bar only for real progress.** When the work knows how far through it is, it shows the percentage and a bar instead of the TV. A bar never stands in for a spinner. Setup is the one screen with both: its bar measures the whole setup, but a step can sit still for a long time (a big guide), and the TV shows it hasn't stuck.
- **The still parts come from the mark:** `tools/launcher-art/mark.py` writes them as drawables, and only the arcs and eyes are drawn in code, in the mark's coordinates.

## Motion and cost

Set from measurements on a Fire TV Stick (`AFTSS`) in [#156](https://github.com/neutraltone/settee/issues/156). The Stick is the device the budget is set on. Slower Android TV boxes aren't a target.

- **While anything moves,** no frame is dropped: a new frame reaches the screen at every refresh, so 60 fps, on a release build.
- **The first two frames after a press** may each take up to 50 ms: that's where the app reacts, such as the Highlight moving or a panel's labels appearing.
- **One frame where the layout changes size** may also take up to 50 ms, such as the content resizing once at the end of the rail's slide.
- **How to measure a movement:** read it frame by frame with `dumpsys gfxinfo <package> framestats`, one movement at a time, from the press until the last frame. Leave out the first two frames and the one resize frame. The rest must each start one refresh (16.7 ms) after the one before, by `IntendedVsync`: a gap of two or more refreshes is a dropped frame. How long a frame takes from `IntendedVsync` to `FrameCompleted` isn't the test. Android draws one frame while finishing the last, so a frame can take over 16.7 ms and still reach the screen on time. Count the frames too: a 200 ms movement should have about 12. The app-wide summary in [PERFORMANCE.md](PERFORMANCE.md) mixes in press responses and idle frames, so it isn't the test either. The rail passes: its slide frames took 8-12 ms.
- **Then watch it on the Stick.** Numbers that pass but look wrong don't pass, and the owner watching it on the Stick settles a reading that's unclear. That's how the Side Panel slide passed ([#454](https://github.com/neutraltone/settee/issues/454)): over live TV, most openings drew every slide frame in about 22 ms, but there were still about 12 frames in its 200 ms, one per refresh, and it looked smooth.
- **A new screen's first frame** comes within 300 ms.
- **Anything that can't pass doesn't animate.** It goes straight to where it ends up. There's no slower animation as a middle ground.
- **No limit on how many things move at once.** The budget applies to the whole screen while they move.
- **Screen changes** switch at once, with no animation, because a fade can't pass on the Stick ([#194](https://github.com/neutraltone/settee/issues/194)). Building the new screen takes several slow frames: opening Settings took about 50, 210, 180, 95 and 90 ms before its frames settled at 5-7 ms, and Back to Home three frames of about 140, 235 and 110 ms. A 300 ms fade timed from the press was mostly over before the new screen was first drawn, so it looked like a cut anyway. One timed from when the screen was drawn would make the viewer wait about half a second before it began. The fade itself was cheap (5-7 ms a frame with Home drawn under Settings), so it could come back once screens build faster. Measured with the app still busy in the background after adding a provider, so idle numbers may be better. Navigation's old 700 ms default faded both screens at once and cost 21-45 ms a frame on the way back to Home.
- **Presses during a screen change go through.** They act on the new screen as soon as it takes the Highlight, and are never dropped.
- **Every screen draws a solid background,** so nothing behind it shows through. The one exception is where video plays (the players, the Live Preview): the picture sits behind the screen, so that area stays clear.
- **Never:** blur, alpha-dimmed shelves, more than one glow, or two screens drawn see-through at once.
- **Images:** decoded at tile size.
- **The gradient on every card** costs nothing measurable.

## Known risks

- **Printed titles:** real covers often carry their own title, which runs into ours. Nothing here fixes it yet, so try it with real artwork when `ArtCard` is built.
- **Rows at the edge:** rows run to the screen's edge. A highlighted card always stops inside the margin, so its ring and glow are never cut off, and the strip past the margin at the start fades into the background, so a card scrolled past beside the rail isn't a hard fragment. Partly hidden cards still show at the far edge, saying there's more.
- **Colour:** everything so far was judged on a monitor. Check colour and legibility on a real TV.
- **Back to Home from a player rebuilds Home:** the main screen now stays built under every other screen (`KeptShell`, #192), so Back from Settings, Profiles, Search or a title's page shows it as it was, rows and highlight included. Under a player it's still let go, on purpose: Home waits for rows that know what was just watched rather than highlight a card about to move. Rebuilding Home took about 345 ms on a Stick, over the 300 ms budget.
- **Setup's bar can't tell much yet:** no step reports how far through it is today, so without new reporting the bar moves in three jumps. Measure how long each step takes on a Stick with a big provider before sharing the bar out.

## What done means

Every screen ticket is done when:

- It's fully usable with a remote, with focus tests for the routes that have press limits.
- It has a screenshot of the screen with its first Highlight, plus any existing states.
- Its copy follows [Voice](#voice).
- Its old code is gone, along with its entries in the detekt baseline.
- It has been tried on a Stick before merging.

## Decisions and prototypes

| Decision | Prototype |
|---|---|
| [What Compose for TV gives over Material 3](https://github.com/neutraltone/settee/issues/85) | |
| [What Fire TV requires](https://github.com/neutraltone/settee/issues/86) | |
| [What the viewer relies on](https://github.com/neutraltone/settee/issues/87) | |
| [What Settee should feel like](https://github.com/neutraltone/settee/issues/88) | |
| [The visual direction](https://github.com/neutraltone/settee/issues/89) | [`prototype/89-directions`](https://github.com/neutraltone/settee/tree/prototype/89-directions) |
| [The left-hand navigation](https://github.com/neutraltone/settee/issues/90) | [`prototype/90-left-rail`](https://github.com/neutraltone/settee/tree/prototype/90-left-rail) |
| [How Settee talks](https://github.com/neutraltone/settee/issues/145) | |
| [How the design system is built](https://github.com/neutraltone/settee/issues/147) | |
| [The typefaces](https://github.com/neutraltone/settee/issues/150) | [`research/150-typefaces`](https://github.com/neutraltone/settee/tree/research/150-typefaces) |
| [The highlight and tokens](https://github.com/neutraltone/settee/issues/151) | [`prototype/151-highlight`](https://github.com/neutraltone/settee/tree/prototype/151-highlight) |
| [The remaining screens](https://github.com/neutraltone/settee/issues/152) | [`prototype/152-remaining`](https://github.com/neutraltone/settee/tree/prototype/152-remaining) |
| [The logo](https://github.com/neutraltone/settee/issues/153) | [`prototype/153-identity`](https://github.com/neutraltone/settee/tree/prototype/153-identity) |
| [How the build splits](https://github.com/neutraltone/settee/issues/155) | |
| [The performance budget](https://github.com/neutraltone/settee/issues/156) | [`prototype/90-left-rail`](https://github.com/neutraltone/settee/tree/prototype/90-left-rail) |
