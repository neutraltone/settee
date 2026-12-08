"""Runs the measuring script against a fake adb, with replies in the format a Stick gives."""

import contextlib
import io
import json
import os
import pathlib
import stat
import sys
import tempfile
import textwrap
import unittest

sys.path.insert(0, os.path.dirname(__file__))

import stick_baseline

PACKAGE = "uk.neutraltone.settee.pr"
SELECT = "input keyevent KEYCODE_DPAD_CENTER"
NO_INPUT = "9223372036854775807,0"
HEADER = (
    "Flags,IntendedVsync,Vsync,OldestInputEvent,NewestInputEvent,HandleInputStart,"
    "AnimationStart,PerformTraversalsStart,DrawStart,SyncQueued,SyncStart,IssueDrawCommandsStart,"
    "SwapBuffers,FrameCompleted,DequeueBufferDuration,QueueBufferDuration,"
)


def frame(completed_ms, input_ms=None, flags=0):
    times = NO_INPUT if input_ms is None else f"{input_ms * 1_000_000},{input_ms * 1_000_000}"
    start = (completed_ms - 10) * 1_000_000
    between = ",".join(["0"] * 7)
    return f"{flags},{start},{start},{times},{between},0,{completed_ms * 1_000_000},0,0,"


def framestats(*rows):
    return "\n".join(["---PROFILEDATA---", HEADER, *rows, "---PROFILEDATA---"]) + "\n"


def press_reply(*rows, pressed_ms=0):
    return f"now at {pressed_ms * 1_000_000} nsecs\n{framestats(*rows)}"


SUMMARY = textwrap.dedent(
    """\
    ** Graphics info for pid 1 [uk.neutraltone.settee.pr] **

    Stats since: 1533615777090ns
    Total frames rendered: 200
    Janky frames: 50 (25.00%)
    50th percentile: 14ms
    90th percentile: 32ms
    95th percentile: 48ms
    99th percentile: 97ms
    Number Missed Vsync: 11
    Number High input latency: 3
    Number Slow UI thread: 21
    Number Slow bitmap uploads: 2
    Number Slow issue draw commands: 8
    Number Frame deadline missed: 30
    HISTOGRAM: 5ms=0 14ms=150 97ms=49 300ms=1 650ms=0
    Profile data in ms:

    Window: uk.neutraltone.settee.pr/app.opentv.MainActivity
    Stats since: 1533615775705ns
    Total frames rendered: 999
    Janky frames: 999 (99.00%)
    """
)

GETEVENT = textwrap.dedent(
    """\
    add device 1: /dev/input/event4
      name:     "Amazon Fire TV Remote"
    add device 2: /dev/input/event3
      name:     "kcmouse"
    """
)

PACKAGE_DUMP = textwrap.dedent(
    """\
    Packages:
      Package [uk.neutraltone.settee.pr] (abc):
        versionName=0.4.0
        pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
    Dexopt state:
      [uk.neutraltone.settee.pr]
        path: /data/app/base.apk
          arm: [status=quicken] [reason=install]
    """
)

FAKE_ADB = """#!{python}
import json, sys
home = {home!r}
args = sys.argv[1:]
with open(home + "/calls.jsonl", "a") as log:
    log.write(json.dumps(args) + "\\n")
command = " ".join(args)
for needle, replies in json.load(open(home + "/rules.json")):
    if needle in command:
        sys.stdout.write(replies.pop(0) if len(replies) > 1 else replies[0])
        rules = json.load(open(home + "/rules.json"))
        for rule in rules:
            if rule[0] == needle:
                rule[1] = replies
        json.dump(rules, open(home + "/rules.json", "w"))
        break
"""


class FakeStick:
    """A fake adb: each rule is a command fragment and the replies it gives in turn."""

    def __init__(self, directory, rules):
        self.home = pathlib.Path(directory)
        all_rules = [
            ["getevent", [GETEVENT]],
            ["getprop ro.product.model", ["AFTSS\n"]],
            ["getprop ro.build.version.name", ["Fire OS 7.7.1.7\n"]],
            ["dumpsys package", [PACKAGE_DUMP]],
            *rules,
        ]
        (self.home / "rules.json").write_text(json.dumps(all_rules))
        self.adb = self.home / "adb"
        self.adb.write_text(FAKE_ADB.format(python=sys.executable, home=str(self.home)))
        self.adb.chmod(self.adb.stat().st_mode | stat.S_IEXEC)

    def calls(self):
        lines = (self.home / "calls.jsonl").read_text().splitlines()
        return [" ".join(json.loads(line)) for line in lines]


def run(stick, *args):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = stick_baseline.main(["--adb", str(stick.adb), "--serial", "stick", *args])
    assert code == 0
    return json.loads(out.getvalue())


class StickTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = directory.name

    def stick(self, *rules):
        return FakeStick(self.directory, list(rules))


