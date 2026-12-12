# Errors

Every failure the app can show, what triggers it and what the viewer reads. The wording follows
[Voice](LOOK.md#voice): one sentence saying what happened and what to do, whose end it's on only when
the app knows. Under each sentence, `ErrorMessage` (`ui/design`) draws a quiet detail line of up to
four parts joined by " · ", each left out when unknown:

- **code**: the problem's own, such as `P12` (`ErrorCode`), first because the line can't wrap. See
  [Codes](#codes).
- **kind**: Media3's error name made readable (`ERROR_CODE_IO_BAD_HTTP_STATUS` → `IO bad HTTP
  status`), or for failures outside playback the exception's type without "Exception" (`UnknownHost`,
  `SocketTimeout`) or the problem the app found (`LoginRejected`).
- **status**: `HTTP 403`.
- **format**: the stream's format and size, as the player names them (`HEVC 10-bit, 3840x2160`).

The detail line never shows a URL, host, username, password, MAC or any exception's own message, and
nor does the sentence: both come from the failure's type, never its text (see
`PlaybackErrorsTest`, `CatalogueRefreshTest`).

Sentences that mention the hardware have a `_tv` and a `_device` string: "this TV" when the app runs on
a television (`isRunningOnTelevision`), "this device" on phones and tablets.

Who builds them: `PlaybackErrors` for playback, `ErrorWording` (`core/`) for everything else, through
`ServiceLocator.errorWording`. Change a mapping here and in the code together.

Every sentence is in every offered language, never English alone: a new or reworded one lands in all 30
`values-*` files in the same change, using the terms in `app/src/main/translation-terms.md`. Android
Lint's `MissingTranslation` and `MissingQuantity` fail CI on a gap, and `VoiceStringsTest` checks
every error and empty state besides.

## Codes

Every problem below has a stable code, in the Code column. The website's troubleshooting page
(`site/content/docs/09.troubleshooting.md`) has an entry for each, at `/docs/troubleshooting#P12`: the
capital letter and number, exactly as the app shows it. The letter is the area:

| Letter | Area |
|---|---|
| S | Starting up |
| C | The connection to a provider, and what it sends |
| P | Playing something |
| T | Torrents |
| R | Recordings |
| N | A NAS |
| G | TV guides |
| D | Other devices: sync, setting up from a phone, the channel manager |
| U | Updates to Settee |
| X | Diagnostics |
| A | Add-ons |
| B | OpenSubtitles |

- One code per problem, not per message: messages that need the same fix share one.
- Once released, a code is never changed or given to another problem. A new problem takes the next
  number in its area, even if an earlier one is no longer used.
- `ErrorCode` lists the strings each code covers, so a sentence brings its own code. `ErrorCodesTest`
  checks that it and the tables here agree, and the Site check that every code here has its entry.
- `ViewerError` keeps the code apart from the detail, which is what's saved and reported, and joins them
  only when the line is drawn (`detailLine`). So the code is never part of a report, and an error with
  nothing else on its line has no Report.
- A failure saved before codes existed shows none.
- "none" in the Code column is a plain line, not an error.

The tables' Detail column is what follows the code; "none" there means the code is alone.

## Help

`help_button` (Help) ends the error's detail line, after its code, rather than joining its buttons, so
the Highlight starts where it would without it: coming onto the error lands on the buttons, and Help is
Up from them (on a live channel, Right from the last button, as Up and Down change channel). OK opens a Side Panel with `help_error`, the error's entry on the website's
troubleshooting page as a QR code (`help_qr_desc`) and as an address, and `help_scan` saying what to do
with them. An error saved before codes opens the top of that page. The app only draws the address, and
never opens it. Back closes the panel, and the Highlight is back on Help. Where the error's own action is
a list row (a provider's Refresh again, OpenSubtitles' Sign in again, Try again in Manage on phone or
laptop and under a phone's QR code), Help is beside that row, Right from it, and Report is Down from it.

An error whose buttons have nowhere to go has no Help:

- the Live Preview tile, and a live channel's error without Try again;
- the note over a film about its subtitles, and the external player's toast;
- a list row's note and detail where the row isn't the error's own Try again, and a recording's row;
- a recording that couldn't be deleted, since any press clears the message;
- Setup's summary, and the Diagnostics report's own text;
- OpenSubtitles' allowance check under the account's name, unless it offers Sign in again.

## Error Reports

An error that could be Settee's fault is reported (ADR 0010). It's never reported in a build without
Settee's Sentry key.

- **Crash and error reports on:** Settee sends it as it's shown, once per failure on each screen while
  the app stays open, and the detail line ends " · " and `report_sent_to_settee` ("Sent to Settee").
  Nothing to press.
- **Crash and error reports off:** `report_button` (Report) is in the error's own row, with only Help to
  its right, after Try again, Provider setup or Back, so the main action keeps the Highlight it starts with and
  Report is Right along the row. Where the error's own action is a list row (a provider's Refresh again
  in Settings › Providers, OpenSubtitles' sign-in row), Report is the next thing Down from it. OK opens
  the Side Panel `report_question_title` (Send a report?), with `report_question_body` saying what's
  sent and `report_question_always_note`, then `report_question_send` (where the Highlight starts),
  `report_question_dont_send` and `report_question_always_send`, which turns crash and error reports on
  and sends it. Back, like Don't send, sends nothing. Once it's sent, Report goes, the Highlight goes
  back to the error's main action, and the detail line says Sent to Settee, over the day's cap too.

Reported on:

- Movies' and Shows' lists that failed to download, and Live TV's channels that failed to load
  ([Movies and Shows lists](#movies-and-shows-lists), [Provider connection](#provider-connection));
- a provider's refresh failure in Settings › Providers;
- a show's episodes that failed to load ([Show page episodes](#show-page-episodes));
- playback: a film, episode or catch-up that stopped, and a live channel that failed
  ([Playback](#playback)). A live channel without Try again shows no Report, since the Highlight stays
  on the full-screen catcher, where Up and Down change channel, but is still sent while reports are
  on. With Try again, Report and Help are Right of it; Up, Down and the channel keys still change channel;
- Test connection and Save and load on a provider's form, Report after Save and load;
- OpenSubtitles' sign-in ([OpenSubtitles](#opensubtitles)).

Never a failure that's certainly the viewer's own, read from the detail line's parts
(`ErrorReport.offeredFor`): no internet or an address that can't be found (`UnknownHost`, `Connect`,
`NoRouteToHost`), and a login or address the viewer gave that was turned down (`LoginRejected`,
`AccountInactive`, `BadAddress`, `SignInRejected`, `HTTP 401`). Nor on an error with nothing but
its code on the detail line, which has nothing to send.

The report carries the error's kind (the detail line's first part after the code), the detail line
without its code, after scrubbing, the screen, the kind of provider (Xtream, M3U, Stalker or Stremio), who sent it (Settee or
the viewer), and the app and device
fields every crash report has; never the sentence, the provider's address, name or login, the channel
or title, or a stream's address. docs/PRIVACY.md has the full list.

## Starting up

Worded by `ErrorWording.ofDatabase`, drawn by `ui/DatabaseGate` in place of every screen. The app can't
run without its database, so the way out is a release that fixes it or clearing the app's data. The
screen looks for a release straight away, and the sentence follows what that found. Check again (See
the update once one is found) looks again and takes the highlight, unless the update panel is up
(`docs/RELEASING.md`, "When an update can't open the database").

The trigger for all four: the database wouldn't open at launch (`OpenTvDatabase.wontOpen`: Room's
`IllegalStateException`, SQLite's `SQLException`). Whose end: Settee's, from a database left by a newer
build after a downgrade, or a migration that doesn't match its schema. The detail is the exception type.

| Update check | Code | String key | Sentence |
|---|---|---|---|
| Still checking | S1 | `error_database_checking_tv` / `_device` | Settee can't read what it saved on this TV. Checking for an update that fixes it. |
| Found one (the update panel opens over it) | S1 | `error_database_update_tv` / `_device` | Settee can't read what it saved on this TV, and there's an update that fixes it. |
| Up to date | S1 | `error_database_no_update_tv` / `_device` | Settee can't read what it saved on this TV, and there's no update to fix it yet. Clearing its data in this TV's settings for apps starts it afresh, but loses your providers, Favourites and watch history. |
| Couldn't check | S1 | `error_database_offline_tv` / `_device` | Settee can't read what it saved on this TV, and couldn't check for an update. Connect this TV to the internet and check again, or clear its data in this TV's settings for apps, which loses your providers, Favourites and watch history. |

## Playback

Movies and Shows' error panel, the live player, the Home Live Preview, the guide's preview, and a
recording that can't start. Strings are in `res/values/strings.xml`. Where trying again could fix it,
both players put the highlight on Try again and OK presses it; in the live player Up and Down still
change channel.

A recording that stops by itself is Failed when it captured nothing, and Cut short when it captured
something: still Recorded, playable, with the reason under it as a Failed row has (#473). Each cause's
sentence reads right on either, and a stop by hand is a plain finish with no reason.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| HTTP 401 | C1 | `error_http_401` | Your provider didn't accept your login. Check the username and password in Settings. | code · HTTP 401 · format | Viewer's: wrong or expired login |
| HTTP 403 | P1 | `error_http_403` | Your provider refused this. Your account may be in use on another device, so stop it there and try again. | code · HTTP 403 · format | Provider's: account streaming elsewhere, or blocking this app (the User-Agent hint stays in the provider's advanced settings) |
| HTTP 404 | P2 | `error_http_404` | Your provider couldn't find this just now. It may be having problems, so try again later. | code · HTTP 404 · format | Provider's: its server is down or couldn't find the file, rarely removed since the last refresh (a title only gets this far while it's still listed) |
| HTTP 405, any other status | P3 | `error_anything_else` | This didn't play. Try again, or pick something else. | code · HTTP 405 · format | Usually setup: Xtream versus playlist (that advice is `onboarding_xtream_or_playlist_help`, under the Xtream login in provider setup) |
| HTTP 429 | C4 | `error_http_429` | Your provider is getting too many requests from this device. Wait a minute, then try again. | code · HTTP 429 · format | Provider's rate limit |
| HTTP 451 | P4 | `error_http_451` | Your provider can't show this where you are. | code · HTTP 451 · format | Provider's: blocked in this region |
| HTTP 5xx | C5 | `error_http_5xx` | Your provider is having problems. That's at their end, so try again later. | code · HTTP 5xx · format | Provider's server |
| `UnknownHostException`, `ConnectException`, `NoRouteToHostException`, `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` | C2 | `error_cant_reach_tv` / `_device` | Can't reach your provider. Check this TV is online and the address is right. | code · format | Viewer's network, or a wrong address |
| `InterruptedIOException` (`SocketTimeoutException` among them), `ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT` | C3 | `error_timed_out` | Your provider stopped responding. It may be busy, so try again in a moment. | code · format | Provider's: overloaded |
| `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`, `ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED`, `ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE` (not raised today: the player checks no content type), on a Provider's stream whose first bytes (`StreamPeek`: a ranged GET of 512 bytes with the stream's own headers, after the failure) start `<!DOCTYPE` or `<html` past any byte order mark and blank space, in any case; or that couldn't be looked at | P5 | `error_web_page` | Your provider sent a web page instead of video. The link may have expired, so try refreshing your provider in Settings. | code · format | Provider's: an expired account or blocked channel answering 200 with an HTML page, which won't parse as a TS container or HLS manifest; or a captive page |
| As above, on a Provider's stream whose first bytes aren't HTML | P6 | `error_unplayable_file` | Your provider sent a file in a format Settee can't play, so try something else. | code · format | Provider's: a container the player has no extractor for |
| As above, on an add-on's stream whose first bytes are HTML, or couldn't be looked at. Pick another stream (`playback_pick_another_stream`) has the Highlight, before Back, and opens the add-on stream picker over the player (#666) | P7 | `error_addon_web_page` | This add-on's link opened a web page instead of video. Pick another stream. | code · format | The add-on's: a dead or expired link, a host's landing page, or a captive page |
| As above, on an add-on's stream whose first bytes aren't HTML, with Pick another stream as above (#666) | P7 | `error_addon_unplayable_file` | This add-on's link opened a file in a format Settee can't play. Pick another stream. | code · format | The add-on's: a container the player has no extractor for |
| `ERROR_CODE_PARSING_CONTAINER_MALFORMED`, `ERROR_CODE_PARSING_MANIFEST_MALFORMED` | P8 | `error_damaged` | This video is damaged and won't play. That's at your provider's end, so try something else. | code · format | Provider's: broken stream |
| `ERROR_CODE_BEHIND_LIVE_WINDOW` | P9 | `error_behind_live` | This channel fell too far behind live. Try again to catch up. | code · format | Neither: a slow connection or a short live window |
| Decoder failed with a video format | P10 | `error_video_format_tv` / `_device` | This TV can't play this video format. | code · format | This hardware's decoders |
| Format unsupported or too much for the decoder (video) | P10 | `error_video_format_tv` / `_device` + `playback_try_other_quality` | This TV can't play this video format. A different quality may work. | code · format | This hardware |
| Decoder failed with an audio format | P11 | `error_audio_format_tv` / `_device` | This TV can't play this audio format. | code · format | This hardware |
| Decoder failed, format unknown or neither | P10 | `error_format_tv` / `_device` | This TV can't play this format. | code · format | This hardware |
| `OutOfMemoryError` anywhere in the cause chain | P12 | `error_out_of_memory_tv` / `_device` + `playback_try_other_quality` | This stream needs more memory than this TV has. A different quality may work. | code · format | This hardware: stream too big |
| `DecoderList` refuses the video track | P13 | `error_too_big_tv` / `_device` | This video is too big for this TV to play. | format | This hardware |
| No first frame within the limit, not counting time spent waiting for data | P14 | `error_no_first_frame_tv` / `_device` | This TV couldn't show this video. Try again, or pick something else. | format | This hardware, or a broken stream |
| Nothing played within the start-up limit (`PlaybackErrors.Stopped.START_UP_LIMIT`): 45 s from a stream being handed to the player, with a full 45 s again on coming back from another app; not for a recording still being written; no step down to another Quality, and no restart by itself (#463). A finished NAS recording has its own row below | C3 | `error_timed_out` | Your provider stopped responding. It may be busy, so try again in a moment. | StartUpLimit | Provider's: took the connection and sent nothing |
| A live channel's stream ended (the provider closed the connection cleanly, or an HLS playlist gained `EXT-X-ENDLIST`) and ended again after two restarts by itself, 1.5 s apart (`PlaybackErrors.Stopped.STREAM_ENDED`). Playing again in between doesn't reset the count; picking any channel, the same one included, Try again, coming back from another app, or ten minutes between endings does (#472). Not for films, episodes or recordings, where the end is the end | P15 | `error_live_ended` | This channel stopped. Try again, or pick another channel. | StreamEnded | Provider's: another device took the connection, a session limit, or the channel went off air |
| A finished recording on the NAS (`smb://`) couldn't be read: no connection, timed out, dropped while playing, login refused, or any other I/O error but a missing file (`SmbDataSource` lets smbj's exceptions through, so they arrive as `ERROR_CODE_IO_UNSPECIFIED`); or nothing played within the start-up limit. Decoding, parsing and memory failures are worded as above (#475) | N1 | `sync_nas_failed` | Couldn't reach your NAS. Check it's on and the details in Recording settings are right. | code · format, or StartUpLimit | The NAS or the network: off, asleep, or Recording settings' details wrong |
| A finished recording's file isn't on the NAS: smbj's not-found statuses, which `SmbDataSource` reports as `ERROR_CODE_IO_FILE_NOT_FOUND`. No Try again, no restart by itself, and the load isn't retried (#475) | R1 | `error_recording_missing` | This recording's file isn't there any more. | code · format | Deleted from the NAS |
| A finished recording's file isn't on this device (`ERROR_CODE_IO_FILE_NOT_FOUND`). No Try again, no restart by itself, and the load isn't retried (#475) | R1 | `error_recording_missing` | This recording's file isn't there any more. | code · format | Deleted |
| A finished recording's file isn't on the USB drive (`ERROR_CODE_IO_FILE_NOT_FOUND`). Try again, since plugging the drive back in fixes it, but no restart by itself, and the load isn't retried (#475) | R2 | `error_recording_usb_missing` | Can't find this recording on your USB drive. Check it's plugged in, then try again. | code · format | Viewer's: the drive is unplugged, or the file was deleted |
| Any other Media3 code | P3 | `error_anything_else` | This didn't play. Try again, or pick something else. | code · format | Unknown |
| An add-on's torrent: nobody found sharing it within the engine's start-up limit (`TorrentFailure.NOBODY_SHARING`, 60 s from `TorrentEngine.start`, provisional; `TorrentDataSource` throws `TorrentFailedException`). A torrent has a longer start-up limit of its own, below, instead of the row above. Pick another stream has the Highlight, as for an add-on's link; Try again starts the torrent afresh; no restart by itself and no load retries (#670) | T1 | `error_torrent_nobody_sharing` | Nobody is sharing this torrent right now, so it can't play. Pick another stream. | NobodySharing · peers found | The torrent's: no one is sharing it any more |
| An add-on's torrent there's no room for: the film doesn't fit in the free space less what's kept back, and neither does the window kept of a bigger one (`TorrentFailure.NOT_ENOUGH_SPACE`, `TorrentSpace.plays`), found once its file list arrives and before anything is fetched; or the box filled up while it played. The picker greys the ones it knows have no room. As above for Pick another stream and Try again (#670, #698) | T2 | `error_torrent_no_space_tv` / `_device` | This TV is too full to play this torrent. Free up some space, then try again. | NotEnoughSpace · needs 1.0 GB free (the smaller of the film's and the window's need, plus the space kept free; once it's playing, the film's need if it's kept whole and the window's if not) | Viewer's: storage nearly full |
| An add-on's torrent that found people but not its file list within the start-up limit (`TorrentFailure.START_TIMED_OUT`). As above (#670) | T3 | `error_torrent_timed_out` | This torrent found people sharing it, but didn't start in time. Try again, or pick another stream. | StartTimedOut · peers found | The torrent's: too few people, or slow ones |
| An add-on's torrent that found people and its file list, but hadn't played within its start-up limit (`PlaybackErrors.Stopped.TORRENT_STALLED`): 3 minutes from being handed to the player, with a full 3 minutes again on coming back from another app. Stops the torrent. As above for Pick another stream and Try again (#708) | T3 | `error_torrent_timed_out` | This torrent found people sharing it, but didn't start in time. Try again, or pick another stream. | TorrentStalled | The torrent's: too few people, or slow ones |
| An add-on's torrent on a device the engine can't run on: below Android 8.0, or an ABI the APK doesn't carry (`TorrentFailure.UNSUPPORTED_DEVICE`, ADR 0012). Pick another stream, but no Try again (#670) | T4 | `error_torrent_unsupported` | Torrents need Android 8.0 or later to play. Pick a stream that isn't a torrent. | UnsupportedDevice · API level or the linkage error | This hardware: Fire OS 6, or an x86 emulator |
| An add-on's torrent that the engine itself stopped with an error (`TorrentFailure.ENGINE_ERROR`). As for nobody sharing (#670) | T5 | `error_torrent_failed` | The torrent stopped with a fault of its own. Try again, or pick another stream. | EngineError · the engine's message | The torrent or the engine |
| `Playable.Failure.TORRENTS_OFF`: an add-on's torrent asked for while the Torrents switch is off, such as a route kept from before it was turned off (#670) | T6 | `error_torrents_off` | Torrents are off. Turn them on in Settings, Add-ons, to play these. | TorrentsOff | The viewer's choice |
| `Playable.Failure.LINK_REFUSED`: the Stalker portal answered `create_link` with no link, with an error status, or turned the MAC down | P16 | `playback_link_refused` | Your provider didn't give a link for this channel. Try refreshing your provider in Settings. | LinkRefused | Provider's portal |
| `Playable.Failure.UNREACHABLE`: the Stalker portal couldn't be reached (`UnknownHostException`, `ConnectException`, `NoRouteToHostException`) or stopped responding (`InterruptedIOException`) when asked for a link, worded by `ErrorWording.networkSentenceOf` (#468) | C2, C3 | `error_cant_reach_tv` / `_device`, `error_timed_out` | Can't reach your provider. Check this TV is online and the address is right. / Your provider stopped responding. It may be busy, so try again in a moment. | exception type | Viewer's network, a wrong address, or the portal down |
| `Playable.Failure.NO_CATCHUP` | P17 | `playback_no_catchup` | Your provider doesn't offer catch-up, so past programmes can't be played. | NoCatchup | Provider's: playlists and portals have no catch-up |
| `Playable.Failure.GONE` | P18 | `error_gone` | This isn't on your provider any more. Try refreshing your provider in Settings. | Gone | Provider's: removed from the catalogue |
| `Playable.Failure.BAD_ADDRESS`: a catch-up whose provider address no longer parses, so no archive URL can be built (#497) | C7 | `error_bad_address` | That address doesn't look right. Check your provider's details in Settings. | BadAddress | Viewer's setup |
| Recording: storage missing (`RecordingStorage.Unavailable`) | R3 | `rec_error_usb_no_folder`, `rec_error_usb_unavailable` | There's no folder to record to. Pick one on your USB drive in Recording settings. / Can't find your USB drive. Plug it back in, then pick its folder again in Recording settings. | StorageUnavailable | Viewer's: drive or folder |
| Recording: no free file name (`… (999).ts` taken too, #354) | R4 | `rec_error_failed` | This recording stopped. Try recording it again. | IOException | Recording folder full of one name |
| Recording: any other exception | R4 | `rec_error_failed` | This recording stopped. Try recording it again. | exception type | Unknown |
| Recording: its whole window passed while Settee wasn't running (`RecordingEngine.rearmScheduled`, on launch, after a reboot or after an update) | R5 | `rec_error_missed` | This was missed because Settee wasn't running while it was on. | Missed | Device's: off, unplugged or force-stopped |
| Recording: its alarm came after its window ended (`RecordingService`) | R6 | `rec_error_missed_late` | This was missed because Android started it after it had ended. | MissedLate | Device's: Android delayed the alarm, usually without the alarms permission |
| Recording: still in progress when Settee starts again (`RecordingRepository.failInterrupted`, on a cold start, #474) | R7 | `rec_error_interrupted` | This recording stopped because Settee was closed while it was on. | Interrupted | Device's: the process was killed by an update installed anyway, low memory or a power cut |
| Recording, Failed or Cut short: this device's storage full (`StreamCapture.Ending.StorageFull`: a write failing with ENOSPC; no reconnecting, #473) | R8 | `rec_error_full_tv` / `_device` | This TV ran out of room for recordings. Delete some you've watched to make space. | StorageFull | Viewer's: storage full |
| Recording, Failed or Cut short: the USB drive full (as above, writing to the USB drive) | R8 | `rec_error_full_usb` | Your USB drive ran out of room. Delete some recordings to make space. | StorageFull | Viewer's: drive full |
| Recording, Failed or Cut short: the NAS full (as above, the share failing a write with STATUS_DISK_FULL) | R8 | `rec_error_full_nas` | Your NAS ran out of room. Delete some recordings or other files on it to make space. | StorageFull | Viewer's: NAS full |
| Recording, Failed or Cut short: the USB drive gone (`StreamCapture.Ending.StorageLost`: any other failed write to the USB drive; no reconnecting) | R3 | `rec_error_usb_unavailable` | Can't find your USB drive. Plug it back in, then pick its folder again in Recording settings. | StorageUnavailable | Viewer's: drive unplugged |
| Recording, Failed or Cut short: the NAS unreachable (as above, writing to the NAS) | N1 | `rec_error_nas_unreachable` | Couldn't reach your NAS. Check it's on and connected to your network. | NasUnreachable | The NAS, or the network |
| Recording, Failed or Cut short: this device's storage failing a write for anything but room | R4 | `rec_error_failed` | This recording stopped. Try recording it again. | exception type | The device's storage |
| Recording, Failed or Cut short: refused, five connections in a row getting nothing and one of them refused with HTTP 401, 403, 404, 429, 451 or 5xx, the last such status counting (`StreamCapture.Ending.Refused`); worded as playback words the status (`PlaybackErrors.describeHttpStatus`) | C1, P1, P2, C4, P4, C5, P3 | `error_http_401`, `error_http_403`, `error_http_404`, `error_http_429`, `error_http_451`, `error_http_5xx`, `error_anything_else` | As the HTTP rows above | HTTP n | As the HTTP rows above |
| Recording, Failed or Cut short: no link, the last of five connections getting nothing having had none to connect to (`StreamCapture.Ending.NoLink`) | P16, P18, C2, C3 | As the `Playable.Failure` rows above | As the `Playable.Failure` rows above | LinkRefused, Gone, or the exception type for an unreachable portal | As the `Playable.Failure` rows above |
| Recording, Failed or Cut short: the channel stopped, five connections in a row answered and sent nothing (`StreamCapture.Ending.StreamStopped`), or its end came with nothing written; also one failed before reasons were stored | R9 | `rec_error_channel_stopped` | The channel stopped sending video, which is usually at your provider's end. Check it plays in Live TV. | ChannelStopped (none for one from before) | Provider's stream, usually |
| Recording, Failed: stopped by hand (or by Android stopping the service) before anything came; one stopped after something came is plain Recorded, with no reason | R10 | `rec_error_stopped_early` | This was stopped before anything was recorded. | Stopped | Viewer's: stopped it |
| Recordings: deleting a NAS recording failed (unreachable, wrong login, refused); the row stays | N1 | `rec_delete_failed_nas` | Couldn't delete this from your NAS. Check it's on, then try deleting it again. | exception type | The NAS, or the network |
| Recordings: deleting a USB or on-device recording failed; the row stays | R11 | `rec_delete_failed` | Couldn't delete this recording. Try deleting it again. | exception type; StorageUnavailable, with `rec_error_usb_unavailable`'s sentence, when the USB drive is gone | The drive |

The external player's toast can't hold `ErrorMessage`, so it shows the sentence with the detail on the
line under it.

### Before playing

A film's or show's page says so before Play is pressed, rather than as an error after (#181). These
aren't `ErrorMessage`s and have no detail line.

| Trigger | String key | Sentence | Whose end, likely cause |
|---|---|---|---|
| None of the title's Versions plays here (only 4K ones on a 1080p Stick) | `vod_cant_play_tv` / `_device` | This TV can't play 4K | This hardware: Play is off |
| Only Versions in another language play here | `vod_language_title`, `vod_language_body_tv` / `_device` | Only in German here. This TV can't play a version in your language. | This hardware, or the provider's shelves: Play asks first |

### Notices over the picture

`StreamGuard` says these over the picture in both players when playback hit a limit of this hardware
but carries on, so they aren't `ErrorMessage`s: no detail line, nothing to press, and gone after 5 s
(`StreamGuard.NOTICE_MILLIS`), or sooner when an error takes their place or the viewer moves on. With no
other Quality to move to, the video failures end in the error rows above instead (`error_too_big_tv`,
`error_no_first_frame_tv`). Each Quality's name is the provider's or Settee's label
for it, as the Quality picker shows it.

| Trigger | String key | Sentence | Whose end, likely cause |
|---|---|---|---|
| A Quality this hardware can't play (`DecoderList` refuses its video, or no first frame comes) moves down to the next (`StreamGuard.steppedDown`); or a film or episode starts on a lower Version because this hardware can't play the one asked for (`VodQualities`) | `player_stepped_down_tv` / `_device` | This TV can't play 4K. Playing 1080p instead. | This hardware |
| As above, the Quality moved to has no name | `player_stepped_down_lower_tv` / `_device` | This TV can't play 4K. Playing a lower quality instead. | This hardware |
| As above, the Quality moved from has no name | `player_stepped_down_unnamed_tv` / `_device` | This TV can't play that quality. Playing another instead. | This hardware |
| No audio track this hardware can play, nor FFmpeg's decoder (#685: AC-3, E-AC-3, DTS and TrueHD now play through it, mixed to stereo, so this is for sound even it can't decode), while the player has sound on (not the muted previews), on a film or episode with a lower Quality to move to (`PlayerController.Request.stepsForSound`; a channel keeps its picture instead) | `player_stepped_down_for_sound_tv` / `_device` | This TV can't play this audio format (AC-4), so another version is playing. If your TV or soundbar supports it, turning on surround sound in its settings may help. | This hardware, or surround sound off on the TV or soundbar |
| As above, on a channel or with no lower Quality: the picture plays on without sound, said once per stream | `player_no_sound_tv` / `_device` | This TV can't play this audio format (AC-4). If your TV or soundbar supports it, turning on surround sound in its settings may help. | This hardware, or surround sound off on the TV or soundbar |

## Film and show pages

Drawn by `GoneDetail` (`ui/vod`) in place of the page, with Back highlighted (#495). A panel that's slow
with a title's details isn't an error: Details always draw from the row as stored, and fill in when it
answers (#757). A show with no episodes stored waits on a skeleton Episode List until its fetch ends; a
fetch that times out reads as one in [Show page episodes](#show-page-episodes).

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| A film or show page opened for a title no longer in the catalogue (`Opened.Gone`), from a Home row, the back stack or a restored app | P18 | `error_gone` | This isn't on your provider any more. Try refreshing your provider in Settings. | Gone | Provider's: a refresh removed it |

## Provider connection

A failed Catalogue Refresh, adding a provider (`Outcome.AddFailed`, also on the phone's channel
manager page) and the provider's Test button. `ErrorWording.ofProvider` words them, except a channel
list too big for memory, which is about this hardware and worded by `ErrorWording.ofHardware`.

Every refresh, whatever triggered it, saves each provider's channel-list failure on its row
(`Source.lastRefreshFailure`, as `ViewerError.stored`), and a later refresh that works clears it
(#464). Movies and shows failing don't count. A saved failure shows:

- under its provider's row in Settings › Providers, with Refresh again;
- on Home's banner, above the first shelf, for an enabled provider whose failure only the viewer can
  fix (`Problem.viewersToFix`): `LoginRejected`, `AccountInactive`, `BadAddress`, `NotAPanel`, HTTP 401 or 403. One provider shows its name
  and the sentence, several a count, never the detail line. Network drops, timeouts and 5xx don't
  raise it, since the next refresh usually clears them;
- in Live TV's empty state, titled `guide_load_failed_title_named` with the provider's name, when
  there are no channels at all.

Test connection on an M3U playlist fetches its address, with the provider's User-Agent, and reads only
its first 16 KB (#469): an HTTP or network failure is worded by the rows below, so a 404 is
`error_test_failed` with HTTP 404 on the detail line, and an answer that isn't a playlist is
`error_playlist_empty`. A test that passes says what it found, from `test_ok_*`, worded on the TV
(`TestOutcomeWording`) and sent to the phone's channel manager as the same sentence.

The refresh row in Settings › Providers reads Refreshing and then the result line, which points to
Providers (`refresh_done_with_provider_problems`), Guide settings (`refresh_done_with_problems`) or
both (`refresh_done_with_provider_and_guide_problems`), by what failed.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| `UnknownHostException`, `ConnectException`, `NoRouteToHostException`; for a Stalker portal, from any request, the handshake included when no address of the portal answered at all (a `StalkerException` carrying it as its cause, #468) | C2 | `error_cant_reach_tv` / `_device` | Can't reach your provider. Check this TV is online and the address is right. | exception type | Viewer's network, or a wrong address |
| `InterruptedIOException` (timeouts), Stalker's as above | C3 | `error_timed_out` | Your provider stopped responding. It may be busy, so try again in a moment. | exception type | Provider's |
| Xtream `auth: 0` (`Problem.LOGIN_REJECTED`), HTTP 401 or 403 | C1 | `error_login` | Your provider didn't accept your login. Check your provider's details in Settings. | LoginRejected, or HTTP 401/403 | Viewer's login |
| Xtream account not Active (`Problem.ACCOUNT_INACTIVE`) | C6 | `error_account_inactive` | Your provider says this account isn't active. Check with them, then try again. | AccountInactive | Provider's: expired or disabled |
| Not a valid address (`Problem.BAD_ADDRESS`) | C7 | `error_bad_address` | That address doesn't look right. Check your provider's details in Settings. | BadAddress | Viewer's setup |
| Saving or testing an Xtream provider whose guide address isn't a web address, even with `http://` added in front of one typed without a scheme (`Problem.BAD_GUIDE_ADDRESS`, #505): it's refused on the provider form, on the TV or the phone's setup page, rather than saved and passed over for the panel's own guide | G4 | `settings_guide_bad_address` | That isn't a web address. Check it's typed as the guide's link shows it, such as example.com/guide.xml. | BadGuideAddress | A typing slip |
| Xtream address answered with a web page, or 404 for `player_api.php` (`Problem.NOT_A_PANEL`): the provider's website, the wrong port, or a Wi-Fi sign-in page | C8 | `error_not_a_panel` | That address didn't answer like an IPTV provider. Check the address and port in your provider's details, or sign in to your Wi-Fi if it asks. | NotAPanel, or NotAPanel · HTTP 404 | Viewer's setup, or the network |
| Portal refused the MAC, or none set (`Problem.DEVICE_REFUSED`): an address of the portal answered the handshake without a token, or every address answered with a status that isn't 429 or 5xx (404s: a wrong URL) | C9 | `error_device_refused` | Your provider didn't accept these details. Check your provider's details in Settings. | DeviceRefused | Viewer's setup, or the portal |
| HTTP 429; for a Stalker portal, also when no address answered the handshake but one answered 429, or the channel list did after a second handshake | C4 | `error_http_429` | Your provider is getting too many requests from this device. Wait a minute, then try again. | HTTP 429 | Provider's rate limit |
| HTTP 5xx, Stalker's as for 429 (#468) | C5 | `error_http_5xx` | Your provider is having problems. That's at their end, so try again later. | HTTP 5xx | Provider's server |
| Provider answered with no channels (for a Stalker portal, a channel list it sent empty; one that couldn't be read is Anything else) | C10 | `error_no_channels` | Your provider sent no channels. Your account may not have any yet, so check with them. | NoChannels | Provider's: no package |
| Channel list too big for memory (`OutOfMemoryError` while syncing) | C12 | `error_channel_list_memory_tv` / `_device` | Your provider's channel list needs more memory than this TV has. | OutOfMemory | This hardware: list too big |
| Playlist with no channels | C11 | `error_playlist_empty` | There are no channels at that address. Check it's the link your provider gave you. | NoChannels | Viewer's setup |
| Test finding no `#EXTM3U` or `#EXTINF` at the start of the address's answer (`Problem.NOT_A_PLAYLIST`) | C11 | `error_playlist_empty` | There are no channels at that address. Check it's the link your provider gave you. | NotAPlaylist | Viewer's setup: a web page or the wrong link |
| Adding a provider: the row couldn't be saved, or wasn't there once it was | C17 | `refresh_save_failed` | Could not save source. | none | This device's database |
| Anything else while downloading | C13 | `error_catalogue` | Couldn't load your provider's channels. Try again in a moment. | exception type, or HTTP status | Unknown |
| Test button, anything else, including a playlist address answering 404 | C14 | `error_test_failed` | Couldn't connect to your provider with these details. Check them and try again. | exception type, or HTTP status | Unknown, or a wrong playlist link |
| The guide with no channels and no failure saved on a provider | C13 | `guide_load_failed_desc` | Try again in a moment, or check your provider's details in Settings. | none | Unknown |

## Show page episodes

A show's page asks each of its Versions' panels for `get_series_info` when it opens
(`VodViewModel.openShow`). When no Version has episodes stored afterwards, it says so in the
episodes' place, as an error only when every Version's fetch failed: one that answered, even with
nothing in it, means there's no error to show. Stored episodes always show instead of either. `ErrorWording.ofProvider` words
the failure of the opened Version, or of the first other one, so a timeout, a rejected login, a 429 or
a 5xx read as in [Provider connection](#provider-connection). Under it, Try again asks every panel again.
A show kept from an add-on (#672) asks TMDB instead of a panel, so its failure, a timeout included, is
always `vod_episodes_failed` worded by `ErrorWording.of`, with the exception type as its detail: no
sentence about "your provider" fits a show that has none.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| Every fetch failed with nothing more specific (an empty or broken reply, any other HTTP status) | C15 | `vod_episodes_failed` | Couldn't load the episodes of this series. Try again in a moment. | exception type, or HTTP status | Provider's |
| Every fetch failed, the opened Version's by timing out (`SocketTimeoutException`, the client's own limit), with no episodes stored (#757) | C3 | `error_timed_out` | Your provider stopped responding. It may be busy, so try again in a moment. | SocketTimeout | Provider's: slow |
| A fetch answered, but no Version has episodes (a plain line, not an error, and no Try again) | none | `vod_no_episodes` | Your provider hasn't added any episodes of this series. | none | Provider's: none listed yet |
| The same, for a show kept from an add-on, whose episodes TMDB lists (#672) | none | `vod_no_episodes_addons` | No episodes of this show are listed yet. | none | TMDB's: none aired or listed yet |

## Movies and Shows lists

An Xtream provider's movies and its shows are separate downloads, and either can fail while the other
arrives. Whatever fetched it (opening the tab, Setup's Movies or Shows step, a periodic or manual
refresh), a failed list is kept per provider in `CatalogueRefresh.State.vodFailures` until a later
download of that list works. When nothing of that kind is stored from any provider, the tab shows the
first enabled provider's failure under "Couldn't load your movies" (`vod_movies_load_failed`) or
"Couldn't load your shows" (`vod_shows_load_failed`), with Try again, which downloads again however
often it has this run, and Provider setup, which opens that provider's form. Stored titles always show
instead, with no error. `ErrorWording.ofProvider` words the failure, so a timeout, a rejected login, a
429 or a 5xx read as in [Provider connection](#provider-connection).

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| Movies' list or categories failed with nothing more specific (a reply that won't parse, any other HTTP status) | C16 | `error_movies_list` | Your provider's list of movies didn't come through. Try again in a moment. | exception type, or HTTP status | Provider's |
| Shows' list or categories failed with nothing more specific | C16 | `error_shows_list` | Your provider's list of shows didn't come through. Try again in a moment. | exception type, or HTTP status | Provider's |
| The list downloaded with nothing in it (a plain line, not an error, and no Try again) | none | `vod_no_movies_provider` / `vod_no_shows_provider` | Your provider hasn't sent any movies yet. | none | Provider's: none in the account |

## Setup

Setup's finished screen names each step that didn't load, the guide, movies or shows, with
`ErrorMessage` under the summary (#477). A login that fails never gets there: the provider form says
why, as in [Provider connection](#provider-connection). Each step carries its failure on
`CatalogueRefresh.StepDone.failure`. Movies and shows Setup fetched itself, and a guide pass that
threw, are worded by `ErrorWording.ofProvider` with the step's own sentence as the fallback, so a
timeout, a rejected login, a 429 or a 5xx read as in Provider connection, and anything else says
Settee will try again. A guide whose every feed failed shows the first feed's failure, worded as in
[Guides](#guides). Movies and shows another download was already fetching show that download's
failure, as in [Movies and Shows lists](#movies-and-shows-lists).

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| The guide failed with nothing more specific (a pass that threw) | G1 | `setup_failed_guide` | The TV guide didn't load. Settee will try again on the next refresh. | exception type, or none | Unknown |
| Movies failed with nothing more specific (a reply that won't parse, any other HTTP status) | C16 | `setup_failed_movies` | Movies didn't load. Settee will try again on the next refresh, or when you open Movies. | exception type, or HTTP status | Provider's |
| Shows failed with nothing more specific | C16 | `setup_failed_shows` | Shows didn't load. Settee will try again on the next refresh, or when you open Shows. | exception type, or HTTP status | Provider's |
| A movie or show list too big for memory (`OutOfMemoryError` while saving it) | C12 | `error_channel_list_memory_tv` / `_device` | Your provider's channel list needs more memory than this TV has. | OutOfMemory | This hardware: list too big |

## Guides

A guide feed's failure is stored on its row (`ViewerError.stored`) and shown in Guide settings, never
in Home's banner. A guide the viewer added has no provider behind it, so its sentences never say "your
provider"; the provider's own guide (`xmltv.php`) is worded as the provider is (see Providers above), with
`error_guide` where that table falls back.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| Own guide answers 404, 410, 401 or 403 | G2 | `error_not_a_guide` | That address isn't a guide. Check it's the right link, or sign in to your Wi-Fi if it asks. | HTTP status | The viewer's: a wrong or dead link |
| Any guide answers 200 with something other than XMLTV (a web page, plain text, JSON) | G2 | `error_not_a_guide` | (as above) | NotAGuide | The viewer's: an expired share link, a host's landing page, a Wi-Fi sign-in page |
| Own guide saved with an address that isn't a web address (before entry checked it) | G2 | `error_not_a_guide` | (as above) | GuideAddress | The viewer's: a mistyped address |
| Own guide answers any other status (429, 5xx, …) | G1 | `error_guide` | Couldn't download this guide. Try again in a moment. | HTTP status | The feed's server |
| Provider's guide answers 401/403, 429, 5xx | C1, C4, C5 | `error_login`, `error_http_429`, `error_http_5xx` | (as in Providers) | HTTP status | The provider's |
| Downloaded, no programmes | G3 | `error_guide_empty` | This guide downloaded, but had no programmes in it. Check it's the right link. | NoProgrammes | The feed's |
| Any other exception | G1 | `error_guide` | Couldn't download this guide. Try again in a moment. | exception type · HTTP status | The feed's server, or the network |

A playlist can list several guides, all kept as its provider's one guide feed (#505). The feed fails, with
the first guide's reason from the table above, only when none of them gives programmes. One that fails
beside one that works shows nothing: the feed shows the programme count it got, and the failed address
reaches only the log (`EpgRepository`, the guide's number in the list and the detail). That's deliberate:
the viewer has a working guide, can't fix the playlist's list, and a problem shown for a guide that works
would only worry them.

Guide settings' address entry adds `http://` to an address typed without a scheme, and won't save one
that still isn't a web address: the entry window stays open with `settings_guide_bad_address` ("That
isn't a web address. Check it's typed as the guide's link shows it, such as example.com/guide.xml.").

## Settings

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| Device sync: wrong code (HTTP 401) | D1 | `sync_wrong_code` | That code doesn't match the one on the other device. Check it and try again. | Refused · HTTP 401 | Viewer's typing |
| Device sync: anything else | D2 | `sync_receive_failed` | Couldn't get anything from the other device. Check it's still sharing, then try again. | exception type · HTTP status | The other device, or the network |
| Sharing: no network (`ServerProblem.NO_NETWORK`) | D3 | `sync_share_no_network_tv` / `_device` | This TV isn't on a network, so it can't share. Connect it, then try again. | none | Viewer's network |
| Sharing: socket wouldn't open | D4 | `sync_share_failed_tv` / `_device` | Couldn't start sharing on this TV. Try again in a moment. | exception type | This hardware |
| Sharing: timed out | D5 | `sync_share_timed_out` | Sharing stopped after waiting a while. Start again when you're ready. | none | Nobody connected |
| Sharing: too many wrong codes | D6 | `sync_share_too_many_codes` | Sharing stopped after too many wrong codes. Start again to get a new one. | none | The other device's typing |
| NAS sync: not set up | N2 | `sync_nas_needs_setup` | Set up your NAS under Settings → Recording first, then come back here. | none | Viewer's setup |
| NAS sync, Sync now's or the one a launch runs when automatic sync is on: any exception. Kept (`LastNasSync`, as what happened, worded when shown), so Your devices shows it in place of its note until a later sync works, while automatic sync is on and a NAS is set up (#484) | N1 | `sync_nas_failed` | Couldn't reach your NAS. Check it's on and the details in Recording settings are right. | exception type | The NAS, or the network |
| NAS sync worked, but another device's file on the NAS wouldn't read or decode (half-written, damaged, or from a newer Settee). Kept like a failure, until a sync reads every file (#485) | N3 | `sync_nas_unreadable` (plurals) | Couldn't read what another device saved on your NAS. Sync again in a moment, or update Settee on it. | the first file's exception type | The other device's file |
| Recording settings' Test connection (also the channel manager page's) | N1 | `recset_status_failed` | Couldn't connect to your NAS. Check it's on and these details are right. | exception type | The NAS, or its details |
| Recording settings, Save recordings to: USB, or the USB folder row, on a device with no system folder picker (a Fire TV Stick: launching it throws `ActivityNotFoundException`). Shown as that row's note, Save recordings to's when USB isn't the target, which stays as it was (#486) | R12 | `recset_usb_no_picker_tv` / `_device` | This TV can't choose a folder on a USB drive. Record to this TV or your NAS instead. | exception type | This hardware: no folder picker |
| Recording settings: a USB folder was picked, but Android wouldn't keep access to it (`takePersistableUriPermission` failed). The target isn't switched to USB, so later recordings don't all fail with `rec_error_usb_unavailable`; shown as the row's note, as above (#486) | R13 | `recset_usb_not_kept` | Couldn't keep access to that folder. Pick it again, or pick another folder on your USB drive. | exception type | The storage provider offering no lasting access |
| Pairing, the channel manager: no network, wouldn't start, timed out, too many codes | D3, D4, D5, D6 | `pairing_no_network_tv` / `_device`, `pairing_failed_tv` / `_device`, `pairing_timed_out`, `pairing_too_many_codes`, `manager_no_network_tv` / `_device`, `manager_failed_tv` / `_device`, `manager_timed_out`, `manager_too_many_codes` | As sharing, for pairing or the channel manager | exception type when one was behind it | As sharing |
| Phone's setup page opened from outside the TV's local network (HTTP 403, plain text) | D7 | `pairing_phone_local_only` | Only a phone on the same network as your TV can open this page. | none | Phone on mobile data, or another network |
| The phone's typed address (setup or Manage on phone or laptop) mistyped: the right length but not this session's code. A page in the TV's language with its privacy note, HTTP 404 | D1 | `pairing_phone_address_wrong_title`, `pairing_phone_address_wrong_body` | That address didn't work. Check the address against the one on the TV and try again. | none | Viewer's typing |
| The phone's typed address after 10 wrong ones: switched off for the session, while the QR code still works. A page as above | D6 | `pairing_phone_address_off_title`, `pairing_phone_address_off_body` | That address has stopped working. Too many wrong addresses were tried, so it's switched off. Use the camera to scan the QR code on the TV instead. | none | Viewer's typing, or someone guessing |
| A phone asking setup or the channel manager for a path it doesn't serve, or anything once it's closed (HTTP 404, plain text) | none | `pairing_phone_not_found` | There's nothing at this address. | none | A stale or mistyped address |
| A request to setup or the channel manager that arrived cut off (HTTP 400, plain text; the manager page words it as `manager_page_not_saved`) | none | `pairing_phone_bad_request` | Not all of that arrived. Try sending it again. | none | The network |
| Phone's setup page: sent without an address | D8 | `pairing_phone_missing_address` | Add your provider's address, then send it again. | none | Viewer's typing |
| Phone's setup page: wrong code | D1 | `pairing_phone_wrong_code` (plurals) | That code doesn't match the one on your TV. 4 tries left. | none | Viewer's typing |
| Phone's setup page: fifth wrong code | D6 | `pairing_phone_too_many_title`, `pairing_phone_too_many_body` | Too many wrong codes. Start setting up from your phone again on the TV to get a new code. | none | Viewer's typing, or someone guessing |
| Phone's setup page: the provider's channels didn't load | As Provider connection | As Provider connection | The TV's sentence, with its detail line under it | As Provider connection | As Provider connection |
| Parental lock: a wrong PIN in Enter your PIN, shown as its fourth digit goes in (`PinCheck.Wrong`). Counted once per entry, however often it's checked (#503) | none | `settings_parental_wrong_pin` | That isn't the PIN. Try again. | none | Viewer's typing |
| Parental lock: a wait after five wrong PINs in a row (`AppSettings.pinWaitRunningUntil`, `PinLockout`): 1 minute, doubling with each later wait, up to 60. Kept across restarts; nothing typed is checked until it ends, and the right PIN, removing the PIN or setting a new one starts the count again (#503) | none | `settings_parental_pin_wait` (plural) | Too many wrong PINs. Try again in 4 minutes. | none | Someone guessing the PIN |
| Update check couldn't reach a release (`Outcome.CouldNotCheck`) | U1 | `about_check_failed` | Couldn't check for updates. Try again later. | HTTP status, EmptyReply, NoApk, or exception type | GitHub, the network, or a release missing its APK |
| Update download failed | U2 | `update_failed_tv` / `_device` | Couldn't download the update. Check this TV is online, then try again. | exception type | The network |
| Diagnostics: the database wouldn't open or answer | X1 | `diagnostics_database_failed` | Settee couldn't read its database, so these numbers are missing. | exception type | This device's storage, or a damaged database |
| Diagnostics: one table couldn't be counted (the others still are) | X1 | `diagnostics_table_failed` | Couldn't count this table, so part of the database may be damaged. | exception type | A damaged table |
| Diagnostics: storage couldn't be measured | X2 | `diagnostics_storage_failed` | Settee couldn't measure its storage. | exception type | This device's storage |
| Diagnostics: memory couldn't be measured | X2 | `diagnostics_memory_failed` | Settee couldn't measure its memory. | exception type | This device |
| Diagnostics: the list of opens or errors couldn't be read | X3 | `diagnostics_log_failed` | Settee couldn't read what it noted down, so this list is missing. | exception type | A damaged file in `filesDir/diagnostics` |
| Diagnostics: saving a report with no NAS set up | N2 | `sync_nas_needs_setup` | Set up your NAS under Settings → Recording first, then come back here. | none | Viewer's setup |
| Diagnostics: saving a report to the NAS failed | N1 | `sync_nas_failed` | Couldn't reach your NAS. Check it's on and the details in Recording settings are right. | exception type | The NAS, or the network |

## Channel manager page

The page a phone or laptop opens from Manage on phone or laptop (`pairing/ManagerPage`), served by the
TV (`ManagerServer`). Its failures are worded on the TV from these strings, in the app's language, and
shown on the page as a toast (or in place of a list that didn't load), with the status as its detail
line. The page tells a request nothing answered (the browser's fetch rejected) from one the TV answered
with something other than OK. A manager the TV closed, after 30 minutes unused or when the viewer left
the pane, takes its socket with it, so the page sees nothing answer, and its sentence covers both that and
the wifi. Each opening of the manager has a new code (token), so reloading an old page only gets refused:
both sentences send the viewer back to the TV for a new code. A change the TV failed with an exception is
answered 500 rather than dropped (#488).

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| Nothing answered: the manager closed on the TV, the TV is off, or the phone is on another network | D9 | `manager_page_unreachable` | Couldn't reach the TV. Check you're on the same Wi-Fi. If the channel manager closed, open Manage on phone or laptop on the TV again and scan the new code. | none | The manager closed, or the network |
| HTTP 403: a token that isn't this session's, from a page left open before the manager was opened again | D9 | `manager_page_closed` | The TV closed the channel manager. Open Manage on phone or laptop on the TV again and scan the new code. | HTTP 403 | The manager closed |
| A change (favourite, hide, rename, reorder, saving NAS details, adding a provider) answered with any other status (400, 404, 500) | D10 | `manager_page_not_saved` | The TV didn't save that change. Try again. | HTTP status | The TV, or a request cut off |
| Recording's or a provider's Test answered with any status but 403 (nothing is saved by a test) | D11 | `manager_page_not_tested` | The TV couldn't run that test. Try again. | HTTP status | The TV, or a request cut off |
| Categories or a category's channels answered with any status but 403 | D12 | `manager_page_not_loaded` | The TV couldn't send this list. Reload this page to try again. | HTTP status | The TV |
| Recording: Save without the NAS's address or share | D8 | `manager_page_nas_required` | Add your NAS's address and share, then save again. | none | Viewer's typing |
| Add a provider or Test, checked on the page: no address | D8 | `manager_page_url_required` | Enter the provider's address. | none | Viewer's typing |
| Add a provider or Test, checked on the page: an Xtream login without its username or password | D8 | `manager_page_login_required` | Enter the username and password. | none | Viewer's typing |
| Add a provider or Test, checked on the page: a Stalker portal without its MAC address | D8 | `manager_page_mac_required` | Enter the device address your provider gave you for this portal. | none | Viewer's typing |
| Add a provider or Test: a detail its kind needs left out, checked again on the TV | D8 | `manager_page_provider_required` | Fill in every detail this kind of provider needs, then try again. | none | Viewer's typing |
| Recording's Test connection failing, when the TV's answer leaves out its sentence | N1 | `recset_status_failed` | As Settings | none | As Settings |
| A provider's Test failing, when the TV's answer leaves out its sentence | C14 | `error_test_failed` | As Provider connection | none | As Provider connection |

Testing the NAS or a provider and adding a provider otherwise show the TV's own sentence and detail line:
see Settings and Provider connection.

## Add-ons

Worded by `ErrorWording.ofAddon` from the `AddonFailure` `StremioClient` (or, for an address, `AddonRepository`)
throws. In Settings › Add-ons, inside the address window, which stays open with what was typed, when an
address couldn't be added (a `stremio://` link or an address without a scheme is read as `https://`, and
`manifest.json` is added when it's missing); on the phone's page from that window's QR code, where the same
sentence and detail sit above the refused address, left in its box to correct; and in a film's Add-on sources
picker, or an episode's (from its options on the show's page), drawn by
`AddonStreamPicker` from `AddonStreams`, which asks each add-on on its own and lists streams as they arrive.
Once every add-on has answered with no stream, the picker shows the first failure with a Try again that asks
them again if any add-on couldn't be reached, or else says "No streams found from your add-ons for this title."
(an empty state, not an error: no detail line). When any add-on offered a stream, the failing ones stay quiet.
TMDB not answering also gets Try again; a film or show TMDB can't match to IMDb gets its own sentence, without
one, since asking again won't change it. An episode is asked by its show's IMDb id plus season and episode, so
its lookup sentences name the show. An add-on that answers 404 for a title's streams has nothing for it, not a failure.
Torrents an add-on offers are listed after its links. While the Torrents switch in Settings › Add-ons
(`AppSettings.torrentsEnabled`, off until turned on) is off, they're greyed and passed over by the Highlight,
with one quiet line under the list saying why (no detail line: nothing failed); on, they play like any other
row, and their failures are in Playback. On, the ones there's too little free space for are greyed the same
way, with a line saying how much they need (#698). Off, only the line about turning it on shows.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| No answer: unknown host, refused, no route (`AddonFailure.Unreachable`) | A1 | `error_addon_cant_reach_tv` / `_device` | Can't reach the add-on. Check this TV is online and the address is right. | exception type | Viewer's network, or a mistyped host |
| Timed out (`Unreachable` from a `SocketTimeoutException` or other `InterruptedIOException`) | A2 | `error_addon_timed_out` | The add-on stopped responding. It may be busy, so try again in a moment. | exception type | The add-on's server |
| A 5xx (`AddonFailure.Http`) | A3 | `error_addon_trouble` | The add-on is having problems. That's at its end, so try again later. | HTTP status | The add-on's server |
| Any other status but 2xx (a 404 for the manifest, a 401 or 403 from a personalised address), a web page or anything else that isn't JSON, or JSON with no `id` or `name` (`AddonFailure.NotAnAddon`) | A4 | `error_not_an_addon_tv` / `_device` | That address didn't give an add-on. Check it's the manifest.json link, and that this TV's internet doesn't need you to sign in first. | NotAnAddon · HTTP 404 (status when there was one) | The address or the key in it, or Wi-Fi asking to sign in |
| Settings only: what was typed can't be a web address, such as a space in it or a scheme other than http, https or stremio; nothing is asked (`AddonFailure.BadAddress`) | A5 | `error_addon_bad_address` | That isn't a web address. Check what you typed for a mistake. | BadAddress | A typing slip |
| Add-on sources only: TMDB answered but has no IMDb id for the film, so no add-on was asked (`VodViewModel.addonStreams`) | A6 | `error_addon_no_match` | Your add-ons can't look this film up, as it has no match on IMDb. | NoImdbMatch | The film's listing, or TMDB not knowing it |
| Add-on sources only: torrent rows listed while the Torrents switch is off | T6 | `error_torrents_off` | Torrents are off. Turn them on in Settings, Add-ons, to play these. | none | The viewer's choice |
| Add-on sources only, with the switch on: torrent rows that don't fit, on a box without room for the window either. One whose size nobody said stays pickable | none | `vod_addon_needs_space` | This device needs 1.0 GB free to play the greyed torrents. | none | Viewer's: storage nearly full |
| Add-on sources only: TMDB, which turns the film into an IMDb id, didn't answer, so no add-on was asked (`AddonFailure.NoLookup`) | A7 | `error_addon_lookup_tv` / `_device` | Couldn't look this film up to ask your add-ons. Check this TV is online, then try again. | exception type | Viewer's network, or TMDB |
| An episode's Add-on sources only: TMDB answered but has no IMDb id for the show (`VodViewModel.addonStreams`) | A6 | `error_addon_no_match_show` | Your add-ons can't look this show up, as it has no match on IMDb. | NoImdbMatch | The show's listing, or TMDB not knowing it |
| An episode's Add-on sources only: TMDB, which turns the show into an IMDb id, didn't answer (`AddonFailure.NoLookup`) | A7 | `error_addon_lookup_show_tv` / `_device` | Couldn't look this show up to ask your add-ons. Check this TV is online, then try again. | exception type | Viewer's network, or TMDB |

## OpenSubtitles

Worded by `ErrorWording.ofOpenSubtitles`. In the film and episode players' OpenSubtitles results (searching and picking), the note an automatic download leaves over the picture, Settings › OpenSubtitles, Setup's OpenSubtitles step and the phone's sign-in page. An automatic download that fails never stops playback: it shows only as the note. In Settings › OpenSubtitles, a signed-in account whose allowance check fails shows the failure under Signed in as, in place of the downloads left; when it's `TokenRejected`, a Sign in again row follows, which opens the username window with the saved username filled in, then the password window.

| Trigger | Code | String key | Sentence | Detail | Whose end, likely cause |
|---|---|---|---|---|---|
| No results, or none in the language and kind an automatic download wants (`OpenSubtitlesFailure.NoResults`) | B1 | `error_opensubtitles_none` | OpenSubtitles has no subtitles for this yet. | NoResults | Nobody's: nothing uploaded for the title |
| No answer (`Unreachable` with no status) | B2 | `error_opensubtitles_unreachable_tv` / `_device` | Can't reach OpenSubtitles. Check this TV is online, then try again. | exception type | Viewer's network |
| Any other status, 401, 406 and Settee's key being turned down aside (`Unreachable` with a status) | B3 | `error_opensubtitles_trouble` | OpenSubtitles is having problems. That's at their end, so try again later. | HTTP status | OpenSubtitles' server, or its rate limit (429) |
| OpenSubtitles turned down Settee's own key (HTTP 403 with `{"message":"You cannot consume this service"}`; any other 403 is `Unreachable`), or answered HTTP 401 to a request that carried no token (a search, or a download while not signed in), where only the key went. Sign-in gives the 403 too, not `SignInRejected`: the key is checked before the username and password | B4 | `error_opensubtitles_key_rejected` | OpenSubtitles isn't accepting Settee right now. Your account is fine: this needs an update to Settee. | KeyRejected · HTTP 403 (or 401) | Settee's build: a malformed or revoked built-in key |
| Daily download limit, not signed in (HTTP 406) | B5 | `error_opensubtitles_limit_anonymous` | That's today's 5 free subtitles used. Sign in to OpenSubtitles in Settings for more. | DownloadLimit · HTTP 406 | The anonymous allowance for this address |
| Daily download limit, signed in (HTTP 406) | B6 | `error_opensubtitles_limit_account`, or `error_opensubtitles_limit_account_unknown` when no reset time came back | That's today's OpenSubtitles downloads used. More from 00:00. (local time of `reset_time_utc`, on the device's 12- or 24-hour clock) | DownloadLimit · HTTP 406 | The account's own allowance |
| Wrong username or password (HTTP 401 from `/login`) | B7 | `error_opensubtitles_sign_in` | OpenSubtitles didn't accept that username or password. Check them and try again. | SignInRejected · HTTP 401 | Viewer's typing |
| Token expired or invalid (HTTP 401 to a request that carried the token), and signing in again with the saved password failed | B8 | `error_opensubtitles_token_tv` / `_device` | OpenSubtitles signed this TV out. Sign in again in Settings. | TokenRejected | A changed password, or a closed account |
| A subtitle downloaded but couldn't be kept because storage is full (`OpenSubtitlesFailure.NotSaved` whose write failed with errno ENOSPC). The download is already spent | B9 | `error_opensubtitles_not_saved_tv` / `_device` | There's no room on this TV to keep that subtitle. Free up some space, then try again. | NotSaved · exception type | This TV's storage |
| A subtitle downloaded but couldn't be kept for any other reason (`NotSaved` without ENOSPC): the write was refused or failed, or the file is over the Downloaded Subtitles' 20 MB cap. The download is already spent | B10 | `error_opensubtitles_not_kept_tv` / `_device` | This TV couldn't keep that subtitle. Try again, or pick a different one. | NotSaved · exception type | This TV, or that file |
| OpenSubtitles accepted the sign-in, but the Keystore wouldn't seal the password to keep it (`OpenSubtitlesFailure.SignInNotSaved`). Nothing is kept | B11 | `error_opensubtitles_sign_in_not_saved_tv` / `_device` | OpenSubtitles accepted the sign-in, but this TV couldn't save it. Restart this TV, then sign in again. | SignInNotSaved · exception type | This TV's Keystore |
| Settings › OpenSubtitles or Setup's step: phone server no network, wouldn't start, timed out | D3, D4, D5 | `pairing_no_network_tv` / `_device`, `pairing_failed_tv` / `_device`, `pairing_timed_out` | As pairing | exception type when one was behind it | As pairing |
