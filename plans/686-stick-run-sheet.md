# #686 prototype: run sheet for the Stick

Throwaway build on `prototype/686-torrent-window` (never merged). A file bigger than the room plays
through a window (ADR 0013): 256 MiB ahead, 256 MiB behind, re-added when the file outgrows it.
A torrent that fits plays exactly as before. It needs at least 1,088 MiB of room (free space less
512 MiB) or torrents are refused as today.

## Install (the `.pr` copy only; never touch `uk.neutraltone.settee`)

From Terminal.app, so adb can reach the Stick:

    adb kill-server && adb connect <stick-ip>:5555
    adb install -r app/build/outputs/apk/release/app-release.apk

## Before playing

    adb shell df /data
    adb shell uname -r
    adb shell mount | grep ' /data '

The last two settle whether hole punching is an option (kernel 4.1+ and ext4 or f2fs).

## Play

In "Settee Release", pick a well-shared 1080p film whose size is bigger than `df`'s free space less
512 MiB. The picker should now offer it. In a second Terminal tab:

    adb logcat -v time -s 'TorrentWindow:*' 'TorrentEngine:*' > ~/686-window.log

Play it straight through past the point where it would have run out (free space ÷ about 1 MB/s
for 1080p is roughly minutes before that point), then once skip back by more than five minutes.
Alongside, `tools/perf/stick_baseline.py` (or watch for buffering) gives the stalls.

## What the log says

- `Windowed: file … room … need …`: it chose a window.
- `Disk: held … file on disk … free …` every 10 s: on-disk use should level off, not climb.
- `Re-add N: kept pieces …, copied X MiB in Y ms, P peers saved`: the copy time.
- `Re-add N: removed after … ms, added back after … ms`: the gap without a torrent.
- `Re-add N: first piece … ms after adding back`: the gap until data flows again. **The number.**
- `Re-add N: K peers 5 s after adding back`: did the saved peers come back.
- `Skip back into a freed part`: the skip back, fetched again.
- `FASTRESUME_REJECTED` or `FILE_ERROR`: libtorrent didn't trust the window. That's a finding.

## Record on #686

Free space before, kernel and `/data` filesystem, file size, each re-add's copy time and gap,
whether playback stalled at a re-add, whether on-disk use stayed under the room, and how long the
skip back waited.
