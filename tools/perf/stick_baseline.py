#!/usr/bin/env python3
"""
Measures how Settee performs on a Fire TV Stick, over adb. The method and results are in
docs/PERFORMANCE.md. Prints JSON, and never prints raw adb output, so nothing a provider
sent can end up in a pasted result.

Arrow presses go to the remote's own input device with sendevent, not through `adb shell input`,
which starts a JVM for every call: that took 0.77-1.18 s on the Stick, swamping what's being
measured and making a realistic pace or a held key impossible. SELECT and BACK are the exception,
sent with `input keyevent` (see KEY_EVENTS).

Run highlight and scroll with the app already on the screen being measured:

    tools/perf/stick_baseline.py highlight --label home-rows --keys 'RIGHT*10,LEFT*10'

cold-start, refresh and home start the app themselves. None of them runs against the real install,
uk.neutraltone.settee. `<command> --help` says how refresh and home time what they time.
"""

import argparse
import collections
import json
import os
import re
import statistics
import subprocess
import sys

# Linux key codes, sent with sendevent.
SCANCODES = {"UP": 103, "DOWN": 108, "LEFT": 105, "RIGHT": 106}
# Sent with `input keyevent` instead: on the Stick (AFTSS, Fire OS 7) Settee ignores KEY_SELECT (353)
# and KEY_ENTER (28) from sendevent, though the remote's keylayout maps 353 to DPAD_CENTER, while the
# arrows work. BACK goes the same way to be safe. `input` spends ~1 s starting a JVM and injects the
# key at the end of its run, so a time from a SELECT starts at a clock read just after it returns.
KEY_EVENTS = {"SELECT": "KEYCODE_DPAD_CENTER", "BACK": "KEYCODE_BACK"}
KEYS = [*SCANCODES, *KEY_EVENTS]
# The arrows as key events, for screens reached by the keys rather than timed from them. The remote
# drops its Bluetooth link after a few idle minutes and only a real press brings it back, which a
# 30-minute refresh run always outlasts, so refresh and home don't use it.
ARROW_EVENTS = {key: f"KEYCODE_DPAD_{key}" for key in SCANCODES}
REMOTE = "Amazon Fire TV Remote"
# The viewer's own install: measuring restarts the app and refreshes its catalogue, so never that.
REAL_INSTALL = "uk.neutraltone.settee"
NO_INPUT_TIME = 9223372036854775807
# CLOCK_MONOTONIC in ns, the clock framestats uses; `date` only reads the wall clock.
CLOCK = "head -3 /proc/timer_list | tail -1;"
# USER_HZ, the unit of /proc/<pid>/stat's CPU times: 100 on every Android kernel.
TICKS_PER_SECOND = 100


def parse_keys(pattern):
    """'RIGHT*2,LEFT' -> ['RIGHT', 'RIGHT', 'LEFT']"""
    keys = []
    for part in pattern.split(","):
        name, _, count = part.strip().partition("*")
        if name not in KEYS or (count and not count.isdigit()):
            raise argparse.ArgumentTypeError(f"not a key pattern: {part!r}; keys are {', '.join(KEYS)}")
        keys += [name] * int(count or 1)
    return keys


def parse_frames(text):
    """Frames from every window in `gfxinfo framestats` that Android didn't mark as skipped."""
    frames = []
    for section in text.split("---PROFILEDATA---")[1::2]:
        lines = section.strip().splitlines()
        if not lines:
            continue
        columns = lines[0].split(",")
        for line in lines[1:]:
            row = dict(zip(columns, line.split(",")))
            if int(row["Flags"]) == 0:
                frames.append(
                    {
                        "oldest_input": int(row["OldestInputEvent"]),
                        "completed": int(row["FrameCompleted"]),
                    }
                )
    return frames