class HighlightTest(StickTest):
    def test_response_runs_from_the_key_press_to_the_first_frame_that_saw_it(self):
        stick = self.stick(
            [
                "framestats",
                [
                    # An idle frame finishing first isn't the answer to the press.
                    press_reply(frame(1000), frame(1120, input_ms=1000), frame(1200)),
                    press_reply(frame(2100, input_ms=2000), frame(2150, input_ms=2010)),
                    press_reply(frame(3300, input_ms=3000)),
                ],
            ]
        )

        result = run(stick, "highlight", "--label", "home", "--keys", "RIGHT*2,LEFT", "--gap-ms", "1000")

        self.assertEqual(result["label"], "home")
        self.assertEqual(result["response_ms"], [120.0, 100.0, 300.0])
        self.assertEqual(result["median_ms"], 120.0)
        self.assertEqual(result["worst_ms"], 300.0)
        self.assertEqual(result["presses"], 3)

    def test_a_time_left_over_from_an_earlier_press_is_not_counted_against_this_one(self):
        # Seen on the Stick: a press that draws nothing leaves its time on the next frame,
        # which read as a 27.7 s response.
        stick = self.stick(["framestats", [press_reply(frame(30090, input_ms=2300), pressed_ms=30000)]])

        result = run(stick, "highlight", "--label", "home", "--keys", "UP", "--gap-ms", "1000")

        self.assertEqual(result["response_ms"], [90.0])
        self.assertEqual(result["timed_from_clock"], 1)

    def test_the_clock_is_read_before_the_press(self):
        stick = self.stick(["framestats", [press_reply()]])

        run(stick, "highlight", "--label", "home", "--keys", "DOWN", "--gap-ms", "1000")

        press = next(call for call in stick.calls() if "sendevent" in call)
        self.assertLess(press.index("/proc/timer_list"), press.index("sendevent"))

    def test_a_press_that_draws_nothing_is_counted_not_dropped(self):
        stick = self.stick(
            ["framestats", [press_reply(), press_reply(frame(1200)), press_reply(frame(3100, input_ms=3000))]]
        )

        result = run(stick, "highlight", "--label", "home", "--keys", "DOWN*3", "--gap-ms", "1000")

        self.assertEqual(result["response_ms"], [100.0])
        self.assertEqual(result["no_frame"], 1)
        self.assertEqual(result["frames_without_input_time"], 1)

    def test_frames_android_marked_as_skipped_do_not_count(self):
        stick = self.stick(["framestats", [press_reply(frame(1050, input_ms=1000, flags=1), frame(1100, input_ms=1000))]])

        result = run(stick, "highlight", "--label", "home", "--keys", "DOWN", "--gap-ms", "1000")

        self.assertEqual(result["response_ms"], [100.0])

    def test_each_press_is_a_real_key_down_and_up_on_the_remote_then_settles_before_reading(self):
        stick = self.stick(["framestats", [press_reply()]])

        run(stick, "highlight", "--label", "home", "--keys", "DOWN", "--gap-ms", "750")

        press = next(call for call in stick.calls() if "sendevent" in call)
        self.assertIn(
            "sendevent /dev/input/event4 1 108 1;sendevent /dev/input/event4 0 0 0;"
            "sendevent /dev/input/event4 1 108 0;sendevent /dev/input/event4 0 0 0;sleep 0.75;",
            press,
        )
        self.assertLess(press.index(f"gfxinfo {PACKAGE} reset"), press.index("sendevent"))
        self.assertLess(press.rindex("sendevent"), press.index(f"gfxinfo {PACKAGE} framestats"))

    def test_select_and_back_are_sent_as_key_events_not_scancodes(self):
        stick = self.stick(["framestats", [press_reply(), press_reply()]])

        run(stick, "highlight", "--label", "home", "--keys", "SELECT,BACK", "--gap-ms", "750")

        presses = [call for call in stick.calls() if "framestats" in call]
        self.assertIn("input keyevent KEYCODE_DPAD_CENTER;sleep 0.75;", presses[0])
        self.assertIn("input keyevent KEYCODE_BACK;sleep 0.75;", presses[1])
        self.assertNotIn("sendevent", "".join(presses))

    def test_the_result_says_what_was_measured(self):
        stick = self.stick(["framestats", [press_reply()]])

        result = run(stick, "highlight", "--label", "home", "--keys", "DOWN", "--gap-ms", "1000")

        self.assertEqual(
            result["device"],
            {
                "model": "AFTSS",
                "fire_os": "Fire OS 7.7.1.7",
                "package": PACKAGE,
                "version": "0.4.0",
                "debuggable": False,
                "dexopt": "quicken",
            },
        )

    def test_a_key_the_script_does_not_know_is_refused(self):
        stick = self.stick()

        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            run(stick, "highlight", "--label", "home", "--keys", "SIDEWAYS", "--gap-ms", "1000")


