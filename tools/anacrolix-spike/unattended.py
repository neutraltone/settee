#!/usr/bin/env python3
"""Throwaway (#701): the Stick's runs with nobody there, over a seeder and tracker on this Mac.

    unattended.py serve FILE UP_KIB       only seed (no adb), to check the tracker and seeder
    unattended.py run [N ...]             drive the Stick: engine, film, seeks, Back, readings

`run` presses keys on the Stick (fast-forward, rewind, Back), so get the owner's OK first. It stops
if Settee .pr isn't in front. Logs go to ~/701-local/, never over the evening wizard's.
"""
import http.server, os, pathlib, re, signal, subprocess, sys, threading, time, urllib.parse

HERE = pathlib.Path(__file__).resolve().parent
HOME = pathlib.Path.home()
FILMS, OUT = HOME / "701-films", HOME / "701-local"
PKG, STICK = "uk.neutraltone.settee.pr", str(HERE / "stick.sh")
APK = HERE / "../../app/build/outputs/apk/release/app-release.apk"
PORT, TRACKER = 42069, 42070
BIG, SMALL = FILMS / "settee-test-big.mp4", FILMS / "settee-test-small.mp4"
TAGS = ["TorrentSpike:*", "TorrentWindow:*", "GoLog:*", "TorrentEngine:*", "AndroidRuntime:E", "DEBUG:*", "libc:F",
        "OpenTV:*", "MediaCodecLogger:*"]
FF, REWIND, BACK, PAUSE = 90, 89, 4, 127
WEAK, HEALTHY = 1.3, 0  # weak: times the film's own byte rate; 0: no cap
# run: engine, film, swarm, minutes, then "rewind", "end" or nothing
RUNS = {
    1: ("libtorrent", BIG, WEAK, 22, "rewind"), 2: ("anacrolix", BIG, WEAK, 22, "rewind"),
    4: ("libtorrent", BIG, HEALTHY, 10, ""), 5: ("libtorrent", SMALL, HEALTHY, 6, ""),
    6: ("anacrolix-readahead", BIG, WEAK, 22, ""), 3: ("anacrolix", BIG, HEALTHY, 145, "end"),
    # the repeat: readahead only against two copies, in the other order, then the whole film
    7: ("anacrolix-readahead", BIG, WEAK, 22, "rewind"), 8: ("libtorrent", BIG, WEAK, 22, "rewind"),
    9: ("anacrolix-readahead", BIG, HEALTHY, 145, "end"),
    10: ("anacrolix-readahead", BIG, WEAK, 22, "rewind"), 11: ("anacrolix", BIG, WEAK, 22, "rewind"),
}


class Stop(Exception):
    pass


def sh(*a):
    return subprocess.run(a, capture_output=True, text=True, timeout=60, stdin=subprocess.DEVNULL)


def adb(cmd):
    r = sh("adb", "shell", cmd)
    if r.returncode and "device" in r.stderr:
        raise Stop("lost the Stick: " + r.stderr.strip())
    return r.stdout.strip()


def mac_ip():
    return sh("ipconfig", "getifaddr", "en0").stdout.strip() or sh("ipconfig", "getifaddr", "en1").stdout.strip()


class Tracker(http.server.BaseHTTPRequestHandler):
    """Every announce gets the one seeder: libtorrent has no `peer:` shortcut, so both engines use this."""

    def do_GET(self):
        if not self.path.startswith("/announce"):
            return self.send_error(404)
        peer = bytes(map(int, self.server.ip.split("."))) + PORT.to_bytes(2, "big")
        body = b"d8:completei1e10:incompletei1e8:intervali60e12:min intervali30e5:peers6:" + peer + b"e"
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        self.server.asked.add(self.client_address[0])

    def log_message(self, *a):
        pass


def start_tracker():
    s = http.server.ThreadingHTTPServer(("", TRACKER), Tracker)
    s.ip, s.asked = mac_ip(), set()
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s