def input_response(frames, pressed):
    """
    (ms from the key press to the first frame that saw it finishing, timed from the clock?)

    OldestInputEvent is the time on the key event itself, so it needs no timing of the
    injection, which adds tens of ms. But a press that draws nothing leaves its time waiting
    for the next frame, so anything older than this press falls back to the clock read just
    before it, a slight overestimate. Either way it stops at the Stick: the remote's radio and
    the TV's own lag aren't in it.
    """
    for frame in frames:
        if 0 < frame["oldest_input"] < NO_INPUT_TIME:
            start = max(frame["oldest_input"], pressed)
            return (frame["completed"] - start) / 1_000_000, frame["oldest_input"] < pressed
    return None, False


def parse_summary(text):
    """The app-wide block of `gfxinfo`, which comes before the same stats for each window."""
    app_wide = text.split("Profile data in ms")[0]

    def number(label):
        found = re.search(rf"^{label}: ?(\d+)", app_wide, re.MULTILINE)
        return int(found.group(1)) if found else None

    janky = re.search(r"^Janky frames: \d+ \(([\d.]+)%\)", app_wide, re.MULTILINE)
    histogram = re.search(r"^HISTOGRAM: (.*)$", app_wide, re.MULTILINE)
    buckets = re.findall(r"(\d+)ms=(\d+)", histogram.group(1)) if histogram else []
    drawn = [int(ms) for ms, count in buckets if int(count) > 0]
    return {
        "frames": number("Total frames rendered"),
        "janky_percent": float(janky.group(1)) if janky else None,
        "p50_ms": number("50th percentile"),
        "p90_ms": number("90th percentile"),
        "p95_ms": number("95th percentile"),
        "p99_ms": number("99th percentile"),
        "worst_ms": max(drawn) if drawn else None,
        "missed_vsync": number("Number Missed Vsync"),
        "high_input_latency": number("Number High input latency"),
        "slow_ui_thread": number("Number Slow UI thread"),
        "slow_bitmap_uploads": number("Number Slow bitmap uploads"),
        "slow_draw_commands": number("Number Slow issue draw commands"),
        "deadline_missed": number("Number Frame deadline missed"),
    }


def parse_displayed_ms(text, package):
    """Android's own first-frame time, from a line like 'Displayed <package>/<activity>: +1s234ms'."""
    found = re.search(rf"Displayed {re.escape(package)}/\S+: \+(?:(\d+)s)?(?:(\d+)ms)?", text)
    if not found:
        return None
    return int(found.group(1) or 0) * 1000 + int(found.group(2) or 0)


def parse_phases(text):
    """
    A refresh's phase lines (#718, docs/PERFORMANCE.md), by phase and, for one provider's phase, its
    place in the refresh: 'channels 1', 'guide'. Settee's own time is ms less waited_ms;
    series-rules has no waited_ms, as the journey has ended, so all of it is Settee's own. outcome is
    ok, failed (the refresh carried on), threw or cancelled (it stopped there); a build from before
    outcomes were logged only logged phases that went ok.
    """
    phases = {}
    for line in text.splitlines():
        if "CatalogueRefresh" not in line or "phase=" not in line:
            continue
        fields = dict(part.split("=", 1) for part in line[line.index("phase=") :].split() if "=" in part)
        name = fields["phase"] if fields.get("provider", "all") == "all" else f"{fields['phase']} {fields['provider']}"
        ms = int(fields["ms"])
        waited = int(fields["waited_ms"]) if "waited_ms" in fields else None
        phases[name] = {
            "kind": fields.get("kind"),
            "ms": ms,
            "waited_ms": waited,
            "own_ms": ms - (waited or 0),
            "outcome": fields.get("outcome", "ok"),
        }
    return phases


# A phase that ended the refresh: nothing is logged after it.
STOPPED = ("threw", "cancelled")

DRAWN = re.compile(r"^\s*(\d+)\.(\d+)\s.*?\sDrawn\s*: screen=(\S+) drawn=(\S+)", re.MULTILINE)