class ScrollTest(StickTest):
    def test_each_run_reports_the_stats_for_the_whole_app_not_a_window(self):
        stick = self.stick(["sendevent", [SUMMARY]])

        result = run(stick, "scroll", "--label", "guide", "--keys", "DOWN*2", "--gap-ms", "250", "--runs", "1")

        self.assertEqual(result["label"], "guide")
        self.assertEqual(
            result["runs"],
            [
                {
                    "frames": 200,
                    "janky_percent": 25.0,
                    "p50_ms": 14,
                    "p90_ms": 32,
                    "p95_ms": 48,
                    "p99_ms": 97,
                    "worst_ms": 300,
                    "missed_vsync": 11,
                    "high_input_latency": 3,
                    "slow_ui_thread": 21,
                    "slow_bitmap_uploads": 2,
                    "slow_draw_commands": 8,
                    "deadline_missed": 30,
                }
            ],
        )

    def test_it_summarises_across_runs(self):
        slower = SUMMARY.replace("Janky frames: 50 (25.00%)", "Janky frames: 90 (45.00%)").replace(
            "95th percentile: 48ms", "95th percentile: 80ms"
        )
        fastest = SUMMARY.replace("Janky frames: 50 (25.00%)", "Janky frames: 10 (5.00%)").replace(
            "95th percentile: 48ms", "95th percentile: 20ms"
        )
        stick = self.stick(["sendevent", [SUMMARY, slower, fastest]])

        result = run(stick, "scroll", "--label", "guide", "--keys", "DOWN", "--gap-ms", "250", "--runs", "3")

        self.assertEqual(len(result["runs"]), 3)
        self.assertEqual(result["median_janky_percent"], 25.0)
        self.assertEqual(result["median_p95_ms"], 48)

    def test_a_run_presses_at_the_given_pace_between_a_reset_and_the_reading(self):
        stick = self.stick(["sendevent", [SUMMARY]])

        run(stick, "scroll", "--label", "guide", "--keys", "DOWN,UP", "--gap-ms", "250", "--runs", "1")

        script = next(call for call in stick.calls() if "sendevent" in call)
        self.assertLess(script.index(f"gfxinfo {PACKAGE} reset"), script.index("1 108 1"))
        self.assertLess(script.index("1 108 0"), script.index("sleep 0.25;"))
        self.assertLess(script.index("sleep 0.25;"), script.index("1 103 1"))
        self.assertTrue(script.rstrip().endswith(f"dumpsys gfxinfo {PACKAGE}"))

    def test_holding_a_key_keeps_it_down_so_android_repeats_it(self):
        stick = self.stick(["sendevent", [SUMMARY]])

        run(stick, "scroll", "--label", "guide", "--keys", "DOWN", "--hold-ms", "3000", "--gap-ms", "500", "--runs", "1")

        script = next(call for call in stick.calls() if "sendevent" in call)
        self.assertLess(script.index("1 108 1"), script.index("sleep 3;"))
        self.assertLess(script.index("sleep 3;"), script.index("1 108 0"))


class ColdStartTest(StickTest):
    def launch(self, displayed, started_ms=5000, finished_ms=25000, *frames):
        return (
            f"now at {started_ms}000000 nsecs\n"
            f"{displayed}\n"
            f"now at {finished_ms}000000 nsecs\n"
            f"{framestats(*frames)}"
        )

    def test_it_reports_androids_first_frame_time_and_when_drawing_stopped(self):
        line = f"I ActivityManager: Displayed {PACKAGE}/app.opentv.MainActivity: +1s234ms"
        stick = self.stick(
            ["am start", [self.launch(line, 5000, 25000, frame(7000), frame(9500))]],
        )

        result = run(stick, "cold-start", "--runs", "1", "--settle-s", "20")

        self.assertEqual(
            result["runs"],
            [{"first_frame_ms": 1234, "first_row_ms": None, "drawing_stopped_ms": 4500.0, "still_drawing": False}],
        )

    def test_it_takes_the_median_of_its_runs(self):
        def line(time):
            return f"I ActivityManager: Displayed {PACKAGE}/app.opentv.MainActivity: {time} (total +9s)"

        stick = self.stick(
            [
                "am start",
                [
                    self.launch(line("+12s302ms"), 5000, 25000, frame(9000)),
                    self.launch(line("+900ms"), 5000, 25000, frame(7000)),
                    self.launch(line("+2s"), 5000, 25000, frame(8000)),
                ],
            ],
        )

        result = run(stick, "cold-start", "--runs", "3", "--settle-s", "20")

        self.assertEqual([r["first_frame_ms"] for r in result["runs"]], [12302, 900, 2000])
        self.assertEqual(result["median_first_frame_ms"], 2000)
        self.assertEqual(result["median_drawing_stopped_ms"], 3000.0)

    def test_a_screen_still_drawing_when_time_is_up_says_so(self):
        line = f"I ActivityManager: Displayed {PACKAGE}/app.opentv.MainActivity: +1s"
        stick = self.stick(["am start", [self.launch(line, 5000, 25000, frame(24900))]])

        result = run(stick, "cold-start", "--runs", "1", "--settle-s", "20")

        self.assertTrue(result["runs"][0]["still_drawing"])

    def test_another_apps_start_time_is_not_taken_for_ours(self):
        line = "I ActivityManager: Displayed com.amazon.tv.launcher/.Home: +800ms"
        stick = self.stick(["am start", [self.launch(line, 5000, 25000)]])

        result = run(stick, "cold-start", "--runs", "1", "--settle-s", "20")

        self.assertIsNone(result["runs"][0]["first_frame_ms"])

    def test_each_run_starts_from_a_stopped_app_with_a_clean_log(self):
        stick = self.stick(["am start", [self.launch("", 5000, 25000)]])

        run(stick, "cold-start", "--runs", "1", "--settle-s", "20")

        script = next(call for call in stick.calls() if "am start" in call)
        order = [f"am force-stop {PACKAGE}", "logcat -c", "/proc/timer_list", "am start", "sleep 20", "logcat -d"]
        positions = [script.index(step) for step in order]
        self.assertEqual(positions, sorted(positions))

    def test_each_run_wakes_the_stick_first_so_a_screensaver_does_not_swallow_a_press(self):
        stick = self.stick(["am start", [self.launch("", 5000, 25000)]])

        run(stick, "cold-start", "--runs", "2", "--settle-s", "20")

        starts = [call for call in stick.calls() if "am start" in call]
        self.assertEqual(len(starts), 2)
        for script in starts:
            self.assertLess(script.index("KEYCODE_WAKEUP"), script.index("am force-stop"))


