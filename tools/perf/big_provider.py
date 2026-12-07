#!/usr/bin/env python3
"""A made-up big Xtream provider, for measuring Settee on a Fire TV Stick (#717).

Serves the slice of an Xtream panel Settee's XtreamApi asks for during a full Catalogue Refresh
and when a film or show is opened, plus an XMLTV guide and placeholder streams, at a size you choose. Every
title, channel and programme is made up from a seed, so the same seed, sizes and guide start always
give byte-identical replies, and no real provider is ever involved.

Run it
------
    python3 tools/perf/big_provider.py              # the big provider of docs/PERFORMANCE.md, on :8080
    python3 tools/perf/big_provider.py --help       # sizes, seed, port, guide start

It prints the address and login to add in Settee (Add source -> Xtream Codes), login u / p.

Standard library only, like tools/stalker_mock.py. Each item is made from its own random stream,
seeded by the seed, its kind and its index, so a reply is written out as it's generated, never
built whole in memory, and one show's episodes don't need every show before it.
"""

import argparse
import datetime
import json
import random
import socket
import sys
import zlib
from xml.sax.saxutils import escape, quoteattr
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

USERNAME = "u"
PASSWORD = "p"


def parse_args(argv):
    parser = argparse.ArgumentParser(description="A made-up big Xtream provider for measuring Settee.")
    parser.add_argument("--host", default="0.0.0.0", help="address to listen on (default: every interface)")
    parser.add_argument("--port", type=int, default=8080, help="port to listen on (default: 8080)")
    parser.add_argument("--seed", default="1", help="the same seed always gives the same data (default: 1)")
    parser.add_argument("--channels", type=int, default=16830, help="live channels (default: 16830)")
    parser.add_argument(
        "--guide-channels", type=int, default=3034, help="channels in the guide (default: 3034)"
    )
    parser.add_argument("--films", type=int, default=40000, help="films (default: 40000)")
    parser.add_argument("--shows", type=int, default=10000, help="shows (default: 10000)")
    parser.add_argument("--episodes", type=int, default=10, help="episodes per show (default: 10)")
    parser.add_argument("--guide-days", type=int, default=7, help="days of guide (default: 7)")
    parser.add_argument(
        "--guide-start",
        type=datetime.date.fromisoformat,
        default=datetime.datetime.now(datetime.timezone.utc).date(),
        help="UTC day the guide starts, YYYY-MM-DD (default: today, so the guide covers now)",
    )
    args = parser.parse_args(argv)
    args.guide_channels = min(args.guide_channels, args.channels)
    return args


# Where every stream address sends the player: a free, legal test stream (as in tools/stalker_mock.py).
# Measuring a refresh doesn't play anything; this only keeps a stray click from failing oddly.
PLACEHOLDER_STREAM = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
SLOT_MINUTES = [15, 30, 30, 60, 60, 60, 90, 120]

LIVE_CATEGORIES = 250
FILM_CATEGORIES = 80
SHOW_CATEGORIES = 50

# Made-up words that names, plots and cast are put together from.
ADJECTIVES = [
    "Amber", "Bright", "Copper", "Distant", "Electric", "Frozen", "Golden", "Hidden", "Iron", "Jade",
    "Kind", "Lonely", "Midnight", "Northern", "Open", "Painted", "Quiet", "Restless", "Silver", "Tidal",
    "Upper", "Velvet", "Wandering", "Young", "Zesty",
]
NOUNS = [
    "Harbour", "Orchard", "Lantern", "Meadow", "Signal", "Kettle", "Compass", "Garden", "Engine", "River",
    "Station", "Window", "Lighthouse", "Market", "Bridge", "Forest", "Valley", "Island", "Circus", "Library",
    "Kitchen", "Railway", "Summit", "Theatre", "Workshop",
]
FIRST_NAMES = [
    "Ada", "Bram", "Cleo", "Dev", "Esme", "Finn", "Greta", "Hugo", "Iris", "Jonah", "Kit", "Lena",
    "Milo", "Nell", "Otto", "Pia", "Quin", "Rosa", "Sami", "Tova", "Ugo", "Vera", "Wren", "Yusuf",
]
SURNAMES = [
    "Ashdown", "Brackley", "Corran", "Dunmore", "Elsworth", "Fennick", "Garrow", "Holloway", "Inchley",
    "Jessop", "Kelloway", "Larkin", "Merriot", "Norwell", "Oakhurst", "Pellow", "Quarry", "Ransome",
    "Sallow", "Thursby", "Upwood", "Vance", "Whitlow", "Yarrow",
]
GENRES = ["Drama", "Comedy", "Thriller", "Documentary", "Animation", "Romance", "Science Fiction", "Crime"]
CHANNEL_KINDS = ["News", "Sport", "Movies", "Kids", "Music", "Nature", "Cooking", "History", "Travel"]
PLOT_WORDS = [
    "a", "the", "finds", "loses", "returns", "to", "secret", "old", "friend", "town", "summer", "letter",
    "promise", "storm", "journey", "family", "rival", "map", "song", "winter", "door", "message", "home",
]