def parse_drawn(text):
    """
    When each screen first drew what a measurement waits for, from the app's Drawn lines as
    `logcat -v monotonic` gives them (docs/PERFORMANCE.md), in ns on the clock /proc/timer_list reads,
    by 'screen what': 'home first-row', 'movies suggestions'.
    """
    marks = {}
    for seconds, fraction, screen, what in DRAWN.findall(text):
        at = int(seconds) * 1_000_000_000 + int(fraction.ljust(9, "0")[:9])
        marks.setdefault(f"{screen} {what}", at)
    return marks


def mark_ms(output, screen, what):
    """How long after the output's first clock reading the app said screen had drawn what, or None."""
    at = parse_drawn(output).get(f"{screen} {what}")
    return (at - clock_readings(output)[0]) / 1_000_000 if at is not None else None


def cpu_ticks(stat):
    """
    utime plus stime, fields 14 and 15 of /proc/<pid>/stat, in clock ticks. Counted from after the
    name's closing bracket, since the name itself can hold spaces and brackets.
    """
    fields = stat[stat.rindex(")") + 2 :].split()
    # fields[0] is field 3, state.
    return int(fields[11]) + int(fields[12])


def cpu_seconds(samples, start_ns, end_ns):
    """CPU time the app used between the first sample at or after start_ns and the last at or before end_ns."""
    inside = [sample for sample in samples if start_ns <= sample["at_ns"] <= end_ns]
    if len(inside) < 2:
        return None
    return (inside[-1]["ticks"] - inside[0]["ticks"]) / TICKS_PER_SECOND


def busy_after_s(samples, ended_ns, below_cores, quiet_s):
    """
    Seconds from ended_ns to the start of the first stretch of at least quiet_s in which the app used
    less than below_cores of CPU between every pair of samples, or None if the samples ran out first.
    """
    later = [sample for sample in samples if sample["at_ns"] >= ended_ns]
    quiet_since = None
    for before, after in zip(later, later[1:]):
        seconds = (after["at_ns"] - before["at_ns"]) / 1_000_000_000
        cores = (after["ticks"] - before["ticks"]) / TICKS_PER_SECOND / seconds
        if cores >= below_cores:
            quiet_since = None
            continue
        if quiet_since is None:
            quiet_since = before["at_ns"]
        if after["at_ns"] - quiet_since >= quiet_s * 1_000_000_000:
            return (quiet_since - ended_ns) / 1_000_000_000
    return None


def clock_readings(text):
    return [int(found) for found in re.findall(r"^now at (\d+) nsecs", text, re.MULTILINE)]


def spread(values):
    """Median and range of the runs that gave an answer, or None if none did."""
    present = [value for value in values if value is not None]
    if not present:
        return None
    return {"median": statistics.median(present), "min": min(present), "max": max(present)}


def commit():
    """The commit of this checkout, which the build being measured should have come from."""

    def git(*args):
        here = os.path.dirname(os.path.abspath(__file__))
        return subprocess.run(["git", "-C", here, *args], capture_output=True, text=True).stdout.strip()

    head = git("rev-parse", "--short=8", "HEAD")
    return f"{head}-dirty" if head and git("status", "--porcelain", "--untracked-files=no") else head or None


def median_of(values):
    present = [value for value in values if value is not None]
    return statistics.median(present) if present else None


# Before every start, not just the first: a refresh run is long enough for the screensaver to come on,
# and the press that ends it would be swallowed, sending the rest of the keys to the wrong rows.
WAKE = "input keyevent KEYCODE_WAKEUP;sleep 1;"


def pause(ms):
    return f"sleep {ms / 1000:g};"