PHASES = textwrap.dedent(
    """\
    --------- beginning of main
    I/CatalogueRefresh(12345): phase=channels provider=1 kind=xtream ms=41200 waited_ms=30100 outcome=ok
    I/CatalogueRefresh(12345): phase=movies-and-shows provider=1 kind=xtream ms=180400 waited_ms=150900 outcome=ok
    I/CatalogueRefresh(12345): phase=guide provider=all kind=xtream ms=80000 waited_ms=60000 outcome=ok
    I/CatalogueRefresh(12345): phase=matching provider=all kind=xtream ms=15000 waited_ms=0 outcome=ok
    I/CatalogueRefresh(12345): phase=catalogue-refresh provider=all kind=xtream ms=316600 waited_ms=241000 outcome=ok
    I/CatalogueRefresh(12345): phase=series-rules provider=all kind=xtream ms=1200 outcome=ok
    """
)


class PhaseLinesTest(unittest.TestCase):
    def test_each_phase_gives_its_time_and_settees_own_part_of_it(self):
        phases = stick_baseline.parse_phases(PHASES)

        self.assertEqual(
            phases["channels 1"], {"kind": "xtream", "ms": 41200, "waited_ms": 30100, "own_ms": 11100, "outcome": "ok"}
        )
        self.assertEqual(
            list(phases),
            ["channels 1", "movies-and-shows 1", "guide", "matching", "catalogue-refresh", "series-rules"],
        )

    def test_series_rules_has_no_wait_so_all_of_it_is_settees_own(self):
        phases = stick_baseline.parse_phases(PHASES)

        self.assertEqual(phases["series-rules"], {"kind": "xtream", "ms": 1200, "waited_ms": None, "own_ms": 1200, "outcome": "ok"})

    def test_fields_it_does_not_know_are_ignored_and_other_lines_are_skipped(self):
        text = (
            "I/EpgRepository(12345): Matcher: 10 of 20 channels have a working guide\n"
            "I/CatalogueRefresh(12345): phase=guide provider=all kind=m3u ms=900 waited_ms=100 rows=7\n"
        )

        self.assertEqual(
            stick_baseline.parse_phases(text),
            {"guide": {"kind": "m3u", "ms": 900, "waited_ms": 100, "own_ms": 800, "outcome": "ok"}},
        )

    def test_a_line_from_before_outcomes_were_logged_counts_as_ok(self):
        text = "I/CatalogueRefresh( 1): phase=guide provider=all kind=m3u ms=900 waited_ms=100\n"

        self.assertEqual(stick_baseline.parse_phases(text)["guide"]["outcome"], "ok")

    def test_a_phase_that_failed_or_threw_says_so(self):
        text = (
            "I/CatalogueRefresh( 1): phase=channels provider=1 kind=xtream ms=10 waited_ms=5 outcome=failed\n"
            "I/CatalogueRefresh( 1): phase=guide provider=all kind=other ms=20 waited_ms=5 outcome=threw\n"
        )

        phases = stick_baseline.parse_phases(text)

        self.assertEqual(phases["channels 1"]["outcome"], "failed")
        self.assertEqual((phases["guide"]["kind"], phases["guide"]["outcome"]), ("other", "threw"))

    def test_a_second_provider_is_kept_apart_from_the_first(self):
        text = (
            "I/CatalogueRefresh( 1): phase=channels provider=1 kind=xtream ms=10 waited_ms=5\n"
            "I/CatalogueRefresh( 1): phase=channels provider=2 kind=m3u ms=20 waited_ms=5\n"
        )

        self.assertEqual(list(stick_baseline.parse_phases(text)), ["channels 1", "channels 2"])


def stat_line(utime, stime, name="(uk.neutraltone.settee.pr)"):
    # pid comm state ppid pgrp session tty tpgid flags minflt cminflt majflt cmajflt utime stime cutime cstime ...
    return f"4242 {name} S 300 300 0 0 -1 1077952832 5000 0 20 0 {utime} {stime} 7 8 20 0 60 0 1234\n"