def start_seed(film, up_kib, log):
    # A seeder left from before would keep its own cap and answer in this one's place.
    if sh("lsof", f"-tiTCP:{PORT}", "-sTCP:LISTEN").stdout.strip():
        raise Stop(f"port {PORT} is already in use")
    f = open(log, "w")
    p = subprocess.Popen([str(FILMS / "seed"), "-file", str(film), "-up", str(up_kib), "-piece", "2048",
                          "-peer-host", mac_ip()], stdout=f, stderr=subprocess.STDOUT)
    for _ in range(120):
        m = re.search(r"infohash (\w{40})", open(log).read())
        if m:
            tr = urllib.parse.quote(f"http://{mac_ip()}:{TRACKER}/announce", safe="")
            return p, f"magnet:?xt=urn:btih:{m[1]}&tr={tr}"
        if p.poll() is not None:
            break
        time.sleep(1)
    p.kill()
    raise Stop("the seeder didn't start, see " + str(log))


def kib_rate(film):
    secs = float(sh("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(film)).stdout)
    return film.stat().st_size / 1024 / secs


def in_front():
    if PKG + "/" not in adb("dumpsys window | grep mCurrentFocus"):
        raise Stop("Settee .pr isn't in front; nothing more pressed")


def press(key, times=1):
    for _ in range(times):
        in_front()
        adb(f"input keyevent {key}")


def shot(path):
    with open(path, "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=60)


def free_mib():
    return int(adb("df -k /data | tail -1").split()[3]) // 1024


def same_build():
    return adb(f"sha1sum $(pm path {PKG} | sed s/package://)").split(" ")[0] == sh("shasum", str(APK)).stdout.split(" ")[0]


def wake():
    """Ends Fire TV's screensaver, the one thing allowed in front besides Settee .pr."""
    if "dream" in adb("dumpsys window | grep mCurrentFocus"):
        adb("input keyevent 224")
        time.sleep(5)


def leave():
    """Back out of the player: the first Back may only hide its controls."""
    mark = time.strftime("%m-%d %H:%M:%S.000")
    for _ in range(3):
        press(BACK)
        time.sleep(6)
        if "Torrent stopping" in adb(f"logcat -d -t '{mark}' -s TorrentSpike:* TorrentEngine:*"):
            return True
    return False


def reset():
    """Every test film shares one saved position, and Settee keeps the old one when told 0:00.
    So play a tiny film, which loads at once, to its end: a watched film starts over."""
    subprocess.run([STICK, "engine", "anacrolix"], check=True, stdin=subprocess.DEVNULL)
    wake()
    p, magnet = start_seed(FILMS / "settee-test-tiny.mp4", 0, OUT / "reset-seed.log")
    try:
        subprocess.run([STICK, "open", magnet], check=True, stdout=subprocess.DEVNULL, stdin=subprocess.DEVNULL)
        time.sleep(45)
        shot(OUT / "reset.png")
        press(FF, 58)  # the tiny film is 15 minutes: 60 steps
        time.sleep(40)
        shot(OUT / "reset-end.png")  # the player leaves by itself at the end
    finally:
        p.send_signal(signal.SIGINT)
        try:
            p.wait(10)
        except subprocess.TimeoutExpired:
            p.kill()


def one_run(n):
    engine, film, swarm, minutes, what = RUNS[n]
    log, memf = OUT / f"run{n}.log", OUT / f"run{n}-mem.txt"
    if not same_build():
        raise Stop("the .pr copy on the Stick isn't the spike build")
    reset()
    print(f"== run {n}: {engine}, {film.name}, {'weak' if swarm else 'healthy'}", flush=True)
    subprocess.run([STICK, "engine", engine], check=True, stdin=subprocess.DEVNULL)
    memf.write_text("")
    wake()

    def mem(label):
        with open(memf, "a") as f:
            f.write(f"== {label} {time.strftime('%H:%M:%S')}\n")
            f.write(adb(f"dumpsys meminfo {PKG} | grep -E '^ *(Native Heap|Other mmap|TOTAL)( |:)'") + "\n")

    # Settee open but not playing, so the cache is empty before the free space is read.
    adb(f"am start -n {PKG}/app.opentv.MainActivity")
    time.sleep(20)
    in_front()
    mem("home")
    before = free_mib()
    seeder, magnet = start_seed(film, int(kib_rate(film) * swarm), OUT / f"run{n}-seed.log")
    sh("adb", "logcat", "-c")
    lf = open(log, "w")
    cat = subprocess.Popen(["adb", "logcat", "-v", "time", "-s", *TAGS], stdout=lf, stdin=subprocess.DEVNULL)
    try:
        subprocess.run([STICK, "open", magnet], check=True, stdout=subprocess.DEVNULL, stdin=subprocess.DEVNULL)
        opened = time.time()
        while not re.search(r"Ready: |Windowed: file|TorrentEngine.*[Rr]eady", open(log, errors="replace").read()):
            if time.time() - opened > 120:
                if n == 5:
                    break  # a film that fits logs no Windowed line
                raise Stop(f"run {n}: nothing ready after two minutes")
            time.sleep(2)
        for _ in range(60):  # until the decoder has had its 15 seconds to show a picture
            t = re.findall(r"Decoder started: OMX.MTK", open(log, errors="replace").read())
            if t:
                break
            time.sleep(2)
        time.sleep(20)
        in_front()
        if re.search(r"video\.avc\.FirstFrameReadyMs = 0", open(log, errors="replace").read()):
            raise Stop(f"run {n}: Settee gave up waiting for a first picture")
        mem("start")
        shot(OUT / f"run{n}-start.png")
        if (OUT / f"run{n}-start.png").stat().st_size < 500_000:  # the test film's frames are far bigger
            raise Stop(f"run {n}: no picture at the start")
        started = time.time()
        time.sleep(285)
        mem("5min")
        if n != 5:
            press(FF, 10)
            time.sleep(20)
            mem("seek")
        while time.time() - started < minutes * 60:
            in_front()
            s = open(log, errors="replace").read()
            if re.search(r"FATAL|panic:|Torrent failed|Fatal signal", s):
                print("crash or failure in the log", flush=True)
                break
            if "Torrent stopping" in s:  # the player left, as it does at a film's end
                break
            time.sleep(15)
        shot(OUT / f"run{n}-end.png")
        if what == "rewind":
            press(REWIND, 80)
            time.sleep(60)
            shot(OUT / f"run{n}-rewound.png")
        if "Torrent stopping" not in open(log, errors="replace").read():
            in_front()
            leave()
        time.sleep(15)
        shot(OUT / f"run{n}-left.png")
    finally:
        cat.terminate()
        seeder.send_signal(signal.SIGINT)
        try:
            seeder.wait(10)
        except subprocess.TimeoutExpired:
            seeder.kill()
    print(f"free space: {before} MiB before, {free_mib()} MiB after", flush=True)
    print(sh(sys.executable, str(HERE / "summarise.py"), str(log)).stdout, flush=True)


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))  # so the seeder and logcat are stopped too
    if len(sys.argv) == 4 and sys.argv[1] == "serve":
        t = start_tracker()
        p, magnet = start_seed(pathlib.Path(sys.argv[2]), int(sys.argv[3]), FILMS / "serve.log")
        print(magnet, flush=True)
        try:
            p.wait()
        finally:
            p.kill()
            print("asked:", t.asked)
    elif sys.argv[1:2] == ["run"]:
        if sh("pgrep", "-f", "evening.sh").stdout.strip():
            sys.exit("the evening wizard is still running; stop it first")
        OUT.mkdir(exist_ok=True)
        os.environ.setdefault("ANDROID_SERIAL", next(
            l.split()[0] for l in sh("adb", "devices").stdout.splitlines() if re.search(r":5555\s+device", l)))
        start_tracker()
        try:
            for n in map(int, sys.argv[2:] or [1, 2, 4, 5, 6, 3]):
                one_run(n)
        except Stop as e:
            sys.exit(f"STOPPED: {e}")
        finally:
            subprocess.run([STICK, "engine", "libtorrent"], stdin=subprocess.DEVNULL)
    else:
        sys.exit(__doc__)


main()