def press(device, key, hold_ms=0):
    """A key on the remote at device, or, with no device, as a key event."""
    if key in KEY_EVENTS:
        return f"input keyevent {KEY_EVENTS[key]};"
    if device is None:
        return f"input keyevent {ARROW_EVENTS[key]};"
    code = SCANCODES[key]
    held = pause(hold_ms) if hold_ms else ""
    return (
        f"sendevent {device} 1 {code} 1;sendevent {device} 0 0 0;{held}"
        f"sendevent {device} 1 {code} 0;sendevent {device} 0 0 0;"
    )


def press_keys(device, keys, gap_ms):
    return "".join(press(device, key) + pause(gap_ms) for key in keys)


class Stick:
    def __init__(self, adb, serial, package):
        self.adb = [adb, *(["-s", serial] if serial else [])]
        self.package = package

    def shell(self, script):
        command = [*self.adb, "shell", script]
        return subprocess.run(command, check=True, capture_output=True, text=True).stdout

    def remote(self):
        """Its event number changes, so it's looked up by name."""
        found = re.search(rf'add device \d+: (\S+)\n\s+name:\s+"{REMOTE}"', self.shell("getevent -pl"))
        if not found:
            sys.exit(f'No input device named "{REMOTE}" on this device.')
        return found.group(1)

    def start(self, settle_s):
        """
        Starts the app from stopped, on Home: its process id, or None and the log's kill lines for it if
        it had gone by the end of settle_s. A 1 GB Stick's low-memory killer can take it while it starts.
        """
        lines = self.shell(
            f"{WAKE}am force-stop {self.package};sleep 2;logcat -c;am start -n {self.package}/app.opentv.MainActivity >/dev/null;"
            f"sleep {settle_s};pidof {self.package} || logcat -d -s ActivityManager:I | grep -F {self.package} | grep -i kill;true"
        ).strip().splitlines()
        if lines and lines[0].strip().isdigit():
            return lines[0].strip(), []
        return None, lines

    def describe(self):
        package = self.shell(f"dumpsys package {self.package}")
        version = re.search(r"versionName=(\S+)", package)
        dexopt = re.search(r"\[status=([^\]]+)\]", package)
        return {
            "model": self.shell("getprop ro.product.model").strip(),
            "fire_os": self.shell("getprop ro.build.version.name").strip(),
            "package": self.package,
            "version": version.group(1) if version else None,
            # A debuggable build runs far slower, so a result must say which it came from.
            "debuggable": "DEBUGGABLE" in package,
            "dexopt": dexopt.group(1) if dexopt else None,
        }


def measure_highlight(stick, args):
    device = stick.remote()
    settle = pause(args.gap_ms)
    response = []
    no_frame = without_input_time = timed_from_clock = 0
    keys = args.keys
    for key in keys:
        # Each press is reset and read on its own: framestats only holds the last 120 frames.
        output = stick.shell(
            f"dumpsys gfxinfo {stick.package} reset >/dev/null;{CLOCK}"
            f"{press(device, key)}{settle}"
            f"dumpsys gfxinfo {stick.package} framestats"
        )
        frames = parse_frames(output)
        answer, from_clock = input_response(frames, clock_readings(output)[0])
        if answer is not None:
            response.append(answer)
            timed_from_clock += from_clock
        elif frames:
            without_input_time += 1
        else:
            no_frame += 1
    return {
        "label": args.label,
        "device": stick.describe(),
        "presses": len(keys),
        "response_ms": response,
        "median_ms": statistics.median(response) if response else None,
        "worst_ms": max(response) if response else None,
        "no_frame": no_frame,
        "frames_without_input_time": without_input_time,
        "timed_from_clock": timed_from_clock,
    }