def samples(*ticks_per_second, start_s=0):
    """One sample a second, from start_s, with the CPU ticks used in each second before it (100 a second is a core)."""
    taken, total = [{"at_ns": start_s * 1_000_000_000, "ticks": 0}], 0
    for second, ticks in enumerate(ticks_per_second, start=1):
        total += ticks
        taken.append({"at_ns": (start_s + second) * 1_000_000_000, "ticks": total})
    return taken


class CpuTimeTest(unittest.TestCase):
    def test_cpu_time_is_user_plus_system_ticks_even_when_the_name_has_spaces(self):
        self.assertEqual(stick_baseline.cpu_ticks(stat_line(1500, 250)), 1750)
        self.assertEqual(stick_baseline.cpu_ticks(stat_line(10, 5, name="(a (b) c)")), 15)

    def test_cpu_seconds_between_two_times(self):
        taken = samples(100, 50, 50, 0)

        self.assertEqual(stick_baseline.cpu_seconds(taken, 1_000_000_000, 4_000_000_000), 1.0)

    def test_busy_after_runs_to_the_start_of_the_first_quiet_window_long_enough(self):
        # Ends at 2 s; busy until 6 s, then a 3 s dip that is too short, busy again, then quiet from 10 s.
        taken = samples(100, 100, 120, 110, 100, 100, 2, 2, 2, 90, 5, 5, 5, 5, 5, 5)

        busy = stick_baseline.busy_after_s(taken, ended_ns=2_000_000_000, below_cores=0.1, quiet_s=5)

        self.assertEqual(busy, 8.0)

    def test_quiet_straight_away_is_no_time_busy(self):
        taken = samples(100, 100, 0, 0, 0, 0, 0, 0)

        self.assertEqual(stick_baseline.busy_after_s(taken, ended_ns=2_000_000_000, below_cores=0.1, quiet_s=5), 0.0)

    def test_still_busy_when_the_samples_run_out_is_no_answer(self):
        taken = samples(100, 100, 100, 0, 0)

        self.assertIsNone(stick_baseline.busy_after_s(taken, ended_ns=1_000_000_000, below_cores=0.1, quiet_s=5))


class SpreadTest(unittest.TestCase):
    def test_median_and_range_leave_out_runs_with_no_answer(self):
        self.assertEqual(stick_baseline.spread([30, None, 10, 20]), {"median": 20, "min": 10, "max": 30})

    def test_no_answers_at_all_is_none(self):
        self.assertIsNone(stick_baseline.spread([None, None]))


def refresh_logs(upto):
    """The phase lines a refresh has written by the time a sample is taken, the first upto of them."""
    return "".join(PHASES.splitlines(keepends=True)[1 : upto + 1])


def poll(at_s, ticks, logged=0, matcher=False):
    log = refresh_logs(logged)
    if matcher:
        log += "I/EpgRepository(12345): Matcher: 3000 of 16830 channels have a working guide (1 guide aliases)\n"
    return f"now at {at_s * 1_000_000_000} nsecs\n{stat_line(ticks, 0)}{log}"


def one_refresh(pressed_s, ended_s, quiet_from_s, ticks_at_end=5000):
    """Polls of a refresh that ends at ended_s and goes quiet at quiet_from_s, a sample a second, till it stops."""
    replies, ticks = [], ticks_at_end - 100 * (ended_s - pressed_s)
    for at in range(pressed_s + 1, quiet_from_s + 6):  # stops once quiet for --quiet-s 5
        if at <= quiet_from_s:
            ticks += 100
        logged = 6 if at >= ended_s else 3
        replies.append(poll(at, ticks, logged, matcher=at >= ended_s))
    return replies


