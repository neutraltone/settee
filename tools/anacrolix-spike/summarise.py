#!/usr/bin/env python3
# Throwaway (#701): summarises a Stick run's logcat for the verdict table.
#
#   tools/anacrolix-spike/summarise.py ~/701-run1.log ~/701-run2.log ...
#
# Reads either engine's lines, from `adb logcat -v time` or `-v threadtime`:
#   anacrolix: TorrentSpike "Read waited N ms at M MiB", and GoLog "TorrentSpike: Ready/Disk/Evicted/Refetching"
#   two copies: TorrentWindow "Windowed: file ..", "Read waited N ms for piece P (leg L)", "Disk: leg .."
import re
import sys
from datetime import datetime

LINE = re.compile(
    r"^(?P<ts>\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+"
    r"(?:(?P<lvl1>[VDIWEF])/(?P<tag1>[^(:]+?)\s*\(\s*\d+\):|\d+\s+\d+\s+(?P<lvl2>[VDIWEF])\s+(?P<tag2>\S+?)\s*:)\s?"
    r"(?P<msg>.*)$"
)
CRASH = re.compile(r"panic:|fatal error:|SIGBUS|SIGSEGV|Fatal signal|FATAL EXCEPTION|OutOfMemoryError")
MIB = 1 << 20


def parse(path):
    for raw in open(path, errors="replace"):
        m = LINE.match(raw.rstrip("\n"))
        if not m:
            continue
        ts = datetime.strptime("2026-" + m["ts"], "%Y-%m-%d %H:%M:%S.%f")
        yield ts, (m["tag1"] or m["tag2"]).strip(), m["msg"]


def summarise(path):
    s = {
        "engine": "?", "waits": [], "evictions": 0, "refetches": 0, "peak_held": 0, "peak_heap": 0,
        "peers": [], "crashes": [], "file_mib": None, "piece_kib": None, "pieces": None,
        "max_read_mib": 0, "first": None, "last": None, "ready_after": None, "started": None,
        "skip_backs": 0, "failed": [],
    }
    for ts, tag, msg in parse(path):
        s["first"] = s["first"] or ts
        s["last"] = ts
        if CRASH.search(msg):
            s["crashes"].append(f"{ts:%H:%M:%S} {tag}: {msg[:120]}")
        if "Torrent failed" in msg:
            s["failed"].append(f"{ts:%H:%M:%S} {msg[:120]}")
        if msg.startswith("Torrent starting") and s["started"] is None:
            s["started"] = ts
            s["engine"] = "anacrolix" if "anacrolix" in msg else "two copies" if tag == "TorrentEngine" else s["engine"]
            if "readahead only" in msg:
                s["engine"] = "anacrolix, readahead only"
        if tag == "TorrentSpike" and (m := re.match(r"Read waited (\d+) ms at (\d+) MiB", msg)):
            s["waits"].append((ts, int(m[1]), int(m[2])))
            s["max_read_mib"] = max(s["max_read_mib"], int(m[2]))
        elif tag == "TorrentWindow" and (m := re.match(r"Read waited (\d+) ms for piece (\d+)", msg)):
            s["engine"] = "two copies"
            mib = int(m[2]) * (s["piece_kib"] or 0) // 1024
            s["waits"].append((ts, int(m[1]), mib))
            s["max_read_mib"] = max(s["max_read_mib"], mib)
        elif tag == "TorrentWindow" and (m := re.match(r"Windowed: file (\d+) MiB, room (\d+) MiB, pieces of (\d+) KiB", msg)):
            s["engine"] = "two copies"
            s["file_mib"], s["piece_kib"] = int(m[1]), int(m[3])
            s["ready_after"] = s["ready_after"] or ts
        elif tag == "TorrentWindow" and msg.startswith("Disk:"):
            held = sum(int(x) for x in re.findall(r"held (\d+) MiB", msg))
            peers = sum(int(x) for x in re.findall(r"peers (\d+)", msg))
            s["peak_held"] = max(s["peak_held"], held)
            s["peers"].append((ts, peers))
            if (m := re.search(r"read piece (\d+)", msg)) and s["piece_kib"]:
                s["max_read_mib"] = max(s["max_read_mib"], int(m[1]) * s["piece_kib"] // 1024)
        elif tag == "TorrentWindow" and msg.startswith("Skip back"):
            s["skip_backs"] += 1
        elif tag == "GoLog" and msg.startswith("TorrentSpike: "):
            g = msg[len("TorrentSpike: "):]
            if m := re.match(r"Ready: .*, (\d+) MiB, pieces (\d+)-(\d+) of (\d+) KiB", g):
                s["file_mib"], s["piece_kib"] = int(m[1]), int(m[4])
                s["pieces"] = (int(m[2]), int(m[3]))
                s["ready_after"] = s["ready_after"] or ts
                if s["engine"] == "?":
                    s["engine"] = "anacrolix"
            elif g.startswith("Evicted piece"):
                s["evictions"] += 1
            elif g.startswith("Refetching piece"):
                s["refetches"] += 1
            elif m := re.match(r"Disk: held (\d+) MiB.*peers (\d+).*read piece (\d+).*go heap (\d+) MiB", g):
                s["peak_held"] = max(s["peak_held"], int(m[1]))
                s["peers"].append((ts, int(m[2])))
                s["peak_heap"] = max(s["peak_heap"], int(m[4]))
                if s["pieces"] and s["piece_kib"]:
                    into = (int(m[3]) - s["pieces"][0]) * s["piece_kib"] // 1024
                    s["max_read_mib"] = max(s["max_read_mib"], into)
    return s


def report(path):
    s = summarise(path)
    print(f"== {path}")
    if s["first"] is None:
        print("   no lines from the spike's tags\n")
        return
    waits = [w for _, w, _ in s["waits"]]
    total = sum(waits) / 1000
    print(f"   engine: {s['engine']}; log {s['first']:%H:%M:%S}-{s['last']:%H:%M:%S}")
    if s["started"] and s["ready_after"]:
        print(f"   ready {(s['ready_after'] - s['started']).total_seconds():.1f} s after starting")
    print(f"   waits >= 500 ms: {len(waits)}, total {total:.1f} s, longest {max(waits, default=0) / 1000:.1f} s")
    for ts, w, at in sorted(s["waits"], key=lambda x: -x[1])[:5]:
        print(f"     {ts:%H:%M:%S} {w / 1000:.1f} s at {at} MiB")
    if s["skip_backs"]:
        print(f"   skip backs before the copies: {s['skip_backs']}")
    print(f"   evictions {s['evictions']}, refetches {s['refetches']}, peak held {s['peak_held']} MiB"
          + (f", peak Go heap {s['peak_heap']} MiB" if s["peak_heap"] else ""))
    if s["peers"]:
        t0 = s["peers"][0][0]
        every = max(1, len(s["peers"]) // 12)
        line = ", ".join(f"{(t - t0).total_seconds() / 60:.0f}m:{p}" for t, p in s["peers"][::every])
        print(f"   peers over time: {line}")
    if s["file_mib"]:
        reached = s["max_read_mib"] >= s["file_mib"] * 0.97
        print(f"   read to {s['max_read_mib']} of {s['file_mib']} MiB: {'reached the end' if reached else 'not the end'}")
    for f in s["failed"]:
        print(f"   FAILED {f}")
    for c in s["crashes"][:5]:
        print(f"   CRASH {c}")
    print()


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__ or "usage: summarise.py RUN.log ...")
    for p in sys.argv[1:]:
        report(p)