def measure_scroll(stick, args):
    device = stick.remote()
    settle = pause(args.gap_ms)
    presses = "".join(press(device, key, args.hold_ms) + settle for key in args.keys)
    # The summary has no 120-frame limit, and reading framestats during a run would disturb it.
    script = f"dumpsys gfxinfo {stick.package} reset >/dev/null;{presses}dumpsys gfxinfo {stick.package}"
    runs = [parse_summary(stick.shell(script)) for _ in range(args.runs)]
    return {
        "label": args.label,
        "device": stick.describe(),
        "keys": len(args.keys),
        "gap_ms": args.gap_ms,
        "hold_ms": args.hold_ms,
        "runs": runs,
        "median_janky_percent": median_of(run["janky_percent"] for run in runs),
        "median_p95_ms": median_of(run["p95_ms"] for run in runs),
    }


def drawing_stopped(output):
    """When the last frame was drawn, from the first clock reading, and whether it was still drawing at the second."""
    clocks = clock_readings(output)
    last_frame = max((frame["completed"] for frame in parse_frames(output)), default=None)
    return {
        "drawing_stopped_ms": (last_frame - clocks[0]) / 1_000_000 if last_frame else None,
        # Then the time above is only the end of the wait, not when the screen settled.
        "still_drawing": bool(last_frame) and clocks[-1] - last_frame < 1_000_000_000,
    }


def cold_start(stick, settle_s):
    # `am start -W` gives up after 10 s, which a slow build passes, so the log is read instead.
    output = stick.shell(
        f"{WAKE}am force-stop {stick.package};sleep 2;logcat -c;{CLOCK}"
        f"am start -n {stick.package}/app.opentv.MainActivity >/dev/null;sleep {settle_s};"
        f"logcat -d -s ActivityManager:I | grep Displayed;logcat -d -v monotonic -s Drawn:I;{CLOCK}"
        f"dumpsys gfxinfo {stick.package} framestats"
    )
    return {
        "first_frame_ms": parse_displayed_ms(output, stick.package),
        "first_row_ms": mark_ms(output, "home", "first-row"),
        **drawing_stopped(output),
    }


def measure_cold_start(stick, args):
    runs = [cold_start(stick, args.settle_s) for _ in range(args.runs)]
    return {
        "device": stick.describe(),
        "settle_s": args.settle_s,
        "runs": runs,
        "median_first_frame_ms": median_of(run["first_frame_ms"] for run in runs),
        "median_drawing_stopped_ms": median_of(run["drawing_stopped_ms"] for run in runs),
    }


def open_tab(stick, device, tab, keys, gap_ms, settle_s):
    """
    Moves to a tab in the rail, then times from the press that selects it until its first row and its
    suggestions are drawn, by the app's Drawn lines, and until drawing stops.
    """
    output = stick.shell(
        f"{press_keys(device, keys, gap_ms)}logcat -c;dumpsys gfxinfo {stick.package} reset >/dev/null;"
        f"{press(device, 'SELECT')}{CLOCK}sleep {settle_s};{CLOCK}"
        f"logcat -d -v monotonic -s Drawn:I;dumpsys gfxinfo {stick.package} framestats"
    )
    return {
        "first_row_ms": mark_ms(output, tab, "first-row"),
        "suggestions_ms": mark_ms(output, tab, "suggestions"),
        **drawing_stopped(output),
    }


def measure_home(stick, args):
    device = None
    tabs = [(tab, keys) for tab, keys in (("movies", args.movies_keys), ("shows", args.shows_keys)) if getattr(args, tab)]
    runs = []
    for _ in range(args.runs):
        run = {"home": cold_start(stick, args.settle_s)}
        for index, (tab, keys) in enumerate(tabs):
            # Each tab from a fresh Home, so neither opens on what the other loaded.
            if index:
                cold_start(stick, args.settle_s)
            run[tab] = open_tab(stick, device, tab, keys, args.gap_ms, args.tab_settle_s)
        runs.append(kept(run))
    return {
        "catalogue": args.catalogue,
        "commit": commit(),
        "device": stick.describe(),
        "settle_s": args.settle_s,
        "runs": runs,
        "home_first_frame_ms": spread(run["home"]["first_frame_ms"] for run in runs),
        "home_first_row_ms": spread(run["home"]["first_row_ms"] for run in runs),
        **{
            f"{screen}_{mark}_ms": spread(run.get(screen, {}).get(f"{mark}_ms") for run in runs)
            for screen in ("movies", "shows")
            for mark in ("first_row", "suggestions")
        },
        **{
            f"{screen}_drawing_stopped_ms": spread(run.get(screen, {}).get("drawing_stopped_ms") for run in runs)
            for screen in ("home", "movies", "shows")
        },
    }