class RefreshTest(StickTest):
    def refresh_stick(self, *runs):
        polls = [reply for run in runs for reply in run["polls"]]
        presses = [f"now at {run['pressed_s'] * 1_000_000_000} nsecs\n{stat_line(4000, 0)}" for run in runs]
        return self.stick(["am start", ["4242\n"]], ["logcat -c", presses], ["/proc/4242/stat", polls])

    def run_refresh(self, stick, runs=1):
        return run(stick, "refresh", "--runs", str(runs), "--catalogue", "big_provider.py defaults, seed 1", "--quiet-s", "5")

    def test_a_run_reports_each_phase_and_how_long_the_app_stayed_busy_after_the_refresh(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})

        result = self.run_refresh(stick)

        run_result = result["runs"][0]
        self.assertEqual(
            run_result["phases"]["guide"],
            {"kind": "xtream", "ms": 80000, "waited_ms": 60000, "own_ms": 20000, "outcome": "ok"},
        )
        self.assertEqual(run_result["refresh_s"], 10.0)
        self.assertEqual(run_result["busy_after_s"], 20.0)
        self.assertEqual(run_result["cpu_s_refresh"], 10.0)
        self.assertEqual(run_result["cpu_s_after"], 20.0)
        self.assertEqual(run_result["channels"], 16830)

    def test_it_gives_each_phases_median_and_range_across_runs(self):
        stick = self.refresh_stick(
            {"pressed_s": 100, "polls": one_refresh(100, 110, 130)},
            {"pressed_s": 300, "polls": one_refresh(300, 310, 320)},
            {"pressed_s": 500, "polls": one_refresh(500, 510, 550)},
        )

        result = self.run_refresh(stick, runs=3)

        self.assertEqual(result["busy_after_s"], {"median": 20.0, "min": 10.0, "max": 40.0})
        self.assertEqual(result["phases"]["channels 1"]["own_ms"], {"median": 11100, "min": 11100, "max": 11100})

    def test_the_result_records_the_catalogue_build_and_commit(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})

        result = self.run_refresh(stick)

        self.assertEqual(result["catalogue"], "big_provider.py defaults, seed 1")
        self.assertEqual(result["device"]["package"], PACKAGE)
        self.assertEqual(result["device"]["version"], "0.4.0")
        self.assertRegex(result["commit"], r"^[0-9a-f]{7,}")
        self.assertEqual(result["busy_below_cores"], 0.1)
        self.assertEqual(result["quiet_s"], 5)

    def test_the_refresh_is_started_with_key_events_after_the_log_is_cleared(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})

        self.run_refresh(stick)

        script = next(call for call in stick.calls() if "logcat -c" in call and "am start" not in call)
        last_select = script.rindex(SELECT)
        self.assertLess(script.index("logcat -c"), script.index("input keyevent KEYCODE_DPAD_LEFT"))
        self.assertNotIn("sendevent", script)
        self.assertGreater(script.index("/proc/timer_list"), last_select)
        self.assertGreater(script.index("input keyevent KEYCODE_BACK"), last_select)

    def test_the_refresh_is_timed_from_just_after_its_select_is_sent(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})

        self.run_refresh(stick)

        script = next(call for call in stick.calls() if "logcat -c" in call and "am start" not in call)
        select_ends = script.rindex(SELECT) + len(SELECT)
        between = script[select_ends : script.index("/proc/timer_list", select_ends)]
        self.assertNotIn("sendevent", between)
        self.assertNotIn("input keyevent", between)

    def test_a_refresh_that_never_ends_stops_at_the_time_limit_with_what_it_had(self):
        polls = [poll(100 + at, 100 * at, logged=2) for at in range(1, 4)]
        stick = self.refresh_stick({"pressed_s": 100, "polls": polls})

        result = run(stick, "refresh", "--runs", "1", "--catalogue", "c", "--timeout-s", "2")

        self.assertEqual(list(result["runs"][0]["phases"]), ["channels 1", "movies-and-shows 1"])
        self.assertIsNone(result["runs"][0]["refresh_s"])
        self.assertIsNone(result["runs"][0]["busy_after_s"])

    def test_a_refresh_that_threw_stops_waiting_for_its_end(self):
        thrown = "I/CatalogueRefresh(12345): phase=guide provider=all kind=xtream ms=900 waited_ms=0 outcome=threw\n"
        polls = [poll(101, 100, logged=2), poll(102, 200, logged=2) + thrown, poll(103, 300, logged=2)]
        stick = self.refresh_stick({"pressed_s": 100, "polls": polls})

        result = run(stick, "refresh", "--runs", "1", "--catalogue", "c", "--timeout-s", "1800")

        run_result = result["runs"][0]
        self.assertEqual(run_result["phases"]["guide"]["outcome"], "threw")
        self.assertIsNone(run_result["refresh_s"])
        self.assertEqual(len([call for call in stick.calls() if "-s CatalogueRefresh:I" in call]), 2)

    def test_a_phase_that_did_not_go_ok_is_counted_and_left_out_of_its_times(self):
        failed = [reply.replace("ms=41200 waited_ms=30100 outcome=ok", "ms=99000 waited_ms=0 outcome=failed") for reply in one_refresh(300, 310, 320)]
        stick = self.refresh_stick(
            {"pressed_s": 100, "polls": one_refresh(100, 110, 130)},
            {"pressed_s": 300, "polls": failed},
        )

        result = self.run_refresh(stick, runs=2)

        channels = result["phases"]["channels 1"]
        self.assertEqual(channels["ms"], {"median": 41200, "min": 41200, "max": 41200})
        self.assertEqual(channels["outcomes"], {"ok": 1, "failed": 1})

    def test_it_needs_no_remote_which_drops_its_link_while_a_long_run_leaves_it_idle(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})
        rules = json.loads((stick.home / "rules.json").read_text())
        next(rule for rule in rules if rule[0] == "getevent")[1] = ["add device 2: /dev/input/event3\n  name:     \"kcmouse\"\n"]
        (stick.home / "rules.json").write_text(json.dumps(rules))

        result = self.run_refresh(stick)

        self.assertEqual(result["runs"][0]["refresh_s"], 10.0)
        self.assertFalse([call for call in stick.calls() if "getevent" in call])

    def test_an_app_killed_while_it_starts_is_started_again_and_the_kill_recorded(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})
        rules = json.loads((stick.home / "rules.json").read_text())
        next(rule for rule in rules if rule[0] == "am start")[1] = [KILLED, "4242\n"]
        (stick.home / "rules.json").write_text(json.dumps(rules))

        result = self.run_refresh(stick)

        run_result = result["runs"][0]
        self.assertEqual(run_result["refresh_s"], 10.0)
        self.assertEqual(run_result["failed_starts"], [[KILLED.strip()]])
        self.assertEqual(result["failed_starts"], 1)

    def test_a_run_whose_every_start_fails_is_kept_as_failed_and_the_next_run_still_goes(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})
        rules = json.loads((stick.home / "rules.json").read_text())
        next(rule for rule in rules if rule[0] == "am start")[1] = [KILLED, KILLED, "", "4242\n"]
        (stick.home / "rules.json").write_text(json.dumps(rules))

        result = run(stick, "refresh", "--runs", "2", "--catalogue", "c", "--quiet-s", "5", "--start-attempts", "3")

        failed, done = result["runs"]
        self.assertEqual(failed, {"started": False, "failed_starts": [[KILLED.strip()], [KILLED.strip()], []]})
        self.assertEqual(done["refresh_s"], 10.0)
        self.assertEqual(result["refresh_s"], {"median": 10.0, "min": 10.0, "max": 10.0})
        self.assertEqual(result["failed_starts"], 3)

    def test_each_run_is_written_out_as_it_finishes_so_a_crash_keeps_it(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})
        err = io.StringIO()

        with contextlib.redirect_stderr(err):
            result = self.run_refresh(stick)

        self.assertEqual([json.loads(line) for line in err.getvalue().splitlines()], result["runs"])

    def test_the_log_is_cleared_before_the_start_so_an_older_kill_is_not_taken_for_this_one(self):
        stick = self.refresh_stick({"pressed_s": 100, "polls": one_refresh(100, 110, 130)})

        self.run_refresh(stick)

        script = next(call for call in stick.calls() if "am start" in call)
        self.assertLess(script.index("logcat -c"), script.index("am start"))

    def test_every_refresh_run_wakes_the_stick_before_it_starts_the_app(self):
        stick = self.refresh_stick(
            {"pressed_s": 100, "polls": one_refresh(100, 110, 130)},
            {"pressed_s": 300, "polls": one_refresh(300, 310, 320)},
        )

        self.run_refresh(stick, runs=2)

        starts = [call for call in stick.calls() if "am start" in call]
        self.assertEqual(len(starts), 2)
        for script in starts:
            self.assertLess(script.index("KEYCODE_WAKEUP"), script.index("am force-stop"))