def words(rng, vocabulary, count):
    return " ".join(rng.choice(vocabulary) for _ in range(count))


def title(rng):
    return f"The {rng.choice(ADJECTIVES)} {rng.choice(NOUNS)}"


def person(rng):
    return f"{rng.choice(FIRST_NAMES)} {rng.choice(SURNAMES)}"


def plot(rng):
    return words(rng, PLOT_WORDS, rng.randint(12, 40)).capitalize() + "."


def as_number(rng, value):
    """A number as some panels send it, and as a string as others do."""
    return value if rng.random() < 0.5 else str(value)


class Catalogue:
    """Every item of the made-up provider, generated on demand from the seed."""

    def __init__(self, args):
        self.args = args

    def rng(self, kind, index):
        # A string seed is hashed the same way on every run and platform (unlike hash()).
        return random.Random(f"{self.args.seed}:{kind}:{index}")

    # ---- Live ----------------------------------------------------------------------------

    def live_categories(self):
        for index in range(min(LIVE_CATEGORIES, max(1, self.args.channels))):
            rng = self.rng("live-category", index)
            yield {"category_id": str(index + 1), "category_name": f"{rng.choice(CHANNEL_KINDS)} {index + 1}", "parent_id": 0}

    def has_guide(self, index):
        """Exactly guide_channels of the channels, spread evenly through the list."""
        channels, guided = self.args.channels, self.args.guide_channels
        return (index * guided) // channels != ((index + 1) * guided) // channels

    def guide_id(self, index):
        return f"made-up-{index + 1}.example"

    def channel_name(self, index):
        rng = self.rng("channel-name", index)
        return f"{rng.choice(ADJECTIVES)} {rng.choice(CHANNEL_KINDS)} {index + 1}"

    def live_streams(self):
        categories = min(LIVE_CATEGORIES, max(1, self.args.channels))
        for index in range(self.args.channels):
            rng = self.rng("channel", index)
            stream_id = 100000 + index
            channel = {
                "num": as_number(rng, index + 1),
                "name": self.channel_name(index),
                "stream_type": "live",
                "stream_id": as_number(rng, stream_id),
                "stream_icon": rng.choice(["", f"https://images.example.com/logos/{stream_id}.png"]),
                "added": str(1700000000 + index),
                "category_id": str(rng.randrange(categories) + 1),
                "custom_sid": "",
                "direct_source": "",
            }
            if self.has_guide(index):
                channel["epg_channel_id"] = self.guide_id(index)
            else:
                channel["epg_channel_id"] = rng.choice([None, ""])
            if rng.random() < 0.7:
                archive = rng.random() < 0.2
                channel["tv_archive"] = as_number(rng, 1 if archive else 0)
                channel["tv_archive_duration"] = as_number(rng, rng.choice([3, 7]) if archive else 0)
            yield channel

    # ---- Films ---------------------------------------------------------------------------

    def categories(self, kind, count, names):
        for index in range(count):
            rng = self.rng(kind, index)
            yield {"category_id": str(index + 1), "category_name": f"{rng.choice(names)} {index + 1}", "parent_id": 0}

    def film_categories(self):
        return self.categories("film-category", FILM_CATEGORIES, GENRES)

    def vod_streams(self):
        for index in range(self.args.films):
            yield self.film(index)

    def vod_info(self, vod_id):
        """One film's details, fuller than the list's, or nothing for a film that isn't listed."""
        index = listed_index(vod_id, 200000, self.args.films)
        if index is None:
            return {"info": [], "movie_data": []}
        film = self.film(index)
        rng = self.rng("film-info", index)
        info = {key: film[key] for key in ("plot", "cast", "director", "genre", "releaseDate", "duration_secs",
                                           "tmdb", "backdrop_path", "year") if key in film}
        info.setdefault("plot", plot(rng))
        info.setdefault("cast", ", ".join(person(rng) for _ in range(3)))
        info.update({"name": film["name"], "movie_image": film["stream_icon"], "rating": film["rating"]})
        movie_data = {key: film[key] for key in ("stream_id", "name", "added", "category_id", "container_extension")}
        return {"info": info, "movie_data": movie_data}

    def film(self, index):
        rng = self.rng("film", index)
        stream_id = 200000 + index
        year = rng.randint(1950, 2026)
        rating = round(rng.uniform(3, 9.5), 1)
        film = {
            "num": as_number(rng, index + 1),
            "name": f"{title(rng)} ({year})",
            "stream_type": "movie",
            "stream_id": as_number(rng, stream_id),
            "stream_icon": f"https://images.example.com/posters/{stream_id}.jpg" if rng.random() < 0.9 else "",
            "rating": rng.choice([rating, str(rating), ""]),
            "rating_5based": round(rating / 2, 1),
            "added": str(1600000000 + index * 60),
            "category_id": str(rng.randrange(FILM_CATEGORIES) + 1),
            "container_extension": rng.choice(["mp4", "mkv", "mp4"]),
            "custom_sid": None,
            "direct_source": "",
        }
        # Rich fields are on the list on some panels and not others.
        if rng.random() < 0.7:
            film["plot"] = plot(rng)
            film["cast"] = ", ".join(person(rng) for _ in range(rng.randint(2, 5)))
            film["director"] = person(rng)
            film["genre"] = ", ".join(rng.sample(GENRES, rng.randint(1, 3)))
            film["releaseDate"] = f"{year}-{rng.randint(1, 12):02d}-{rng.randint(1, 28):02d}"
            film["duration_secs"] = as_number(rng, rng.randint(80, 170) * 60)
        if rng.random() < 0.6:
            film["year"] = as_number(rng, year)
        if rng.random() < 0.5:
            film["tmdb"] = as_number(rng, 900000 + index)
        if rng.random() < 0.3:
            film["backdrop_path"] = [f"https://images.example.com/backdrops/{stream_id}.jpg"]
        return film

    # ---- Shows ---------------------------------------------------------------------------

    def show_categories(self):
        return self.categories("show-category", SHOW_CATEGORIES, GENRES)

    def show(self, index):
        rng = self.rng("show", index)
        series_id = 300000 + index
        year = rng.randint(1970, 2026)
        rating = round(rng.uniform(3, 9.5), 1)
        backdrop = f"https://images.example.com/backdrops/s{series_id}.jpg"
        show = {
            "num": as_number(rng, index + 1),
            "name": title(rng),
            "series_id": as_number(rng, series_id),
            "cover": f"https://images.example.com/posters/s{series_id}.jpg" if rng.random() < 0.9 else "",
            "plot": plot(rng),
            "genre": ", ".join(rng.sample(GENRES, rng.randint(1, 3))),
            "releaseDate": f"{year}-{rng.randint(1, 12):02d}-{rng.randint(1, 28):02d}",
            "last_modified": str(1600000000 + index * 60),
            "rating": rng.choice([rating, str(rating), ""]),
            "rating_5based": as_number(rng, round(rating / 2, 1)),
            "backdrop_path": rng.choice([[backdrop], backdrop, []]),
            "episode_run_time": as_number(rng, rng.choice([25, 45, 60])),
            "category_id": str(rng.randrange(SHOW_CATEGORIES) + 1),
        }
        if rng.random() < 0.7:
            show["cast"] = ", ".join(person(rng) for _ in range(rng.randint(2, 5)))
            show["director"] = person(rng)
        if rng.random() < 0.5:
            show["tmdb"] = as_number(rng, 800000 + index)
        return show

    def series(self):
        for index in range(self.args.shows):
            yield self.show(index)

    def series_info(self, series_id):
        """One show's details and episodes, or nothing for a show that isn't listed."""
        index = listed_index(series_id, 300000, self.args.shows)
        if index is None:
            return {"seasons": [], "info": [], "episodes": []}
        show = self.show(index)
        rng = self.rng("episodes", index)
        seasons = {}
        season_count = min(self.args.episodes, rng.randint(1, 3)) or 1
        per_season = -(-self.args.episodes // season_count)
        for number in range(self.args.episodes):
            season = number // per_season + 1
            episode_id = str(10_000_000 + index * 1000 + number)
            seasons.setdefault(str(season), []).append({
                "id": episode_id,
                "episode_num": as_number(rng, number % per_season + 1),
                "title": f"{show['name']} - S{season:02d}E{number % per_season + 1:02d} - {title(rng)}",
                "container_extension": rng.choice(["mp4", "mkv"]),
                "season": as_number(rng, season),
                "added": str(1600000000 + number * 3600),
                "info": {
                    "plot": plot(rng),
                    "duration_secs": as_number(rng, rng.randint(20, 60) * 60),
                    "movie_image": f"https://images.example.com/stills/{episode_id}.jpg" if rng.random() < 0.8 else "",
                },
            })
        details = {key: show[key] for key in ("name", "cover", "plot", "genre", "releaseDate", "rating", "backdrop_path")}
        details.update({key: show[key] for key in ("cast", "director", "tmdb") if key in show})
        # Some panels send their seasons as a list rather than keyed by number, and some send no
        # details at all as an empty array: every so many shows, so a small run still has both.
        return {
            "seasons": [{"season_number": int(number), "name": f"Season {number}"} for number in seasons],
            "info": [] if index % 8 == 7 else details,
            "episodes": list(seasons.values()) if index % 5 == 4 else seasons,
        }

    # ---- Guide ---------------------------------------------------------------------------

    def xmltv(self):
        """The guide's bytes, a channel at a time: its <channel>s, then each one's programmes."""
        guided = [index for index in range(self.args.channels) if self.has_guide(index)]
        yield b'<?xml version="1.0" encoding="UTF-8"?>\n<tv generator-info-name="big_provider">\n'
        yield "".join(
            f'<channel id={quoteattr(self.guide_id(index))}><display-name>{escape(self.channel_name(index))}'
            f"</display-name></channel>\n"
            for index in guided
        ).encode()
        start = datetime.datetime.combine(self.args.guide_start, datetime.time(), datetime.timezone.utc)
        end = start + datetime.timedelta(days=self.args.guide_days)
        for index in guided:
            yield "".join(self.programmes(index, start, end)).encode()
        yield b"</tv>\n"

    def programmes(self, index, start, end):
        rng = self.rng("guide", index)
        channel = quoteattr(self.guide_id(index))
        at = start
        while at < end:
            stop = min(end, at + datetime.timedelta(minutes=rng.choice(SLOT_MINUTES)))
            name = title(rng)
            parts = [
                f'<programme start="{at:%Y%m%d%H%M%S} +0000" stop="{stop:%Y%m%d%H%M%S} +0000" channel={channel}>',
                f"<title>{escape(name)}</title>",
            ]
            if rng.random() < 0.8:
                parts.append(f"<desc>{escape(plot(rng))}</desc>")
            if rng.random() < 0.6:
                parts.append(f"<category>{escape(rng.choice(GENRES))}</category>")
            if rng.random() < 0.3:
                parts.append(f'<episode-num system="xmltv_ns">{rng.randint(0, 9)}.{rng.randint(0, 19)}.</episode-num>')
            if rng.random() < 0.2:
                parts.append(f'<icon src="https://images.example.com/guide/{index}-{at:%Y%m%d%H%M}.jpg"/>')
            parts.append("</programme>\n")
            yield "".join(parts)
            at = stop


def listed_index(item_id, first, count):
    """Which item an id asked for is, or None for one that isn't listed."""
    try:
        index = int(item_id) - first
    except (TypeError, ValueError):
        return None
    return index if 0 <= index < count else None


def json_array(items):
    """A JSON array's bytes, a piece at a time, so a list of any size is never held whole."""
    pending = [b"["]
    size = 1
    first = True
    for item in items:
        piece = (b"" if first else b",") + json.dumps(item, separators=(",", ":")).encode()
        first = False
        pending.append(piece)
        size += len(piece)
        if size >= 64 * 1024:
            yield b"".join(pending)
            pending, size = [], 0
    pending.append(b"]")
    yield b"".join(pending)


def account(username, password):
    if username != USERNAME or password != PASSWORD:
        return {"user_info": {"auth": 0}}
    return {
        "user_info": {
            "username": USERNAME,
            "password": PASSWORD,
            "auth": 1,
            "status": "Active",
            "exp_date": "4102444800",
            "is_trial": "0",
            "active_cons": "0",
            "max_connections": "1",
            "allowed_output_formats": ["m3u8", "ts"],
        },
        "server_info": {"url": "example.com", "port": "80", "timezone": "UTC", "server_protocol": "http"},
    }


def gzip_pieces(pieces):
    """[pieces] as one gzip stream, compressed as they come rather than all at once."""
    compressor = zlib.compressobj(wbits=31)  # 31: the gzip header and trailer
    for piece in pieces:
        if compressed := compressor.compress(piece):
            yield compressed
    yield compressor.flush()


class Handler(BaseHTTPRequestHandler):
    args = None
    verbose = False

    def do_GET(self):  # noqa: N802 (http.server API)
        url = urlparse(self.path)
        query = {key: values[0] for key, values in parse_qs(url.query).items()}
        username, password = query.get("username"), query.get("password")
        if url.path == "/xmltv.php":
            if username != USERNAME or password != PASSWORD:
                self.send_error(401)
                return
            # Real providers gzip their guide when asked (about 10:1), and OkHttp asks: sent plain,
            # the Stick's wifi, not its parsing, would decide how long the guide takes.
            gzipped = "gzip" in self.headers.get("Accept-Encoding", "")
            self.stream(self.catalogue.xmltv(), "application/xml", gzipped=gzipped)
            return
        parts = url.path.strip("/").split("/")
        if len(parts) == 4 and parts[0] in ("live", "movie", "series"):
            if parts[1:3] != [USERNAME, PASSWORD]:
                self.send_error(401)
                return
            self.send_response(302)
            self.send_header("Location", PLACEHOLDER_STREAM)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if url.path == "/player_api.php":
            if username != USERNAME or password != PASSWORD or "action" not in query:
                self.send(json.dumps(account(username, password)).encode())
                return
            lists = {
                "get_live_categories": self.catalogue.live_categories,
                "get_live_streams": self.catalogue.live_streams,
                "get_vod_categories": self.catalogue.film_categories,
                "get_vod_streams": self.catalogue.vod_streams,
                "get_series_categories": self.catalogue.show_categories,
                "get_series": self.catalogue.series,
            }
            if query["action"] == "get_series_info":
                self.send(json.dumps(self.catalogue.series_info(query.get("series_id"))).encode())
                return
            if query["action"] == "get_vod_info":
                self.send(json.dumps(self.catalogue.vod_info(query.get("vod_id"))).encode())
                return
            if query["action"] in lists:
                self.stream(json_array(lists[query["action"]]()))
                return
        self.send_error(404)

    @property
    def catalogue(self):
        return Catalogue(self.args)

    def stream(self, pieces, content_type="application/json", gzipped=False):
        """Sends a reply as it's generated: no length, so the connection closing ends it (HTTP/1.0)."""
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        if gzipped:
            self.send_header("Content-Encoding", "gzip")
        self.end_headers()
        if self.command == "HEAD":
            return
        if gzipped:
            pieces = gzip_pieces(pieces)
        try:
            for piece in pieces:
                self.wfile.write(piece)
        except (BrokenPipeError, ConnectionResetError):
            pass  # the client stopped reading: Settee cancelling a refresh, say

    do_HEAD = do_GET  # noqa: N815 (http.server API)

    def send(self, body, content_type="application/json"):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def log_request(self, code="-", size="-"):
        if self.verbose:
            # The path and action only: the query carries the login, placeholder or not.
            url = urlparse(self.path)
            action = parse_qs(url.query).get("action", [""])[0]
            print(f"{self.command} {url.path} {action} -> {code}", flush=True)

    def log_message(self, *args):
        pass


def make_server(args, verbose=False):
    handler = type("BoundHandler", (Handler,), {"args": args, "verbose": verbose})
    return ThreadingHTTPServer((args.host, args.port), handler)


def lan_ip():
    """This machine's address on the LAN: the one a packet to the internet would leave from."""
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        probe.connect(("192.0.2.1", 80))  # TEST-NET-1: nothing is sent, connect only picks a route
        return probe.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        probe.close()


def banner(args, port):
    return "\n".join([
        "Made-up big Xtream provider (tools/perf/big_provider.py)",
        "In Settee: Add source -> Xtream Codes",
        f"  Server   : http://{lan_ip()}:{port}",
        f"  Username : {USERNAME}",
        f"  Password : {PASSWORD}",
        f"Seed {args.seed}: {args.channels} channels ({args.guide_channels} in the guide), {args.films} films, "
        f"{args.shows} shows x {args.episodes} episodes, {args.guide_days} guide days from {args.guide_start}",
        "Requests are logged below. Ctrl-C to stop.",
    ])


def main(argv):
    args = parse_args(argv)
    server = make_server(args, verbose=True)
    print(banner(args, server.server_address[1]), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main(sys.argv[1:])