def kept(run):
    """Writes a finished run to stderr straight away, so a later run that crashes the script doesn't lose it."""
    print(json.dumps(run), file=sys.stderr, flush=True)
    return run


def started(stick, args):
    """Starts the app, up to start_attempts times: its process id, or None, and each failed start's kill lines."""
    failed = []
    for _ in range(args.start_attempts):
        pid, killed = stick.start(args.settle_s)
        if pid:
            return pid, failed
        failed.append(killed)
    return None, failed


def refresh_once(stick, args, device):
    pid, failed = started(stick, args)
    if not pid:
        return {"started": False, "failed_starts": failed}
    output = stick.shell(
        f"logcat -c;{press_keys(device, args.keys, args.gap_ms)}"
        f"{press(device, 'SELECT')}{CLOCK}cat /proc/{pid}/stat;{pause(args.gap_ms)}{press_keys(device, args.after_keys, args.gap_ms)}"
    )
    run = watch_refresh(stick, args, pid, sample(output, pid))
    return {**run, "failed_starts": failed} if failed else run


def measure_refresh(stick, args):
    device = None
    runs = [kept(refresh_once(stick, args, device)) for _ in range(args.runs)]
    names = list(dict.fromkeys(name for run in runs for name in run.get("phases", {})))
    return {
        "catalogue": args.catalogue,
        "commit": commit(),
        "device": stick.describe(),
        "busy_below_cores": args.busy_below,
        "quiet_s": args.quiet_s,
        "sample_s": args.sample_s,
        "runs": runs,
        "phases": {name: phase_summary([run.get("phases", {}).get(name) for run in runs]) for name in names},
        **{field: spread(run.get(field) for run in runs) for field in ("refresh_s", "busy_after_s", "cpu_s_refresh", "cpu_s_after")},
        "failed_starts": sum(len(run.get("failed_starts", [])) for run in runs),
    }


def phase_summary(runs):
    """A phase's times across the runs where it went ok, and how many runs ended it each way."""
    ok = [phase for phase in runs if phase and phase["outcome"] == "ok"]
    return {
        **{field: spread(phase[field] for phase in ok) for field in ("ms", "own_ms", "waited_ms")},
        "outcomes": dict(collections.Counter(phase["outcome"] for phase in runs if phase)),
    }


def sample(output, pid):
    """The clock and the app's CPU ticks, or None for the ticks once the process has gone."""
    stat = next((line for line in output.splitlines() if line.startswith(f"{pid} (")), None)
    return {"at_ns": clock_readings(output)[0], "ticks": cpu_ticks(stat) if stat else None}