KILLED = "12-08 09:51:49.123   512   530 I ActivityManager: Killing 10377:uk.neutraltone.settee.pr/u0a95 (adj 900): cch CAC\n"


def drawn(at_ms, screen, what):
    """A Drawn line as `logcat -v monotonic` gives it: seconds since boot, then pid, tid, level and tag."""
    return f"{at_ms / 1000:12.3f}  4242  4242 I Drawn   : screen={screen} drawn={what}\n"


class DrawnLinesTest(unittest.TestCase):
    def test_each_mark_is_timed_from_the_clock_reading_by_its_first_line(self):
        text = drawn(9000, "home", "first-row") + drawn(12000, "home", "first-row") + drawn(9500, "movies", "suggestions")

        self.assertEqual(
            stick_baseline.parse_drawn(text),
            {"home first-row": 9_000_000_000, "movies suggestions": 9_500_000_000},
        )

    def test_other_tags_and_lines_are_skipped(self):
        text = "  9.000  1  1 I ActivityManager: Displayed x\n  9.100  1  1 I Drawnish: screen=home drawn=first-row\n"

        self.assertEqual(stick_baseline.parse_drawn(text), {})


def tab_reply(selected_ms, finished_ms, *frames, marks=""):
    return f"now at {selected_ms}000000 nsecs\nnow at {finished_ms}000000 nsecs\n{marks}{framestats(*frames)}"


