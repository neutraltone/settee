# Changelog

Settee is based on OpenTV 0.11.8; everything before this is in [OpenTV's changelog](https://github.com/opentvproject/opentv/blob/v0.11.8/CHANGELOG.md).

## [1.12.2](https://github.com/neutraltone/settee/compare/v1.12.1...v1.12.2) (2026-12-17)


### Bug fixes

* **#844:** Settee opens without waiting a minute for old guide programmes to be cleared ([#847](https://github.com/neutraltone/settee/issues/847)) ([391410f](https://github.com/neutraltone/settee/commit/391410fa82ba862efa97c25e170a543330816049))

## [1.12.1](https://github.com/neutraltone/settee/compare/v1.12.0...v1.12.1) (2026-12-14)


### Bug fixes

* **#826:** while a film's or show's buttons load, blank pulsing pills stand where they'll be, instead of a little TV ([#842](https://github.com/neutraltone/settee/issues/842)) ([e51b70d](https://github.com/neutraltone/settee/commit/e51b70d9ba0849e8f7dad612928e35d52452971d))


### Performance

* **#819:** Favourites, the Live tab and catalogue refresh stop reading the whole catalogue every time it changes ([#821](https://github.com/neutraltone/settee/issues/821)) ([2fdbb54](https://github.com/neutraltone/settee/commit/2fdbb5448288a563269697ae03cb1edd227c7e4c))

## [1.12.0](https://github.com/neutraltone/settee/compare/v1.11.0...v1.12.0) (2026-12-14)


### Features

* **#681:** Settee works fully in your language, Arabic and Persian mirrored ([#812](https://github.com/neutraltone/settee/issues/812)) ([5cebf7c](https://github.com/neutraltone/settee/commit/5cebf7ccfad21917449f4fecf22b86c682462228))


### Bug fixes

* **#817:** a refresh with a big TV guide finishes on the Fire TV Stick instead of starting again every ten minutes ([#818](https://github.com/neutraltone/settee/issues/818)) ([431d268](https://github.com/neutraltone/settee/commit/431d268ad432be5885814862b95ca1bada86e61c))


### Performance

* **#767:** a big Movies or Shows category shows its covers in a fraction of the time ([#813](https://github.com/neutraltone/settee/issues/813)) ([4659c09](https://github.com/neutraltone/settee/commit/4659c09be6b2876ae41f01094671e5c998d5a149))
* **#815:** back to a film or show's page doesn't wait while Settee searches every film and show for its matches ([#816](https://github.com/neutraltone/settee/issues/816)) ([7645f90](https://github.com/neutraltone/settee/commit/7645f90e0fd912e165d4bc214152806a2d160e7b))

## [1.11.0](https://github.com/neutraltone/settee/compare/v1.10.0...v1.11.0) (2026-12-12)


### Features

* **#527:** "Are you still watching?" waits for 5 episodes in a row, or 3 hours with nobody touching the remote ([#791](https://github.com/neutraltone/settee/issues/791)) ([380cc66](https://github.com/neutraltone/settee/commit/380cc66edb238fa34dd2a946b32e1406a98ee3b1))
* **#659:** Movies, Shows and Details show a title's own logo in place of its written title ([#792](https://github.com/neutraltone/settee/issues/792)) ([3cbbc6e](https://github.com/neutraltone/settee/commit/3cbbc6e88fb896ffec8065535a89440a4e1e9f2c))
* **#767:** a Movies or Shows category shows its covers after a few seconds at most, even while titles are still being grouped ([#794](https://github.com/neutraltone/settee/issues/794)) ([938b55f](https://github.com/neutraltone/settee/commit/938b55f2e7b980b2669aa69d831fe0316a82403c))
* **#795:** a title's logo shows the first time you open a show or movie you're watching, have starred or see on Home ([#801](https://github.com/neutraltone/settee/issues/801)) ([bb23e20](https://github.com/neutraltone/settee/commit/bb23e20a38fd4787794572a0fa004e692460e440))


### Bug fixes

* **#129:** live TV rides over a provider's short pauses instead of stopping to rebuffer ([#797](https://github.com/neutraltone/settee/issues/797)) ([d8ad563](https://github.com/neutraltone/settee/commit/d8ad563b47b00b5b50edc22aaf8c31cb52b4ec6f))
* **#369:** after guide matches change, Setup's guide-ready count no longer includes channels the guide stopped showing ([#784](https://github.com/neutraltone/settee/issues/784)) ([f70d53e](https://github.com/neutraltone/settee/commit/f70d53e6fcb29a087432bb8291373252c7503a3d))
* **#378:** after Try again on the phone pairing screen, the phone still carries on to the OpenSubtitles sign-in in Setup ([#790](https://github.com/neutraltone/settee/issues/790)) ([1927f9f](https://github.com/neutraltone/settee/commit/1927f9f6ea05f2b4165007daf395bb77ebb65aac))
* **#451:** holding Up or Down on the live picture tunes only the channel you stop at ([#785](https://github.com/neutraltone/settee/issues/785)) ([3b4a83f](https://github.com/neutraltone/settee/commit/3b4a83f6784ad2378f32214636fe83c7f9deee1a))
* **#476:** search says nothing matches only once it has looked, and keeps the last results meanwhile ([#778](https://github.com/neutraltone/settee/issues/778)) ([ca28b62](https://github.com/neutraltone/settee/commit/ca28b62ec943fc1983b8cfe53a2af5bd8c626c47))
* **#482:** with no provider, Home says so and offers Add a provider, as Live does ([#787](https://github.com/neutraltone/settee/issues/787)) ([c3d1bf1](https://github.com/neutraltone/settee/commit/c3d1bf169df679527b65cc32ff1e0c573debd769))
* **#499:** pressing OK twice quickly opens a page or player once, and one Back returns to where you were ([#793](https://github.com/neutraltone/settee/issues/793)) ([caa7fed](https://github.com/neutraltone/settee/commit/caa7fed3720e1c1c0a9b274521c8d2da89d8c071))
* **#501:** search finds names whatever their accents, case or quotes, and a % or _ typed means itself ([#779](https://github.com/neutraltone/settee/issues/779)) ([608373c](https://github.com/neutraltone/settee/commit/608373c3fc097d24e3966144f04af75febf80f7f))
* **#503:** after five wrong parental PINs, Settee makes you wait before trying again ([#776](https://github.com/neutraltone/settee/issues/776)) ([d06dc33](https://github.com/neutraltone/settee/commit/d06dc33e235e7e084bff4c2001d8eaa707c251f9))
* **#505:** guide times, panels on a sub-path, logins with stray spaces and MACs typed any way are read as meant ([#777](https://github.com/neutraltone/settee/issues/777)) ([7c91848](https://github.com/neutraltone/settee/commit/7c91848592f130ba5e56284fa3bec23bc3cf5384))
* **#684:** time spent on Who's watching? or the crash question no longer counts as a slow start ([#789](https://github.com/neutraltone/settee/issues/789)) ([decbbcf](https://github.com/neutraltone/settee/commit/decbbcf298ab2e5bd759f0edd7ed06ba043ea8cc))

## [1.10.0](https://github.com/neutraltone/settee/compare/v1.9.0...v1.10.0) (2026-12-10)


### Features

* **#739:** Home, Movies and Shows show what's trending this week ([#744](https://github.com/neutraltone/settee/issues/744)) ([49e89f6](https://github.com/neutraltone/settee/commit/49e89f65a928aca5d6019d1b25f7b48df06247b3))


### Bug fixes

* **#756:** back from a film or episode, its page is there straight away and fills in as the provider answers ([#775](https://github.com/neutraltone/settee/issues/775)) ([46e47ed](https://github.com/neutraltone/settee/commit/46e47ede577a44158af1e3b047d21356b291a2db))


### Performance

* **#506:** Shows' suggestions fill in without waiting for a big provider's films to be ranked ([#753](https://github.com/neutraltone/settee/issues/753)) ([7b79425](https://github.com/neutraltone/settee/commit/7b7942571540c92e4ded79364ed64e38dcf94575))
* **#675:** a big provider's catalogue and guide refresh sooner on the Fire TV Stick ([#752](https://github.com/neutraltone/settee/issues/752)) ([1bcabfe](https://github.com/neutraltone/settee/commit/1bcabfeebc737497b9a057bad16b9a5a521adfb6))
* **#754:** after a restart, Movies and Shows show their suggestions straight away ([#755](https://github.com/neutraltone/settee/issues/755)) ([c0dcdff](https://github.com/neutraltone/settee/commit/c0dcdffbac0638a0de6d37f686a116e39cf6348b))

## [1.9.0](https://github.com/neutraltone/settee/compare/v1.8.0...v1.9.0) (2026-12-06)


### Features

* **#283:** Help opens a page about what you're looking at, with a QR code for your phone ([#726](https://github.com/neutraltone/settee/issues/726)) ([6ea7545](https://github.com/neutraltone/settee/commit/6ea7545c8556d5b33079345767bb846fc1050563))
* **#306:** Settings › Add-ons has Help, with a guide to adding add-ons and what they can play ([#736](https://github.com/neutraltone/settee/issues/736)) ([7d368a0](https://github.com/neutraltone/settee/commit/7d368a05f383dd6c0392430151b61a5cdd10f592))
* **#710:** torrents bigger than the free space play ([#715](https://github.com/neutraltone/settee/issues/715)) ([6a8b4b5](https://github.com/neutraltone/settee/commit/6a8b4b521ebf37ce359ec8f737ec340c32b45ac6))
* **#725:** mark a movie watched or unwatched, or play it from the start, from its page ([#729](https://github.com/neutraltone/settee/issues/729)) ([da4a571](https://github.com/neutraltone/settee/commit/da4a571c7c1169034ce784cd74e0b241b0f62132))


### Bug fixes

* **#708:** a slow-loading film no longer says this TV couldn't show it, and a stalled torrent stops ([#709](https://github.com/neutraltone/settee/issues/709)) ([ff95517](https://github.com/neutraltone/settee/commit/ff95517d50173ff027a6ecd462e78072964e5c69))
* **#727:** Home no longer crashes when you come back while a row is still loading ([#728](https://github.com/neutraltone/settee/issues/728)) ([c6e757d](https://github.com/neutraltone/settee/commit/c6e757d2ee66025f9206e03daf7033cc1ce9975a))

## [1.8.0](https://github.com/neutraltone/settee/compare/v1.7.0...v1.8.0) (2026-12-02)


### Features

* **#665:** Stremio add-ons play episodes and find titles your provider doesn't have ([#674](https://github.com/neutraltone/settee/issues/674)) ([7a0a623](https://github.com/neutraltone/settee/commit/7a0a623e235bdefae45f661fcec59747fe965dc7))
* **#685:** films and channels with Dolby or DTS sound play with sound on a stereo TV ([#690](https://github.com/neutraltone/settee/issues/690)) ([5c2af4c](https://github.com/neutraltone/settee/commit/5c2af4ce8903d7426516d11a0f36aa44750a10d8))


### Bug fixes

* **#687:** a title that won't load because the provider can't find it says to try again later, not that it's gone ([#689](https://github.com/neutraltone/settee/issues/689)) ([13db4f7](https://github.com/neutraltone/settee/commit/13db4f7f684b8dc5460086728904f93b0c65bdeb))
* **#703:** two OpenSubtitles lines showing at once stack, instead of being drawn over each other ([#704](https://github.com/neutraltone/settee/issues/704)) ([018cecc](https://github.com/neutraltone/settee/commit/018ceccc126cfb60a2df9bd7b5267cc1f94c14f7))


### Performance

* **#693:** after a film, Movies, Shows and More like this fill in without the Stick stalling for seconds ([#697](https://github.com/neutraltone/settee/issues/697)) ([9c6513d](https://github.com/neutraltone/settee/commit/9c6513d66074ada9ee2a4065cb1b2e849cc34077))

## [1.7.0](https://github.com/neutraltone/settee/compare/v1.6.0...v1.7.0) (2026-11-25)


### Features

* **#454:** side panels slide in from the edge of the screen ([#653](https://github.com/neutraltone/settee/issues/653)) ([901b662](https://github.com/neutraltone/settee/commit/901b662c462b41bed6a9bc785cfb5961135c6f04))
* **#456:** "You're all set." rises in when setup finishes ([#654](https://github.com/neutraltone/settee/issues/654)) ([1b1e6a1](https://github.com/neutraltone/settee/commit/1b1e6a1dda5ce1b647fa3259d60fdf48a29091a5))
* **#457:** "Are you still watching?" fades the picture down instead of cutting to dark ([#655](https://github.com/neutraltone/settee/issues/655)) ([0b880be](https://github.com/neutraltone/settee/commit/0b880be7ffce900a7c06f08c50b055df00ef1a17))


### Bug fixes

* **#337:** removing a provider also removes its watch progress ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#338:** a Parental Lock stays on across your TVs and after updates, even for a category with no name ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#340:** Watched and Unwatched marks from a newer TV survive passing through an older one ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#341:** a TV whose clock is set ahead no longer overrides changes made on your other TVs ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#361:** films with a year in their name, like Blade Runner 2049 or 1917, get their own poster and plot ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#362:** playlist channels with a comma in their name show the whole name ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#363:** films starting with It, No, In or Id keep their first word and get the right poster ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#373:** sharing to another TV runs its full five minutes after you restart it ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#375:** around a clock change, the guide's later days start at midnight and are labelled with the right day ([45626b2](https://github.com/neutraltone/settee/commit/45626b25ba0626460b75b35eda23dca292a73d9a))
* **#377:** programme times follow the device's new time zone straight away, without restarting ([45626b2](https://github.com/neutraltone/settee/commit/45626b25ba0626460b75b35eda23dca292a73d9a))
* **#448:** pressing Right past the day's last programme moves one day, and the highlight stays on the channel while it loads ([45626b2](https://github.com/neutraltone/settee/commit/45626b25ba0626460b75b35eda23dca292a73d9a))
* **#500:** playlist channels that share a guide id all show up, not just the first ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#504:** a stray space, a capital or a rename no longer stops a provider's Favourites and progress syncing ([9fc4a40](https://github.com/neutraltone/settee/commit/9fc4a4019ce176aa0bc233c437fc9e7ce0a49d67))
* **#505:** a playlist saved with a byte-order mark or listing several guides keeps its guide ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#507:** longer translations and names fit the player's buttons, the Next Episode card and Settings rows ([d053161](https://github.com/neutraltone/settee/commit/d0531612a9e78ec60d6ffd71415aa5ba490f4665))
* **#509:** times follow your 12- or 24-hour clock and dates read in your language's order, straight after changing language ([d053161](https://github.com/neutraltone/settee/commit/d0531612a9e78ec60d6ffd71415aa5ba490f4665))
* **#510:** a profile name starting with an emoji shows the whole emoji as its initial, and Turkish names capitalise correctly ([d053161](https://github.com/neutraltone/settee/commit/d0531612a9e78ec60d6ffd71415aa5ba490f4665))
* **#511:** Cyrillic and Greek titles are drawn in one typeface on an English interface ([d053161](https://github.com/neutraltone/settee/commit/d0531612a9e78ec60d6ffd71415aa5ba490f4665))
* **#639:** the highlight stays where you'd expect when something on screen changes ([#650](https://github.com/neutraltone/settee/issues/650)) ([3413392](https://github.com/neutraltone/settee/commit/341339242c7cb9a6539fb4612c0c7586d27ceaed))
* **#642:** errors say what actually went wrong, and what to do next ([#657](https://github.com/neutraltone/settee/issues/657)) ([cb2fecd](https://github.com/neutraltone/settee/commit/cb2fecd9b8b951cfcf8c413756fd08de7da5b28d))
* **#642:** errors say what actually went wrong, and what to do next ([#657](https://github.com/neutraltone/settee/issues/657)) ([7df48f3](https://github.com/neutraltone/settee/commit/7df48f3d471320efbdf7f8af48a94b7c11083233))


### Performance

* **#367:** scrolling quickly along film rows no longer starts look-ups that get thrown away ([46e5bae](https://github.com/neutraltone/settee/commit/46e5bae6f616e06de1f80676c72005b0b1e589e6))
* **#374:** coming back to Live TV builds the guide once, not twice, so it doesn't stutter ([45626b2](https://github.com/neutraltone/settee/commit/45626b25ba0626460b75b35eda23dca292a73d9a))

## [1.6.0](https://github.com/neutraltone/settee/compare/v1.5.0...v1.6.0) (2026-11-24)


### Features

* **#629:** Settee's own service failures, slow journeys and errors you choose to send reach Sentry ([#637](https://github.com/neutraltone/settee/issues/637)) ([8577732](https://github.com/neutraltone/settee/commit/8577732a9a40b218d29a85d570e3bedac0d0fa2f))


### Bug fixes

* **#625:** OpenSubtitles says when it turns Settee down, and releases check their built-in keys ([#630](https://github.com/neutraltone/settee/issues/630)) ([e1ddb5a](https://github.com/neutraltone/settee/commit/e1ddb5a4274cb5eb2add048e4551f32158ec5b00))

## [1.5.0](https://github.com/neutraltone/settee/compare/v1.4.0...v1.5.0) (2026-11-24)


### Features

* **#570:** crash reports, off until you turn them on, help get Settee's bugs fixed ([#621](https://github.com/neutraltone/settee/issues/621)) ([197d395](https://github.com/neutraltone/settee/commit/197d395362a6867c097fd10538996f9580d018b7))


### Bug fixes

* **#473:** a recording that stops by itself says why and keeps what it caught, and a booking warns when it may not fit ([#610](https://github.com/neutraltone/settee/issues/610)) ([8fd1e40](https://github.com/neutraltone/settee/commit/8fd1e40f15c478741ed954fa6b656a959c4b4afe))
* **#474:** a recording cut off when Settee closed says why, instead of just "Interrupted" ([#607](https://github.com/neutraltone/settee/issues/607)) ([bddac01](https://github.com/neutraltone/settee/commit/bddac010aaff2f48d93ef5cc620ffd20c832ebf4))
* **#475:** a recording that won't play says to check the NAS or the USB drive, or that its file has gone ([#608](https://github.com/neutraltone/settee/issues/608)) ([b0aa7fd](https://github.com/neutraltone/settee/commit/b0aa7fd119da23a26f550b974f342bfdf5d90904))

## [1.4.0](https://github.com/neutraltone/settee/compare/v1.3.1...v1.4.0) (2026-11-21)


### Features

* **#579:** setup shows the moving TV while it loads your library ([#580](https://github.com/neutraltone/settee/issues/580)) ([a96dc20](https://github.com/neutraltone/settee/commit/a96dc20f47b79fa9054c30049601b1ed06a1393d))
* **#581:** reopening Settee shows the shape of your rows while they load, never a black screen ([#585](https://github.com/neutraltone/settee/issues/585)) ([62d1574](https://github.com/neutraltone/settee/commit/62d1574c0fb22731038480d8b1d33a66d24d0181))
* **#583:** what Settee is updating in the background shows quietly in the top-right corner, and nothing on the screen moves ([#596](https://github.com/neutraltone/settee/issues/596)) ([8e37495](https://github.com/neutraltone/settee/commit/8e37495faefd78dc7cf0f421de8c10c0d2bbe1d6))
* **#586:** Settings has a Diagnostics section that shows how Settee is doing and saves a report to your NAS ([#590](https://github.com/neutraltone/settee/issues/590)) ([0c55255](https://github.com/neutraltone/settee/commit/0c55255ad771f0b13e2e359ad96a12df1a6ceebb))
* **#595:** Home appears straight away after reopening, from the rows you last saw ([#597](https://github.com/neutraltone/settee/issues/597)) ([67855a9](https://github.com/neutraltone/settee/commit/67855a98fe518e7a0785d1d2db809c75381c830e))


### Bug fixes

* **#432:** coming back to Movies, Shows or Recordings from a recording or after a restore puts the highlight where you left it ([#549](https://github.com/neutraltone/settee/issues/549)) ([50fe294](https://github.com/neutraltone/settee/commit/50fe29469de70fd02f359e961fda70302d60300e))
* **#434:** Back on Setup's OpenSubtitles step goes back to the provider form, still filled in, without saving a second copy ([#566](https://github.com/neutraltone/settee/issues/566)) ([2afafbd](https://github.com/neutraltone/settee/commit/2afafbda938b92f191d748fdd18476844c9d69f2))
* **#435:** when the programme you're on in the guide ends, the highlight moves to the one now on instead of vanishing ([#564](https://github.com/neutraltone/settee/issues/564)) ([dea2c32](https://github.com/neutraltone/settee/commit/dea2c3279337f7f33ac32327663d04696c509cd7))
* **#436:** a provider that finishes saving after you've left its page leaves you where you are ([#554](https://github.com/neutraltone/settee/issues/554)) ([821c5be](https://github.com/neutraltone/settee/commit/821c5beed403b60e8009ffdd441128e2d7695392))
* **#437:** the warning before the screen switches to a recording takes the highlight, so Keep watching is one press away ([#562](https://github.com/neutraltone/settee/issues/562)) ([e7b4497](https://github.com/neutraltone/settee/commit/e7b44977ad64629189f4f6163319a6fc764341a6))
* **#464:** a provider whose refresh failed says why under it in Settings, and Home says when its login or address needs fixing ([#546](https://github.com/neutraltone/settee/issues/546)) ([44e98c0](https://github.com/neutraltone/settee/commit/44e98c0594926af3b88d4e3802486c4425d22b16))
* **#465:** Settings › OpenSubtitles says why the account stopped working, and offers Sign in again when OpenSubtitles signed the TV out ([#558](https://github.com/neutraltone/settee/issues/558)) ([e95af04](https://github.com/neutraltone/settee/commit/e95af0418e5426ba85c601f71e395d9ee531fcf7))
* **#466:** Movies and Shows say when only an Xtream login can fill them, with a way forward ([#560](https://github.com/neutraltone/settee/issues/560)) ([929570a](https://github.com/neutraltone/settee/commit/929570a932ec7c6a7695d0a439e33f92d23d5bb6))
* **#467:** an add-on that can't be reached or fails says so, in Settings › Add-ons and a film's Add-on sources, with Try again ([#565](https://github.com/neutraltone/settee/issues/565)) ([eabbdc6](https://github.com/neutraltone/settee/commit/eabbdc61f18bcdef1c6593191de1fd2c2453ff54))
* **#469:** Test connection checks a playlist really is one, and Test and the phone's setup page speak the app's language ([#561](https://github.com/neutraltone/settee/issues/561)) ([a42c5bf](https://github.com/neutraltone/settee/commit/a42c5bf5238fa91c5c5631a29a9d922d2ad1eee8))
* **#470:** an Xtream address that answers with a web page or a 404 says to check the address and port, not to try again ([#559](https://github.com/neutraltone/settee/issues/559)) ([ae7bafe](https://github.com/neutraltone/settee/commit/ae7bafedf38bf111eedcd5aed2b97de70d0ec54e))
* **#471:** a guide address that is wrong, dead or a web page says so, instead of "try again" ([#563](https://github.com/neutraltone/settee/issues/563)) ([220a06f](https://github.com/neutraltone/settee/commit/220a06f2feadfbed7f1625b66c96c7c725454433))
* **#472:** a live channel whose stream ends tries again by itself, then says it stopped with Try again ([#550](https://github.com/neutraltone/settee/issues/550)) ([639a0f1](https://github.com/neutraltone/settee/commit/639a0f102f481eb54014385b17c7e9ce9e54f2f1))
* **#496:** saving a provider again after its channels failed no longer adds a second copy ([#553](https://github.com/neutraltone/settee/issues/553)) ([fcfcfd3](https://github.com/neutraltone/settee/commit/fcfcfd3acaa5211e851c5ae0812281446e2fb758))
* **#497:** channels, films, episodes and catch-up play when the provider password has characters such as #, ?, / or a space ([#552](https://github.com/neutraltone/settee/issues/552)) ([aa25db1](https://github.com/neutraltone/settee/commit/aa25db1162cd58a833f13f1fbc93b9041143ce6e))
* **#498:** pressing Record twice quickly records the channel once, instead of opening two connections to your provider ([#548](https://github.com/neutraltone/settee/issues/548)) ([3d58750](https://github.com/neutraltone/settee/commit/3d58750bd5eb284590655daf0dcaaf979562e757))
* **#581:** Home opens with the Highlight when Continue Watching is empty or another row leads ([#593](https://github.com/neutraltone/settee/issues/593)) ([10a2b0a](https://github.com/neutraltone/settee/commit/10a2b0a3c6bf2c60bead78caf10fedaf2ea746b4))
* **#588:** the app no longer slows down and stops playing episodes while it fills in film and show details ([#589](https://github.com/neutraltone/settee/issues/589)) ([94929df](https://github.com/neutraltone/settee/commit/94929dfbbcce40d8ff8897ea67703afea3f82fc6))
* **#591:** filling in film details no longer sends your provider bursts of requests ([#592](https://github.com/neutraltone/settee/issues/592)) ([1cd4ee4](https://github.com/neutraltone/settee/commit/1cd4ee49d8739563e100c3e8b5646c8919aaff84))


### Performance

* **#582:** Home, Movies and Shows load quickly after reopening, however much you're part-way through ([#594](https://github.com/neutraltone/settee/issues/594)) ([8b0b5af](https://github.com/neutraltone/settee/commit/8b0b5affa00ff9a4bdd8dfc4f2d2b4fd3a8b3b8a))

## [1.3.1](https://github.com/neutraltone/settee/compare/v1.3.0...v1.3.1) (2026-11-18)


### Bug fixes

* **#430:** removing a card from a Home or For you row leaves the highlight on its neighbour ([#537](https://github.com/neutraltone/settee/issues/537)) ([67df0bb](https://github.com/neutraltone/settee/commit/67df0bbeb05b7367550a3134bd778808c575aaf6))
* **#433:** a show this TV can't play opens on Favourite, and Up from the seasons gets back to it ([#534](https://github.com/neutraltone/settee/issues/534)) ([bdb77ba](https://github.com/neutraltone/settee/commit/bdb77baa40dcca8ac53a1ecb733b4aaef11fce98))
* **#461:** Movies and Shows that failed to download say why and offer Try again, instead of saying your provider sent none ([#538](https://github.com/neutraltone/settee/issues/538)) ([e1aab27](https://github.com/neutraltone/settee/commit/e1aab2712d62bbf58120ec8adcd083de724d3e90))
* **#463:** a stream that never starts playing stops after 45 seconds with Try again, instead of loading for ten minutes ([#543](https://github.com/neutraltone/settee/issues/543)) ([339ba68](https://github.com/neutraltone/settee/commit/339ba68bd7983bbc500792e601543e6d10250a19))

## [1.3.0](https://github.com/neutraltone/settee/compare/v1.2.0...v1.3.0) (2026-11-17)


### Features

* **#455:** the next episode card eases into the picture instead of popping up ([#523](https://github.com/neutraltone/settee/issues/523)) ([1101ecc](https://github.com/neutraltone/settee/commit/1101ecc8c7f4470d5f7d7b5ad72b609325b8b01b))
* **#515:** posters, synopses and cast fill in from TMDB with no key to set up ([#520](https://github.com/neutraltone/settee/issues/520)) ([858b3b2](https://github.com/neutraltone/settee/commit/858b3b27dc93e67033ff76237a9ab70579d5d780))
* **#516:** episodes get Previous and Next buttons, and the seek bar is picked up with OK before it moves ([#522](https://github.com/neutraltone/settee/issues/522)) ([7e39822](https://github.com/neutraltone/settee/commit/7e39822fa253cf5a922fc184bc0fa0289821422e))
* **#517:** the next episode card comes up as the credits start, not 15 seconds before the end ([#524](https://github.com/neutraltone/settee/issues/524)) ([44f6494](https://github.com/neutraltone/settee/commit/44f649436c2fd9bbe82afdb7666465143ce77663))
* **#518:** a Skip intro or Skip recap button jumps past a timed intro or recap ([#526](https://github.com/neutraltone/settee/issues/526)) ([d300091](https://github.com/neutraltone/settee/commit/d30009141bdea5c285acaba9c7882dee568389ad))


### Bug fixes

* **#353:** turning on a second guide no longer takes the guide away from channels both guides list ([#508](https://github.com/neutraltone/settee/issues/508)) ([e43af81](https://github.com/neutraltone/settee/commit/e43af8190395ddd24d709eaccd2f34b4e92abc99))
* **#425:** the remote stays in the player's pickers, so an arrow off the edge no longer quits or seeks ([#519](https://github.com/neutraltone/settee/issues/519)) ([a2ec4d5](https://github.com/neutraltone/settee/commit/a2ec4d543aeac041eb9b86d87f708a90f95dc703))
* **#426:** back on Home after watching a show, the highlight goes back to that show's card ([#531](https://github.com/neutraltone/settee/issues/531)) ([cf548a2](https://github.com/neutraltone/settee/commit/cf548a2811f0620b7d9960497e6d0aa965f2775d))
* **#427:** one Back press hides the player's bar or channel list, instead of only taking the highlight off it ([#512](https://github.com/neutraltone/settee/issues/512)) ([27c45d8](https://github.com/neutraltone/settee/commit/27c45d835575cdaac99ffb8834541832b283007a))
* **#428:** a season picked on the season pills lists from its first episode, so Down reaches Episode 1 ([#529](https://github.com/neutraltone/settee/issues/529)) ([e1b8300](https://github.com/neutraltone/settee/commit/e1b8300b44aa874a759a35ad5d75331721e51f3e))
* **#429:** Back to a film or show page puts the highlight back where you left it ([#533](https://github.com/neutraltone/settee/issues/533)) ([219fb5e](https://github.com/neutraltone/settee/commit/219fb5efe0adf6670bcaae47a7e1b656e4c357db))
* **#431:** back to Search from a title or channel, the highlight goes back to the result you opened ([#536](https://github.com/neutraltone/settee/issues/536)) ([ddb11e3](https://github.com/neutraltone/settee/commit/ddb11e3ef4beb059fe03b29b85ca8930844796d7))
* **#452:** an Audio panel with nothing to choose holds the highlight, and closing a player panel returns it to the button that opened it ([#514](https://github.com/neutraltone/settee/issues/514)) ([89e73cd](https://github.com/neutraltone/settee/commit/89e73cdd2d225db068a8eb3513f4385a7db641bb))
* **#459:** a show whose episodes won't load says why, with Try again, instead of loading for ever ([#530](https://github.com/neutraltone/settee/issues/530)) ([0939a6e](https://github.com/neutraltone/settee/commit/0939a6ec3c6d4e42a856a1c62a3c2da7f57c7cf3))
* **#460:** Try again stays on offer after a stream stops restarting by itself ([#528](https://github.com/neutraltone/settee/issues/528)) ([317ed32](https://github.com/neutraltone/settee/commit/317ed32b92a83cb570bbb0417487e3ad39e2a021))
* **#462:** a provider sending a web page instead of video says so, rather than asking you to try again ([#535](https://github.com/neutraltone/settee/issues/535)) ([17e46d5](https://github.com/neutraltone/settee/commit/17e46d5c16ea39d5722e5aa878b7ab73713a5453))
* **#487:** Settings never shows a provider's, add-on's or guide's full address, login included ([#494](https://github.com/neutraltone/settee/issues/494)) ([07198d0](https://github.com/neutraltone/settee/commit/07198d0d3bbd5b268cde10086508332a22239f28))
* **#495:** a film or show page whose title has gone says so, and a slow provider holds it 10 seconds at most ([#532](https://github.com/neutraltone/settee/issues/532)) ([902c052](https://github.com/neutraltone/settee/commit/902c0526176a553c36338f8620be62f34914a935))
* **#517:** the next episode card stays the same height with or without its countdown bar ([#525](https://github.com/neutraltone/settee/issues/525)) ([6988706](https://github.com/neutraltone/settee/commit/6988706a04e628c090bd251e44090707d79ff0b6))

## [1.2.0](https://github.com/neutraltone/settee/compare/v1.1.0...v1.2.0) (2026-11-16)


### Features

* **#206:** a show's page and Home suggest what to watch next, from TMDB's recommendations where there's a key ([#412](https://github.com/neutraltone/settee/issues/412)) ([c4f5c3c](https://github.com/neutraltone/settee/commit/c4f5c3c340131aebbfbfdfeae0c8320cafb6c271))
* **#490:** text over artwork is easier to read, and Who's watching? shows what each person last watched ([#491](https://github.com/neutraltone/settee/issues/491)) ([a373994](https://github.com/neutraltone/settee/commit/a3739945fe81ff3c0316dd627fdc68aa3a6ab0ee))


### Bug fixes

* **#194:** screens switch straight away instead of fading over a blank background ([#413](https://github.com/neutraltone/settee/issues/413)) ([83c917a](https://github.com/neutraltone/settee/commit/83c917a9a0a753f0ebc4f435c67b52c91d72d6e8))
* **#345:** channels, films and shows named in Cyrillic, Arabic, Greek or another script each show on their own instead of merging into one ([#422](https://github.com/neutraltone/settee/issues/422)) ([e9cea28](https://github.com/neutraltone/settee/commit/e9cea28ffd2e6bc69bdae71a170feb15a2db7dda))
* **#346:** catch-up starts at the programme's start on a provider whose panel is in another time zone ([#415](https://github.com/neutraltone/settee/issues/415)) ([4b862db](https://github.com/neutraltone/settee/commit/4b862db9a9d93f626bd8686e8dccad0852aa7b1f))
* **#347:** a guide with a bare & or an HTML entity like &nbsp; loads in full ([#420](https://github.com/neutraltone/settee/issues/420)) ([92dc5c0](https://github.com/neutraltone/settee/commit/92dc5c077bc67cf641d6ab4d6ebc0c5af9334c7b))
* **#350:** a channel category lists only its own channels, not another provider's that share its number ([#416](https://github.com/neutraltone/settee/issues/416)) ([ff534f1](https://github.com/neutraltone/settee/commit/ff534f11441f06936ccee37c2517b9eddd3eaa1c))
* **#357:** changing the language after a reminder opened a channel no longer jumps back into that channel ([#418](https://github.com/neutraltone/settee/issues/418)) ([184e58a](https://github.com/neutraltone/settee/commit/184e58a212e552e5eab41d4d2bc4b5e1e314ef92))
* **#358:** reordering a big group of channels from your phone saves every time ([#419](https://github.com/neutraltone/settee/issues/419)) ([6d58fb2](https://github.com/neutraltone/settee/commit/6d58fb2984ee3673f1ebdcca1af0919dacbc687c))
* **#366:** a film or show opened while the catalogue refreshes keeps its refreshed name, artwork and category ([#417](https://github.com/neutraltone/settee/issues/417)) ([d60371e](https://github.com/neutraltone/settee/commit/d60371e937e9c1f49ab7136110300d448c4dc270))

## [1.1.0](https://github.com/neutraltone/settee/compare/v1.0.0...v1.1.0) (2026-11-15)


### Features

* **#212:** each Profile can reorder and hide Home's rows, and turn off its Live Preview ([#411](https://github.com/neutraltone/settee/issues/411)) ([f901738](https://github.com/neutraltone/settee/commit/f901738266689c33c0a1f6c9f95c8c4059758f09))


### Bug fixes

* **#336:** updating warns before it stops a recording, and bookings and reminders still go off after an update ([#404](https://github.com/neutraltone/settee/issues/404)) ([e705cb6](https://github.com/neutraltone/settee/commit/e705cb6569b5ba382dcc55376a2e573c0cfa3015))
* **#343:** removing a provider takes its guide with it, so guide refreshes stop finishing with problems ([#403](https://github.com/neutraltone/settee/issues/403)) ([863c349](https://github.com/neutraltone/settee/commit/863c3498bc1f4d2442e33a01bd2d76779a05a5cf))
* **#344:** a recording you delete leaves Recordings only once its file is gone, and the screen says why when it can't be ([#409](https://github.com/neutraltone/settee/issues/409)) ([aee6bda](https://github.com/neutraltone/settee/commit/aee6bdafc76ec8a18b1d04039bfccc028deeaf7d))
* **#348:** films and shows a provider gave TMDB id 0 are found by their title, with a poster and plot ([#398](https://github.com/neutraltone/settee/issues/398)) ([eba9312](https://github.com/neutraltone/settee/commit/eba931288f881e10562a23053286cbb0a5c0e56c))
* **#349:** films your provider sent without a poster get TMDB's ([#402](https://github.com/neutraltone/settee/issues/402)) ([1a38e6f](https://github.com/neutraltone/settee/commit/1a38e6f8d06461d2f1c80bbc5c34ab603a5703c3))
* **#351:** films, shows and episodes your provider removes go, and where you'd got to moves to another version ([#396](https://github.com/neutraltone/settee/issues/396)) ([64a178a](https://github.com/neutraltone/settee/commit/64a178a3fd36e122c0fe965177a4c0d50f47adfe))
* **#352:** a programme whose start time moved no longer shows as on now once the guide refreshes ([#400](https://github.com/neutraltone/settee/issues/400)) ([2ea7c92](https://github.com/neutraltone/settee/commit/2ea7c92a41460619ed3fd8e8229bb7e759443c8b))
* **#354:** recording the same programme twice in a minute keeps both recordings ([#408](https://github.com/neutraltone/settee/issues/408)) ([534611d](https://github.com/neutraltone/settee/commit/534611d2e25b6ead30b6809d97a5af9af50d5407))
* **#355:** when a channel or title can't be opened, the one before it stops instead of playing behind the error ([#391](https://github.com/neutraltone/settee/issues/391)) ([fbcd231](https://github.com/neutraltone/settee/commit/fbcd231b7527e3555a09f8459c962bbde0803c8e))
* **#356:** pressing Home stops the sound; back again, a film waits paused and a channel plays on ([#393](https://github.com/neutraltone/settee/issues/393)) ([9c9b743](https://github.com/neutraltone/settee/commit/9c9b743dba6bffd9103cd08a65bd39fe06cc2f47))
* **#359:** leaving Live before the guide first loads no longer leaves its loading line under every tab ([#401](https://github.com/neutraltone/settee/issues/401)) ([894bcfc](https://github.com/neutraltone/settee/commit/894bcfc4b7076ce2bfbd0b7dc5e0ede6fbc98eab))
* **#360:** a sleep timer that ran out with nothing playing no longer closes the next film or channel ([#392](https://github.com/neutraltone/settee/issues/392)) ([a60f853](https://github.com/neutraltone/settee/commit/a60f85383137f0066758e7dc42913175d7f6c48a))
* **#370:** on a live channel that failed, OK tries again, with the highlight on Try again ([#394](https://github.com/neutraltone/settee/issues/394)) ([6d4e7b3](https://github.com/neutraltone/settee/commit/6d4e7b3a09a172c9a7d42e233d3ceffdb4bbe2ee))
* **#371:** a recording missed while Settee wasn't running says so, and leaves no empty file ([#410](https://github.com/neutraltone/settee/issues/410)) ([568a8c5](https://github.com/neutraltone/settee/commit/568a8c5d1fd82c97955621a1a9c5a2f062e878ec))
* **#376:** on a channel's name in the guide, the band shows what's on now, not a programme that has since ended ([#397](https://github.com/neutraltone/settee/issues/397)) ([ac16ce5](https://github.com/neutraltone/settee/commit/ac16ce542645714a475091fe7ffb7eebf1ccfc12))
* **#379:** choosing another Quality while a film is still loading carries on where you were, not from 0:00 ([#399](https://github.com/neutraltone/settee/issues/399)) ([e8bbc2e](https://github.com/neutraltone/settee/commit/e8bbc2e582ca59aa70dd5c04d2b775614b39c885))
* **#389:** the update prompt waits for Home instead of opening over first-run setup ([#390](https://github.com/neutraltone/settee/issues/390)) ([3ea50b6](https://github.com/neutraltone/settee/commit/3ea50b6e29ecf1d646ce824d16a9438a2155e8a5))

## [1.0.0](https://github.com/neutraltone/settee/compare/v0.7.0...v1.0.0) (2026-11-14)


### Bug fixes

* **#386:** Settings' sections scroll, so About and Check for updates are within reach ([#387](https://github.com/neutraltone/settee/issues/387)) ([315ca7a](https://github.com/neutraltone/settee/commit/315ca7a4ffc31e7342f60f5a0181bc2004905872))

## [0.7.0](https://github.com/neutraltone/settee/compare/v0.6.0...v0.7.0) (2026-11-14)


### Features

* **#267:** Locked categories has Find a category, and no longer says there are none while it's reading them ([#317](https://github.com/neutraltone/settee/issues/317)) ([c9e59f9](https://github.com/neutraltone/settee/commit/c9e59f957294383d2567c4f8b51c58ba4d603e0c))


### Bug fixes

* **#253:** guide listings pick up the provider's corrections when the guide refreshes ([#278](https://github.com/neutraltone/settee/issues/278)) ([ab359ff](https://github.com/neutraltone/settee/commit/ab359ff33e7bf5f50277118081984f712753e17d))
* **#255:** a channel that can't play says so in seconds, not a minute ([#280](https://github.com/neutraltone/settee/issues/280)) ([9139bda](https://github.com/neutraltone/settee/commit/9139bda1011f489e1cd8aabe7dc2e193958f8231))
* **#256:** a provider with a very large channel line-up loads without running out of memory ([#285](https://github.com/neutraltone/settee/issues/285)) ([a980784](https://github.com/neutraltone/settee/commit/a980784721a25d89293593143d776b4f961ad07b))
* **#259:** NAS recordings start sooner and stall less on a slow network ([#313](https://github.com/neutraltone/settee/issues/313)) ([1ffad16](https://github.com/neutraltone/settee/commit/1ffad16bfa68158d22c7313f781a69161c21079a))
* **#261:** a portal channel list too big for the TV is read a channel at a time, and says so if it still runs out of memory ([#284](https://github.com/neutraltone/settee/issues/284)) ([5270b46](https://github.com/neutraltone/settee/commit/5270b46e87ce3d9f7e57f46120db324ea1b1cff1))
* **#262:** films and episodes in an M3U playlist no longer show up as live channels ([#286](https://github.com/neutraltone/settee/issues/286)) ([cd9e275](https://github.com/neutraltone/settee/commit/cd9e2752ed2edc8d94edcc3e97eef36b1474094f))
* **#264:** after holding Down through Movies or Shows, the covers where you stop load straight away ([#318](https://github.com/neutraltone/settee/issues/318)) ([c73d133](https://github.com/neutraltone/settee/commit/c73d133d20f590907f02fb3ef3a4c37962e00082))
* **#268:** live previews no longer stutter every five minutes ([#279](https://github.com/neutraltone/settee/issues/279)) ([1c311f4](https://github.com/neutraltone/settee/commit/1c311f4d5f16cd15b94fd90a01744c71d1de5abb))
* **#325:** a playlist that briefly comes back with only films and episodes no longer deletes your channels ([#329](https://github.com/neutraltone/settee/issues/329)) ([c162683](https://github.com/neutraltone/settee/commit/c1626837cbe307b11dbd0e657c78f4a0304605d8))
* **#326:** a show you've opened before draws its page at once, even when its provider is slow ([#330](https://github.com/neutraltone/settee/issues/330)) ([3ab9489](https://github.com/neutraltone/settee/commit/3ab948966163f2ce8d93fd191cf89e0f52ff9099))
* **#328:** long programmes show as on now, Search keeps its results after a title, and Parental lock's count matches its switches ([#331](https://github.com/neutraltone/settee/issues/331)) ([122abeb](https://github.com/neutraltone/settee/commit/122abebf0c857bc6bb884793af29bdb877cc895a))
* **#333:** series links, reminders and your channel edits survive a channel missing from one refresh ([#382](https://github.com/neutraltone/settee/issues/382)) ([30079aa](https://github.com/neutraltone/settee/commit/30079aa84828bb5557b6af5e55b198063fae5b64))
* **#334:** a database Settee can't open says how to get out and offers the update, instead of the app stopping on every launch ([#381](https://github.com/neutraltone/settee/issues/381)) ([727a6e5](https://github.com/neutraltone/settee/commit/727a6e594987a78ce33e2fc3397dfa32d762f891))
* **#372:** a problem while the app starts no longer stops it on every launch ([#383](https://github.com/neutraltone/settee/issues/383)) ([29f261e](https://github.com/neutraltone/settee/commit/29f261e0454e02b85cfe279e35ce209248acb6bb))
* **#384:** back from a film or show's page, the highlight is on the title you opened, not the main nav ([#385](https://github.com/neutraltone/settee/issues/385)) ([3b4ea9b](https://github.com/neutraltone/settee/commit/3b4ea9b727edd67b0e1c34fdd36d0f6923391a8c))


### Performance

* **#192:** back to Home from Settings, Profiles or Search draws its rows straight away ([#312](https://github.com/neutraltone/settee/issues/312)) ([6d10200](https://github.com/neutraltone/settee/commit/6d102009a85ccaf5a033c990bc03674790bda559))
* **#192:** back to Home from Settings, Search or a title's page keeps your place instead of redrawing Home ([#322](https://github.com/neutraltone/settee/issues/322)) ([e04ea88](https://github.com/neutraltone/settee/commit/e04ea8838c7384139012da892ae5fd33011787c3))
* **#254:** moving around the guide no longer judders, as each row builds only the programmes near the screen ([#287](https://github.com/neutraltone/settee/issues/287)) ([d6482cf](https://github.com/neutraltone/settee/commit/d6482cf56325fbdc20786dae8834311f0eec8c35))
* **#257:** the guide stays smooth while its listings are updating ([#289](https://github.com/neutraltone/settee/issues/289)) ([0d8f6e9](https://github.com/neutraltone/settee/commit/0d8f6e9b9d31cbe67c09cbea38023f59ee652b09))
* **#258:** the app and Search open without reading the whole film and show library, which waits until Movies or Shows opens ([#308](https://github.com/neutraltone/settee/issues/308)) ([785aa1c](https://github.com/neutraltone/settee/commit/785aa1c6694b366905524aaff9b99c9d2ac160a4))
* **#260:** a show's episodes appear sooner when you open it ([#311](https://github.com/neutraltone/settee/issues/311)) ([ae294b5](https://github.com/neutraltone/settee/commit/ae294b53a99536c81323262b4c85ce26fe9cc87d))
* **#263:** changing a provider's stream format, or reordering channels from your phone, saves in a moment ([#314](https://github.com/neutraltone/settee/issues/314)) ([8d097f6](https://github.com/neutraltone/settee/commit/8d097f6dd416110874d80316e2dfa5535671cf50))
* **#265:** Home and the channel list look up what's on now faster ([#290](https://github.com/neutraltone/settee/issues/290)) ([0ae0713](https://github.com/neutraltone/settee/commit/0ae0713d933074526e366c8568edcc0539f36a59))
* **#266:** the guide uses less memory on a big provider ([#291](https://github.com/neutraltone/settee/issues/291)) ([e562b02](https://github.com/neutraltone/settee/commit/e562b02ea2efba9819acc1ca4e6a7c5ddd2458ad))
* **#267:** moving down past Parental lock in Settings no longer stalls on a big provider ([#316](https://github.com/neutraltone/settee/issues/316)) ([79d72dc](https://github.com/neutraltone/settee/commit/79d72dc0b47fade56a5ef923dd047365ec418026))
* **#269:** refreshing a provider takes less time with a large catalogue ([#323](https://github.com/neutraltone/settee/issues/323)) ([78f0dfd](https://github.com/neutraltone/settee/commit/78f0dfdf35e749f0d69ec0ed43060b9e07ad7ad9))
* **#270:** Home stays smooth while film and show details are looked up ([#288](https://github.com/neutraltone/settee/issues/288)) ([df1cb50](https://github.com/neutraltone/settee/commit/df1cb5077b4a46f91d9b15dda85243334c0632c9))
* **#271:** Home's Favourite channels row loads faster when a Favourite has several Qualities ([#309](https://github.com/neutraltone/settee/issues/309)) ([03698f1](https://github.com/neutraltone/settee/commit/03698f1e62f9601fa7f712ec4ecac2e409d7f4f5))
* **#272:** Live and the player open faster, reading the channel list once instead of twice ([#315](https://github.com/neutraltone/settee/issues/315)) ([5d2d46e](https://github.com/neutraltone/settee/commit/5d2d46eb8e11201236d1be989417200c6161618f))
* **#273:** refreshing a large channel list uses less memory while something plays ([#282](https://github.com/neutraltone/settee/issues/282)) ([a144543](https://github.com/neutraltone/settee/commit/a1445431ba8c9a01609caf36aff4909d81ca29d8))
* **#274:** looking up film and show details in the background reads far less from the database ([#310](https://github.com/neutraltone/settee/issues/310)) ([be6b7ac](https://github.com/neutraltone/settee/commit/be6b7ac12007a56e85df58f036d151e052ad6c58))
* **#275:** a recording or reminder that wakes the app no longer sets off a guide download and NAS sync ([#298](https://github.com/neutraltone/settee/issues/298)) ([46b1927](https://github.com/neutraltone/settee/commit/46b19279a7180cebf162c5281c0fbfd4286e4248))
* **#276:** starting the app no longer re-reads the whole film and show library ([#292](https://github.com/neutraltone/settee/issues/292)) ([4525471](https://github.com/neutraltone/settee/commit/452547169f91349f6afd4dad9b14fb678d94797a))
* **#277:** watching a NAS recording while it records no longer stops early, and Home, Live TV and For you do less work ([#324](https://github.com/neutraltone/settee/issues/324)) ([fb47543](https://github.com/neutraltone/settee/commit/fb47543b4bb5fb66e97f42d6d88e09956a2a4263))
* **#327:** Live TV stops updating its guide in the background while Settings or another screen covers it ([#332](https://github.com/neutraltone/settee/issues/332)) ([1c0b1e1](https://github.com/neutraltone/settee/commit/1c0b1e166837ca7ed0f3f35a35567eeb23f18f7d))

## [0.6.0](https://github.com/neutraltone/settee/compare/v0.5.0...v0.6.0) (2026-11-13)


### Features

* **#159:** the rail opens with labels and slides smoothly, Search sits at the top, and Right takes you back to the row you left ([#202](https://github.com/neutraltone/settee/issues/202)) ([4ae11db](https://github.com/neutraltone/settee/commit/4ae11dbf017160908e8f0a7005f3df33f0cd7409))
* **#160:** Home has rows for Recently added and Favourite shows and movies, shows what's on under your favourite channels, and remembers where you were in each row ([#210](https://github.com/neutraltone/settee/issues/210)) ([6588d46](https://github.com/neutraltone/settee/commit/6588d46a02a5b6f5564d37740afc7bdc3435b1d7))
* **#161:** Movies and Shows open on their first cover, with big artwork, a categories sidebar you can search, and a row for every genre ([#217](https://github.com/neutraltone/settee/issues/217)) ([dd16161](https://github.com/neutraltone/settee/commit/dd16161c8f4cd69b0c0538112778d3b919957aaf))
* **#162:** film and show pages open on a big hero, and a show's seasons are pills you move along ([#215](https://github.com/neutraltone/settee/issues/215)) ([727a770](https://github.com/neutraltone/settee/commit/727a770ffb3fa13120e3e1985cb031b60416bdd6))
* **#163:** the player's controls start on a seek bar you scrub with Left and Right, with Subtitles and Audio beside it and less-used actions as pills below ([#216](https://github.com/neutraltone/settee/issues/216)) ([2374d4e](https://github.com/neutraltone/settee/commit/2374d4e27d08f1daa77428b377543be33d57299c))
* **#164:** Live TV's guide is ruled and square, with categories in a sidebar and programme details in a side panel, and the List layout is gone ([#218](https://github.com/neutraltone/settee/issues/218)) ([02704f5](https://github.com/neutraltone/settee/commit/02704f5d1171aec4e02baed69ea50d31b7db6b7a))
* **#165:** changing channel shows what's on, how far through it is and what's next, and the channel list shows what's on each channel ([#221](https://github.com/neutraltone/settee/issues/221)) ([ec2027a](https://github.com/neutraltone/settee/commit/ec2027a782ad0fed9d59938b53104434ff21f4ee))
* **#166:** every error says what happened and what to do, with its code, status and format in a quiet line underneath ([#223](https://github.com/neutraltone/settee/issues/223)) ([4b4fb1a](https://github.com/neutraltone/settee/commit/4b4fb1aa3c08ca144eda1d228b7e16aa3df36e42))
* **#167:** adding a provider starts on one page of choices, with setting up from your phone first on a TV and a form of its own for each kind ([#222](https://github.com/neutraltone/settee/issues/222)) ([4f97304](https://github.com/neutraltone/settee/commit/4f9730498362b6a724a3bab613bcf0211d247836))
* **#168:** every Settings section works beside its list, Profiles has the new look, and removing anything asks first ([#237](https://github.com/neutraltone/settee/issues/237)) ([30798d6](https://github.com/neutraltone/settee/commit/30798d6cb9295432d977bea5a2e7dc6ac03019db))
* **#168:** Settings shows each section's options beside it ([#228](https://github.com/neutraltone/settee/issues/228)) ([b090ad3](https://github.com/neutraltone/settee/commit/b090ad3784621c81c7d40bf27a11f1beb71af013))
* **#169:** Recordings is one list under Coming up, Recorded and Series links, and deleting a recording asks first ([#230](https://github.com/neutraltone/settee/issues/230)) ([9d0d28f](https://github.com/neutraltone/settee/commit/9d0d28f639959594ccb9f6b62bf880668f2d31e9))
* **#170:** every question opens down the right, and Settee waits with its own aerial TV ([#240](https://github.com/neutraltone/settee/issues/240)) ([5ea40fa](https://github.com/neutraltone/settee/commit/5ea40fa49fa5e3c7272a805f57db0ac1b12a23c8))
* **#181:** a film or show is listed once, with a Quality pill to choose between its versions ([#246](https://github.com/neutraltone/settee/issues/246)) ([192d716](https://github.com/neutraltone/settee/commit/192d71697e5b9ff914c4f55ebdf1054a2fd889a7))
* **#219:** a film's cast and crew, and a show's cast, open a page of everything they're in ([#226](https://github.com/neutraltone/settee/issues/226)) ([9c69b81](https://github.com/neutraltone/settee/commit/9c69b813a73bf975d816e480bdaaa8ac71886e4d))
* **#224:** adding your first provider shows Setup, one bar for your channels, guide, movies and shows, then You're all set ([#232](https://github.com/neutraltone/settee/issues/232)) ([df78cf9](https://github.com/neutraltone/settee/commit/df78cf95fa8f19d2210a5978bb74c63100551c06))
* **#239:** add your TMDB key from your phone, in its own Settings section ([#241](https://github.com/neutraltone/settee/issues/241)) ([a2cfd6e](https://github.com/neutraltone/settee/commit/a2cfd6e575977278fee3cc0be16e6db5497da962))
* **#245:** find subtitles on OpenSubtitles when a film or episode has none, and adjust their timing ([#248](https://github.com/neutraltone/settee/issues/248)) ([f7ec2ee](https://github.com/neutraltone/settee/commit/f7ec2ee804492aa7629211ade5528eeb1ef65e7b))


### Bug fixes

* **#203:** checking for updates says when it couldn't check, instead of saying you're up to date ([#204](https://github.com/neutraltone/settee/issues/204)) ([dfaebc5](https://github.com/neutraltone/settee/commit/dfaebc51e2f364ee7af2179ab309ab8cba52ea07))
* **#211:** adding a big provider no longer freezes on Loading movies ([#213](https://github.com/neutraltone/settee/issues/213)) ([e7cb12b](https://github.com/neutraltone/settee/commit/e7cb12baae65df21d2d1fce78819ba9d0cda9d4e))
* **#224:** messages and settings read as plain sentences, without long dashes ([#235](https://github.com/neutraltone/settee/issues/235)) ([270ca05](https://github.com/neutraltone/settee/commit/270ca05c997dfb55b511e415ce7a5876a88e9a6a))
* **#224:** the free USA and Canada guides load again, and one Settee turns on by itself no longer reports a failure ([#229](https://github.com/neutraltone/settee/issues/229)) ([f2a9be6](https://github.com/neutraltone/settee/commit/f2a9be6b9a9af6cbca0ef3503e4c523cd5e0289c))
* **#233:** recording on a Fire TV Stick no longer asks "Keep recording when you leave?" and sends you to Fire TV Home ([#234](https://github.com/neutraltone/settee/issues/234)) ([5b09f15](https://github.com/neutraltone/settee/commit/5b09f1500a270fe5d1dc74042abed0d86403dfd2))
* **#233:** Settings no longer offers a Fix for background recording that does nothing on a Fire TV Stick ([#236](https://github.com/neutraltone/settee/issues/236)) ([aae5e9e](https://github.com/neutraltone/settee/commit/aae5e9e9d0572393b29e8f74b7a1ce561c501e26))

## [0.5.0](https://github.com/neutraltone/settee/compare/v0.4.0...v0.5.0) (2026-11-10)


### ⚠ BREAKING CHANGES

* **#101:** removing, renaming, unlocking, unstarring and unhiding behave properly across your devices (add your providers and Favourites again) ([#144](https://github.com/neutraltone/settee/issues/144))

### Features

* **#109:** changing channel shows a brief banner instead of the player controls ([#125](https://github.com/neutraltone/settee/issues/125)) ([daa2163](https://github.com/neutraltone/settee/commit/daa2163a17678e0d51ec39a3521ebd7ef3323b88))
* **#131:** Shows recommends series based on what you've watched ([#174](https://github.com/neutraltone/settee/issues/174)) ([244a3f9](https://github.com/neutraltone/settee/commit/244a3f9498811342228c7cb66d429d25d69de984))
* **#157:** Settee has its own app icon, TV banner and notification icon ([#190](https://github.com/neutraltone/settee/issues/190)) ([11c1013](https://github.com/neutraltone/settee/commit/11c101324fd10cae03164b6d304084eae8fdb831))
* **#158:** Settee gets its own warm colours and fonts, and is always dark ([#195](https://github.com/neutraltone/settee/issues/195)) ([42858ef](https://github.com/neutraltone/settee/commit/42858ef58039f6ebc48551b03caa6a15c127ff2d))
* **#52:** episodes you've watched fade back so the ones still to watch stand out ([#138](https://github.com/neutraltone/settee/issues/138)) ([de0ceee](https://github.com/neutraltone/settee/commit/de0ceeee6e7ed76ee0294d72d0c9d19c1ce2ed55))
* **#76:** channels have the same options wherever they appear ([#136](https://github.com/neutraltone/settee/issues/136)) ([be144ff](https://github.com/neutraltone/settee/commit/be144ff5dca4175345c82bb7170c62c34ff73364))
* **#77:** catch up on a series by marking episodes watched up to here, or a whole season ([#134](https://github.com/neutraltone/settee/issues/134)) ([2047186](https://github.com/neutraltone/settee/commit/20471866b058e20d05e7afbac8e3ce627298b829))
* **#78:** the Menu button opens options while watching ([#135](https://github.com/neutraltone/settee/issues/135)) ([444162e](https://github.com/neutraltone/settee/commit/444162ea3e0f65bd587904575ec25a83e5750ce3))
* **#79:** play from the start or show a title's info from its options ([#133](https://github.com/neutraltone/settee/issues/133)) ([5dafde0](https://github.com/neutraltone/settee/commit/5dafde07d3f5609258ef749e8721c8b6637d6f3c))


### Bug fixes

* **#101:** removing, renaming, unlocking, unstarring and unhiding behave properly across your devices (add your providers and Favourites again) ([#144](https://github.com/neutraltone/settee/issues/144)) ([d18710b](https://github.com/neutraltone/settee/commit/d18710b719a1c9c25bbcae1f6fbf978589d58fe8))
* **#102:** watch progress keeps syncing after you change your provider password, and reaches a show you haven't opened ([#123](https://github.com/neutraltone/settee/issues/123)) ([ab0962f](https://github.com/neutraltone/settee/commit/ab0962f58f883bb872394917f95288a7dde3f195))
* **#112:** text boxes keep the keyboard shut until OK, and its own input stays in step with what's typed ([#188](https://github.com/neutraltone/settee/issues/188)) ([77865be](https://github.com/neutraltone/settee/commit/77865bea8c7b360364e035ad6088ed44e6d5c91f))
* **#132:** the season and episode marker is easy to read on the episode you're highlighting ([#137](https://github.com/neutraltone/settee/issues/137)) ([4c1e706](https://github.com/neutraltone/settee/commit/4c1e706c123582f818be21db7f7ba786b8e3fb11))
* **#175:** the Stick is less busy after building the TV guide ([#179](https://github.com/neutraltone/settee/issues/179)) ([3751d92](https://github.com/neutraltone/settee/commit/3751d92559fc8d356a00506ea3ae6634f235f8f0))
* **#180:** a 4K title this device can't play falls back to another version, or says so with a way back ([#187](https://github.com/neutraltone/settee/issues/187)) ([e3c1cd3](https://github.com/neutraltone/settee/commit/e3c1cd33ed82b21e9cd06c3b9c7dcfea3152badd))
* **#182:** a stream too big for this device's memory says so, instead of failing with an error code after a minute ([#183](https://github.com/neutraltone/settee/issues/183)) ([6b0fbbb](https://github.com/neutraltone/settee/commit/6b0fbbb55e33425de7852bb4e403014ea04ed769))
* **#184:** a 4K stream, or one with sound this device can't play, says so instead of a slideshow, an endless spinner or silence ([#186](https://github.com/neutraltone/settee/issues/186)) ([07188fa](https://github.com/neutraltone/settee/commit/07188fabffa78f9985b162a858247200851a14af))
* **#196:** the address under the phone set-up QR code opens the form when typed into a phone ([#197](https://github.com/neutraltone/settee/issues/197)) ([06a806a](https://github.com/neutraltone/settee/commit/06a806a96a7b46e9e9aedacc51bd9baad50bb6c5))
* **#91:** Settee shows its icon and name on older Fire TV Sticks ([#124](https://github.com/neutraltone/settee/issues/124)) ([ff16095](https://github.com/neutraltone/settee/commit/ff1609566b74fca940e715cfae6bfc1f7cf01276))


### Performance

* **#148:** Settee starts faster and its screens move more smoothly once Android has compiled it ([#198](https://github.com/neutraltone/settee/issues/198)) ([b2e2d45](https://github.com/neutraltone/settee/commit/b2e2d45afa43539173a79c15d5958a4433d24a61))
* **#177:** Settee settles much sooner after you open it on a Fire TV Stick ([#178](https://github.com/neutraltone/settee/issues/178)) ([3b8b3cd](https://github.com/neutraltone/settee/commit/3b8b3cdef8a92941708c7fcc54d0c6b24c12bbfb))

## [0.4.0](https://github.com/neutraltone/settee/compare/v0.3.0...v0.4.0) (2026-11-02)


### Features

* **#20:** search remembers your recent searches, and OK opens the keyboard on Fire TV ([98c9259](https://github.com/neutraltone/settee/commit/98c9259035e5e2cc829a8995ef34119b39295e5d))
* **#20:** search remembers your recent searches, and OK opens the keyboard on Fire TV ([be91fa4](https://github.com/neutraltone/settee/commit/be91fa4fa1170f489034b7961464e4b8a207cad7)), closes [#20](https://github.com/neutraltone/settee/issues/20)


### Bug fixes

* **#106:** a series rule books each airing once, and a provider you add always gets its guide ([7e2bc2e](https://github.com/neutraltone/settee/commit/7e2bc2e151f8dc528ed5d28e3ca22ac803ecbba7))
* **#106:** a series rule books each airing once, and a provider you add always gets its guide ([443fa53](https://github.com/neutraltone/settee/commit/443fa53e475a0e4a56e3656d14401d315b1fa29d))
* **#106:** Movies and Shows don't download again right after a refresh, and providers added from your phone get their guide ([b4a86db](https://github.com/neutraltone/settee/commit/b4a86dbee781d5bb98e4e17a4b419364c93237de))
* **#106:** Movies and Shows don't download again right after a refresh, and providers added from your phone get their guide ([c1bd1f8](https://github.com/neutraltone/settee/commit/c1bd1f836012adc3a6d83ba5727172101339847d))
* **#107:** playback errors name the video format your device can't play ([0d1e54b](https://github.com/neutraltone/settee/commit/0d1e54b3ce6d74020220352b1976b6f873efbfda))
* **#107:** playback errors name the video format your device can't play ([c10c58f](https://github.com/neutraltone/settee/commit/c10c58f7e50f84f55005878a35ebd2ac5f788136))
* **#108:** the seek bar shows where you are, and reaching it no longer moves the film ([61b2b06](https://github.com/neutraltone/settee/commit/61b2b062778476cad6261b24c1cb7d7ecdc12a01))
* **#108:** the seek bar shows where you are, and reaching it no longer moves the film ([62a2d73](https://github.com/neutraltone/settee/commit/62a2d738b0914bdd73bf34c83015e28e35f91b08))
* **#110:** live previews stay silent when they're meant to be muted ([25a7a82](https://github.com/neutraltone/settee/commit/25a7a82e86a02fca064fe98ef2b5c919f9b1fa59))
* **#110:** live previews stay silent when they're meant to be muted ([bf81c53](https://github.com/neutraltone/settee/commit/bf81c53d6758d6c7c6b17888cfd466f763cfadc2))
* **#111:** Recently Released Movies fills in without opening a movie, and only shows the last 12 months ([#122](https://github.com/neutraltone/settee/issues/122)) ([c0df6f6](https://github.com/neutraltone/settee/commit/c0df6f608181116c5b2c413be77797e036e7983c))

## [0.3.0](https://github.com/neutraltone/settee/compare/v0.2.0...v0.3.0) (2026-10-30)


### ⚠ BREAKING CHANGES

* **#15:** a long press of Select or the Menu button opens options: mark watched or unwatched, remove from Continue Watching, add or remove a Favourite (add your providers again)
* **#12:** a show you'd finished comes back to Continue Watching when a new episode arrives (add your providers again)
* **#65:** subtitles stay on, in the language you picked, from one title to the next (add your providers again)
* **#59:** Home shows recently released and recently added movies and shows (add your providers again)
* **#13:** each Profile keeps its own Favourites (add your providers and Favourites again)

### Features

* **#10:** play the right episode from the series page ([264f111](https://github.com/neutraltone/settee/commit/264f111c2b7189ed63e4e1902a4daa55b6b63229))
* **#10:** play the right episode from the series page ([7ad7970](https://github.com/neutraltone/settee/commit/7ad797033b56e8713d7ab19198405c2a6c4e3cb5))
* **#11:** Continue Watching shows each series once, moving on to the next episode when you finish one ([ce965e8](https://github.com/neutraltone/settee/commit/ce965e882bee3ca1bf453c33b85ce2e91c2fb2d9))
* **#11:** Continue Watching shows each series once, moving on to the next episode when you finish one ([fa0ba9d](https://github.com/neutraltone/settee/commit/fa0ba9d0cddfd734e5fe58456f22b8e7e9042014))
* **#12:** a show you'd finished comes back to Continue Watching when a new episode arrives (add your providers again) ([fd6a996](https://github.com/neutraltone/settee/commit/fd6a99657aec6fe645f218f3b0e543b1c3a9ab7f))
* **#13:** each Profile keeps its own Favourites (add your providers and Favourites again) ([942a068](https://github.com/neutraltone/settee/commit/942a0680ee242d7d232bb0fa29789622d26bf699))
* **#15:** a long press of Select or the Menu button opens options: mark watched or unwatched, remove from Continue Watching, add or remove a Favourite (add your providers again) ([c54f2d5](https://github.com/neutraltone/settee/commit/c54f2d5668e616fb47e673f9cb0b829f63c3d254))
* **#16:** the app opens on a Home tab with Continue Watching and your favourite shows, movies and channels ([dd816b3](https://github.com/neutraltone/settee/commit/dd816b301e6a5655ef3a6f64636bbe9b10f893e3))
* **#16:** the app opens on a Home tab with Continue Watching and your favourite shows, movies and channels ([4dd61fe](https://github.com/neutraltone/settee/commit/4dd61fefc1aa6be57523f1780840fe489684d21b))
* **#17:** asks "Who's watching?" when the app starts and there's more than one profile ([d750bdd](https://github.com/neutraltone/settee/commit/d750bdd01c5d6f85476c696b594e00e9b370d60b))
* **#17:** asks "Who's watching?" when the app starts and there's more than one profile ([0d307da](https://github.com/neutraltone/settee/commit/0d307dacebde150a4ca2df7ea9b0df90406d643a))
* **#18:** Home opens on the live channel you were last watching, playing silently ([7cbc80f](https://github.com/neutraltone/settee/commit/7cbc80f39ce32a6d24e7be7a77b6a21b76761b7d))
* **#18:** Home opens on the live channel you were last watching, playing silently ([4a44bad](https://github.com/neutraltone/settee/commit/4a44bad5ad3cb0506329a4d8283bf4188d3838a3))
* **#19:** type with the device keyboard, so the Fire TV mic can dictate searches and profile names ([6aab078](https://github.com/neutraltone/settee/commit/6aab078dda7267e125d545c54cc57072b7bff4f3))
* **#19:** type with the device keyboard, so the Fire TV mic can dictate searches and profile names ([4b1645d](https://github.com/neutraltone/settee/commit/4b1645d0b751999fa52f399b78187e664b29939f))
* **#42:** see what's new after Settee updates ([040b7c3](https://github.com/neutraltone/settee/commit/040b7c3ac86e878aa0c47796f4d67bbed141a753))
* **#42:** see what's new after Settee updates ([545d62e](https://github.com/neutraltone/settee/commit/545d62e787d39a8c5a5a7af870d39901f584b4e6))
* **#51:** move episode watch badges onto the thumbnail with a text label ([27a9f90](https://github.com/neutraltone/settee/commit/27a9f90bd185fffbd35ebc7b857361adc5bd194e))
* **#51:** move episode watch badges onto the thumbnail with a text label ([5000c42](https://github.com/neutraltone/settee/commit/5000c4292d2ce6d763dada139c764ce078f40191))
* **#59:** Home shows recently released and recently added movies and shows (add your providers again) ([c7ddf36](https://github.com/neutraltone/settee/commit/c7ddf36841f1f762bd9e8ecd2e6901b5a9a6537b))
* **#63:** Home returns to the card you picked when you come back to it ([bb7f7fc](https://github.com/neutraltone/settee/commit/bb7f7fc2667f642eaf864101183387bc844d7f0c))
* **#63:** Home returns to the card you picked when you come back to it ([a8b6749](https://github.com/neutraltone/settee/commit/a8b6749217444db806b7caab996e74778a180ec2))
* **#65:** subtitles stay on, in the language you picked, from one title to the next (add your providers again) ([03792e0](https://github.com/neutraltone/settee/commit/03792e099e3ef4e83d2e0e44c262a8a63a8d840c))
* **#67:** the players have a Back button, and Back takes you to the guide or the title's page ([ab01310](https://github.com/neutraltone/settee/commit/ab01310cd42272b992a2cd8abe2fc1eac1ef1673))
* **#67:** the players have a Back button, and Back takes you to the guide or the title's page ([5bbfba8](https://github.com/neutraltone/settee/commit/5bbfba8dcb8c9e60c663e1b5cdc8d3f3f02db444))
* **#68:** the remote's play/pause, rewind and fast-forward work in the players, and pausing live TV offers to turn on live pause ([47e1a1e](https://github.com/neutraltone/settee/commit/47e1a1e60458a961821e5b64a89f3f04ebe0cdd5))
* **#68:** the remote's play/pause, rewind and fast-forward work in the players, and pausing live TV offers to turn on live pause ([ac119d1](https://github.com/neutraltone/settee/commit/ac119d1bd66f864230d1f2e8fae954fb79a4f5b3))
* **#69:** the next episode plays automatically, with a countdown card to skip the credits and an "Are you still watching?" check ([44fc7a6](https://github.com/neutraltone/settee/commit/44fc7a61370b3f137a4479804a002bbeae013879))
* **#69:** the next episode plays automatically, with a countdown card to skip the credits and an "Are you still watching?" check ([be8d5dc](https://github.com/neutraltone/settee/commit/be8d5dc6cf1340e792543151a26472c0b4c1079e))
* **#9:** show watch progress on series episodes via a Viewer Library ([a362061](https://github.com/neutraltone/settee/commit/a3620612b8565b9ff1ac9ba77fbd0711cafb6a56))
* **#9:** show watch progress on series episodes via a Viewer Library ([516bf6a](https://github.com/neutraltone/settee/commit/516bf6a2fbe0705585fc7b6f02ced1a7dd664c5b))


### Bug fixes

* **#100:** removing a profile clears everything it owned ([7e20542](https://github.com/neutraltone/settee/commit/7e2054227828d6a0c6a131f401ca4eb714083ba7))
* **#100:** removing a profile clears everything it owned ([eb47aa4](https://github.com/neutraltone/settee/commit/eb47aa4ffc3b7cd958d13b6d2021b4f7af5cb85a))
* **#104:** search and Home respect the parental lock, and a favourite channel shows once ([7c1c4b1](https://github.com/neutraltone/settee/commit/7c1c4b168e06a930d78b4f2f792748eb680a8f32))
* **#104:** search and Home respect the parental lock, and a favourite channel shows once ([7fa03c1](https://github.com/neutraltone/settee/commit/7fa03c11c7032b52b4eabb0d7026748cbcc751d6))
* **#11:** finished series no longer push others off Continue Watching, and the player names the episode ([5c044e1](https://github.com/neutraltone/settee/commit/5c044e171d253b40488ed63c8fcafb0c120e4f80))
* **#11:** Up Next cards show no progress bar until you start the episode ([114c1a0](https://github.com/neutraltone/settee/commit/114c1a0355cc9bbed1d98fbf4b6cafb8eca07742))
* **#16:** Home leaves the highlight on the side menu when you pick it there, and leaves out content types you've switched off ([3a529da](https://github.com/neutraltone/settee/commit/3a529dab13f347e6528927dda278269999a1ff83))
* **#17:** a recording starting no longer skips Who's watching?, and choosing after a restore opens Home ([c39e4a6](https://github.com/neutraltone/settee/commit/c39e4a6e2702d71ced8a7e919dabea109853fc5d))
* **#18:** marking a title or watching on another device no longer hides the Live Preview ([93cd965](https://github.com/neutraltone/settee/commit/93cd965c99008cfbd7a4dc78cd0dca7ce631561d))
* **#64:** with nothing on Home, the highlight starts on the side menu so the remote can move straight to another tab ([dde28fa](https://github.com/neutraltone/settee/commit/dde28fa371bb757f648c45ad03db5d0226e695cc))
* **#64:** with nothing on Home, the highlight starts on the side menu so the remote can move straight to another tab ([7182c3e](https://github.com/neutraltone/settee/commit/7182c3e57c3cf322d5b52a63299e706dacb600a9))
* **#67:** tapping Back twice leaves the player once, and Back from a film always finds its page ([0d3a8f9](https://github.com/neutraltone/settee/commit/0d3a8f90037b5bf8fd6b0f016526e044c200730e))
* **#98:** address review of playback through PlaybackSources ([97f71f8](https://github.com/neutraltone/settee/commit/97f71f870b27e60ac270e90830c3ebe1273f7fde))
* **#98:** Stalker channels play in the Live Preview, the guide and recordings, and movies use the provider's user agent ([64b7e10](https://github.com/neutraltone/settee/commit/64b7e10d250515ddfbc5807397d0efdcb1721ae8))
* **#98:** Stalker channels play in the Live Preview, the guide and recordings, and movies use the provider's user agent ([b45cd9f](https://github.com/neutraltone/settee/commit/b45cd9fb699b9b6dcb6e43af33e9c1901abefc66))

## [0.2.0](https://github.com/neutraltone/settee/compare/v0.1.0...v0.2.0) (2026-10-28)


### docs

* **#8:** add Fire TV install steps and how to cut the first release ([4dfb10e](https://github.com/neutraltone/settee/commit/4dfb10e30501d399abf92de469eaf33fa1268b5c))

## 0.1.0

- **Settee.** The first release under the new name, as its own app: it installs alongside OpenTV
  rather than over it, so add your providers again once.