def watch_refresh(stick, args, pid, pressed):
    """
    Samples the app's CPU time and the refresh's log lines every sample_s, from the press that started
    it until it has logged its last phase and the app has been quiet for quiet_s, or timeout_s is up.
    """
    samples = [pressed] if pressed["ticks"] is not None else []
    phases, channels, ended, busy = {}, [], None, None
    pressed = pressed["at_ns"]
    while True:
        output = stick.shell(
            f"sleep {args.sample_s:g};{CLOCK}cat /proc/{pid}/stat 2>/dev/null;"
            "logcat -d -s CatalogueRefresh:I EpgRepository:I"
        )
        now = sample(output, pid)
        if now["ticks"] is None:
            break
        at = now["at_ns"]
        samples.append(now)
        # Kept from every read, as a long refresh's early lines can leave logcat's ring buffer before it ends.
        phases.update(parse_phases(output))
        channels = re.findall(r"Matcher: \d+ of (\d+) channels", output)[-1:] or channels
        if ended is None and "catalogue-refresh" in phases:
            ended = at
        if ended is not None:
            busy = busy_after_s(samples, ended, args.busy_below, args.quiet_s)
        stopped = any(phase["outcome"] in STOPPED for phase in phases.values())
        done = busy is not None and "series-rules" in phases
        if stopped or done or at - pressed >= args.timeout_s * 1_000_000_000:
            break
    return {
        "phases": phases,
        # Seen to the sample: the line itself has no time on it.
        "refresh_s": (ended - pressed) / 1_000_000_000 if ended else None,
        "busy_after_s": busy,
        "cpu_s_refresh": cpu_seconds(samples, pressed, ended) if ended else None,
        "cpu_s_after": cpu_seconds(samples, ended, ended + int(busy * 1_000_000_000)) if busy is not None else None,
        "channels": int(channels[-1]) if channels else None,
        "app_stopped": now["ticks"] is None,
    }


REFRESH_HELP = """\
Starts the app from stopped, sends key events to Settings > Providers' "Fetch your providers'
lists again" row and presses it, then goes back to Home. Reads each phase's time from the refresh's
CatalogueRefresh log lines (docs/PERFORMANCE.md), and samples the app's CPU time, fields 14 and 15 of
/proc/<pid>/stat, every --sample-s.

The refresh counts as finished when its catalogue-refresh line appears, to within a sample. A phase
that threw or was cancelled ends the run there. A phase's times are the median of the runs where it
went ok; outcomes counts how each run's went. Busy after is
from then to the start of the first stretch of --quiet-s seconds (default 10) in which the app used less
than --busy-below cores (default 0.1, a tenth of one core) between every two samples. series-rules and
anything the matcher's writes set off, such as Home re-running its queries, fall in it.

A Stick with 1 GB can kill the app while it starts. A start that finds it gone is tried again, up to
--start-attempts, and the log's kill lines are kept in the run's failed_starts. Each run is written to
stderr as one line of JSON as soon as it ends, so a run that crashes the script doesn't take the
earlier ones with it.
"""


HOME_HELP = """\
Starts the app from stopped and times Home, from just before the start: Android's first frame, and
Home's first row drawn with its cards, by the app's Drawn line (docs/PERFORMANCE.md). With --movies or
--shows, each tab gets a cold start of its own, then the keys move to it in the rail and SELECT opens
it, timed from that press to its first row and to its Recommended or genre rows having their cards.
Those suggestion rows are Movies' and Shows', worked out once a tab opens; Home itself has none.

When the app stopped drawing is kept beside them, as a fallback for a build without the Drawn lines:
the last frame drawn, from framestats, which holds the last 120. It is only right while nothing else
draws, so no Live Preview, and artwork that fails rather than arrives late, as big_provider.py's does.
still_drawing says when the wait ran out first.
"""