class HomeTest(StickTest):
    launch = ColdStartTest.launch

    def displayed(self, time):
        return f"I ActivityManager: Displayed {PACKAGE}/app.opentv.MainActivity: {time}"

    def test_it_times_home_from_a_cold_start_to_when_it_stops_drawing(self):
        stick = self.stick(
            ["am start", [self.launch(self.displayed("+700ms"), 5000, 25000, frame(7000), frame(9800))]],
        )

        result = run(stick, "home", "--runs", "1", "--catalogue", "c")

        self.assertEqual(
            result["runs"][0]["home"],
            {"first_frame_ms": 700, "first_row_ms": None, "drawing_stopped_ms": 4800.0, "still_drawing": False},
        )
        self.assertNotIn("movies", result["runs"][0])

    def test_home_is_timed_to_its_first_row_by_the_line_the_app_logs(self):
        launched = self.launch(self.displayed("+700ms"), 5000, 25000, frame(9800))
        stick = self.stick(["am start", [launched.replace("now at 25000", drawn(7250, "home", "first-row") + "now at 25000")]])

        result = run(stick, "home", "--runs", "1", "--catalogue", "c")

        self.assertEqual(result["runs"][0]["home"]["first_row_ms"], 2250.0)
        self.assertEqual(result["home_first_row_ms"], {"median": 2250.0, "min": 2250.0, "max": 2250.0})
        script = next(call for call in stick.calls() if "am start" in call)
        self.assertIn("logcat -d -v monotonic -s Drawn:I", script)

    def test_a_tab_is_timed_to_its_first_row_and_its_suggestions_by_the_lines_the_app_logs(self):
        marks = drawn(31200, "movies", "first-row") + drawn(36000, "movies", "suggestions")
        stick = self.stick(
            ["am start", [self.launch(self.displayed("+700ms"), 5000, 25000, frame(9000))]],
            ["reset >/dev/null", [tab_reply(30000, 40000, frame(37000), marks=marks)]],
        )

        result = run(stick, "home", "--runs", "1", "--catalogue", "c", "--movies")

        movies = result["runs"][0]["movies"]
        self.assertEqual((movies["first_row_ms"], movies["suggestions_ms"]), (1200.0, 6000.0))
        self.assertEqual(result["movies_suggestions_ms"], {"median": 6000.0, "min": 6000.0, "max": 6000.0})
        tab = next(call for call in stick.calls() if "reset >" in call)
        self.assertLess(tab.index("logcat -c"), tab.index(SELECT))
        self.assertLess(tab.index(SELECT), tab.index("logcat -d -v monotonic -s Drawn:I"))

    def test_a_mark_from_another_screen_is_not_taken_for_the_tabs(self):
        stick = self.stick(
            ["am start", [self.launch(self.displayed("+700ms"), 5000, 25000, frame(9000))]],
            ["reset >/dev/null", [tab_reply(30000, 40000, frame(31000), marks=drawn(31200, "shows", "first-row"))]],
        )

        result = run(stick, "home", "--runs", "1", "--catalogue", "c", "--movies")

        self.assertIsNone(result["runs"][0]["movies"]["first_row_ms"])

    def test_movies_and_shows_are_timed_from_selecting_their_tab(self):
        stick = self.stick(
            ["am start", [self.launch(self.displayed("+700ms"), 5000, 25000, frame(9000))]],
            ["reset >/dev/null", [tab_reply(30000, 40000, frame(31000), frame(33500)), tab_reply(30000, 40000, frame(32000))]],
        )

        result = run(stick, "home", "--runs", "1", "--catalogue", "c", "--movies", "--shows")

        self.assertEqual(result["runs"][0]["movies"]["drawing_stopped_ms"], 3500.0)
        self.assertEqual(result["runs"][0]["shows"]["drawing_stopped_ms"], 2000.0)

    def test_each_tab_is_opened_from_home_after_its_own_cold_start(self):
        stick = self.stick(
            ["am start", [self.launch(self.displayed("+700ms"), 5000, 25000, frame(9000))]],
            ["reset >/dev/null", [tab_reply(30000, 40000, frame(31000))]],
        )

        run(stick, "home", "--runs", "1", "--catalogue", "c", "--movies", "--shows")

        calls = [("start" if "am start" in call else "tab") for call in stick.calls() if "am start" in call or "reset >" in call]
        self.assertEqual(calls, ["start", "tab", "start", "tab"])
        tab = [call for call in stick.calls() if "reset >" in call]
        down = "input keyevent KEYCODE_DPAD_DOWN"
        self.assertEqual([script.count(down) for script in tab], [2, 3])
        select_ends = tab[0].index(SELECT) + len(SELECT)
        between = tab[0][select_ends : tab[0].index("/proc/timer_list", select_ends)]
        self.assertEqual(between, ";head -3 ")
        self.assertLess(tab[0].index(SELECT), tab[0].index("framestats"))

    def test_it_gives_medians_and_records_the_catalogue_and_commit(self):
        stick = self.stick(
            [
                "am start",
                [
                    self.launch(self.displayed("+700ms"), 5000, 25000, frame(9000)),
                    self.launch(self.displayed("+900ms"), 5000, 25000, frame(15000)),
                    self.launch(self.displayed("+800ms"), 5000, 25000, frame(10000)),
                ],
            ],
            ["reset >/dev/null", [tab_reply(30000, 40000, frame(31000)), tab_reply(30000, 40000, frame(35000)), tab_reply(30000, 40000, frame(32000))]],
        )

        result = run(stick, "home", "--runs", "3", "--catalogue", "big_provider.py defaults", "--movies")

        self.assertEqual(result["home_drawing_stopped_ms"], {"median": 5000.0, "min": 4000.0, "max": 10000.0})
        self.assertEqual(result["movies_drawing_stopped_ms"], {"median": 2000.0, "min": 1000.0, "max": 5000.0})
        self.assertIsNone(result["shows_drawing_stopped_ms"])
        self.assertEqual(result["catalogue"], "big_provider.py defaults")
        self.assertRegex(result["commit"], r"^[0-9a-f]{7,}")


class RealInstallTest(StickTest):
    def test_every_command_refuses_the_real_install(self):
        stick = self.stick()
        for command in (["refresh", "--catalogue", "c"], ["home", "--catalogue", "c"], ["cold-start"]):
            with self.subTest(command=command[0]):
                with self.assertRaises(SystemExit) as refused, contextlib.redirect_stderr(io.StringIO()):
                    stick_baseline.main(["--adb", str(stick.adb), "--package", "uk.neutraltone.settee", *command])
                self.assertIn("real install", str(refused.exception.code))
        self.assertFalse((stick.home / "calls.jsonl").exists())


if __name__ == "__main__":
    unittest.main()