def parser():
    top = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    top.add_argument("--adb", default="adb")
    top.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
    # A local release build's id (app/build.gradle.kts, isLocalRelease), which is what docs/PERFORMANCE.md
    # measures: the real release can't be built here, and a debug build is no guide.
    top.add_argument("--package", default="uk.neutraltone.settee.pr")
    commands = top.add_subparsers(dest="command", required=True)

    highlight = commands.add_parser("highlight", help="how quickly single presses draw")
    highlight.add_argument("--label", required=True)
    highlight.add_argument("--keys", required=True, type=parse_keys, help="for example 'RIGHT*10,LEFT*10'")
    highlight.add_argument("--gap-ms", type=int, default=1000, help="settling time after each press")
    highlight.set_defaults(measure=measure_highlight)

    scroll = commands.add_parser("scroll", help="frame timing across a run of presses")
    scroll.add_argument("--label", required=True)
    scroll.add_argument("--keys", required=True, type=parse_keys, help="end where it began, for example 'DOWN*10,UP*10'")
    scroll.add_argument("--gap-ms", type=int, default=250, help="pause after each press")
    scroll.add_argument("--hold-ms", type=int, default=0, help="keep each key down, so Android repeats it")
    scroll.add_argument("--runs", type=int, default=5)
    scroll.set_defaults(measure=measure_scroll)

    cold_start = commands.add_parser("cold-start", help="force-stops the app and starts it again")
    cold_start.add_argument("--runs", type=int, default=7)
    cold_start.add_argument("--settle-s", type=int, default=20, help="how long to wait for drawing to stop")
    cold_start.set_defaults(measure=measure_cold_start)

    refresh = commands.add_parser(
        "refresh",
        help="a full Catalogue Refresh from Settings: its phases, and how long the app stays busy afterwards",
        description=REFRESH_HELP,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    refresh.add_argument("--catalogue", required=True, help="what the provider serves, recorded with the result")
    refresh.add_argument("--runs", type=int, default=3)
    refresh.add_argument(
        "--settle-s",
        type=int,
        default=20,
        help="wait after starting the app, before the keys: Home must be ready, and a cold start also begins a guide download",
    )
    refresh.add_argument(
        "--keys",
        type=parse_keys,
        default="LEFT,DOWN*12,SELECT,RIGHT,DOWN*5",
        help="from Home's first highlight to Settings > Providers' refresh row, which SELECT then presses",
    )
    refresh.add_argument("--after-keys", type=parse_keys, default="BACK*2", help="after the refresh starts: back to Home")
    refresh.add_argument("--gap-ms", type=int, default=1500, help="pause after each key")
    refresh.add_argument("--sample-s", type=float, default=1, help="how often CPU time and the log are read")
    refresh.add_argument("--busy-below", type=float, default=0.1, help="cores: below this the app counts as quiet")
    refresh.add_argument("--quiet-s", type=int, default=10, help="how long it must stay quiet to count as done")
    refresh.add_argument("--timeout-s", type=int, default=1800, help="give up on a run after this long")
    refresh.add_argument("--start-attempts", type=int, default=3, help="starts to try when Android kills the app while it starts")
    refresh.set_defaults(measure=measure_refresh)

    home = commands.add_parser(
        "home",
        help="cold start to Home drawn, and optionally Movies and Shows from selecting their tab",
        description=HOME_HELP,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    home.add_argument("--catalogue", required=True, help="what the provider serves, recorded with the result")
    home.add_argument("--runs", type=int, default=5)
    home.add_argument("--settle-s", type=int, default=40, help="how long to wait for Home to stop drawing")
    home.add_argument("--movies", action="store_true", help="also time opening Movies")
    home.add_argument("--shows", action="store_true", help="also time opening Shows")
    home.add_argument("--movies-keys", type=parse_keys, default="LEFT,DOWN*2", help="from Home's first highlight to Movies in the rail")
    home.add_argument("--shows-keys", type=parse_keys, default="LEFT,DOWN*3", help="from Home's first highlight to Shows in the rail")
    home.add_argument("--gap-ms", type=int, default=1000, help="pause after each key on the way to a tab")
    home.add_argument("--tab-settle-s", type=int, default=20, help="how long to wait for a tab to stop drawing")
    home.set_defaults(measure=measure_home)
    return top


def main(argv=None):
    args = parser().parse_args(argv)
    if args.package == REAL_INSTALL:
        sys.exit(f"{REAL_INSTALL} is the real install, with a viewer's data. Measure the .pr build or the debug one.")
    stick = Stick(args.adb, args.serial, args.package)
    # The screensaver would swallow the first press.
    stick.shell("input keyevent KEYCODE_WAKEUP")
    print(json.dumps(args.measure(stick, args), indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
