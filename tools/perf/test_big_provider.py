"""Asks the made-up big provider for what Settee asks an Xtream panel, over HTTP, at a small size."""

import contextlib
import gzip
import json
import os
import sys
import threading
import unittest
import urllib.error
import urllib.request
import xml.etree.ElementTree as ElementTree

sys.path.insert(0, os.path.dirname(__file__))

import big_provider

SMALL = [
    "--channels", "40",
    "--guide-channels", "7",
    "--films", "30",
    "--shows", "12",
    "--episodes", "5",
    "--guide-days", "2",
    "--guide-start", "2026-12-01",
]


@contextlib.contextmanager
def serving(*args):
    server = big_provider.make_server(big_provider.parse_args([*args, "--host", "127.0.0.1", "--port", "0"]))
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{server.server_address[1]}"
    finally:
        server.shutdown()
        server.server_close()


def fetch(url):
    with urllib.request.urlopen(url, timeout=30) as reply:
        return reply.read()


def player_api(base, action=None, password="p", **params):
    query = f"username=u&password={password}"
    if action:
        query += f"&action={action}"
    for key, value in params.items():
        query += f"&{key}={value}"
    return fetch(f"{base}/player_api.php?{query}")


EVERY_REPLY = [
    "/player_api.php?username=u&password=p",
    *(
        f"/player_api.php?username=u&password=p&action={action}"
        for action in (
            "get_live_categories", "get_live_streams", "get_vod_categories", "get_vod_streams",
            "get_series_categories", "get_series",
        )
    ),
    "/player_api.php?username=u&password=p&action=get_series_info&series_id=300003",
    "/player_api.php?username=u&password=p&action=get_vod_info&vod_id=200003",
    "/xmltv.php?username=u&password=p",
]


def every_reply(*args):
    with serving(*args) as base:
        return [fetch(base + path) for path in EVERY_REPLY]


class Seed(unittest.TestCase):
    def test_the_same_seed_and_sizes_give_byte_identical_replies(self):
        self.assertEqual(every_reply(*SMALL, "--seed", "7"), every_reply(*SMALL, "--seed", "7"))

    def test_another_seed_gives_other_data(self):
        first, other = every_reply(*SMALL, "--seed", "7"), every_reply(*SMALL, "--seed", "8")
        for path, a, b in zip(EVERY_REPLY[2:], first[2:], other[2:]):
            with self.subTest(path=path):
                self.assertNotEqual(a, b)


class Defaults(unittest.TestCase):
    def test_default_sizes_are_the_big_provider_the_owner_measured(self):
        args = big_provider.parse_args([])
        self.assertEqual(
            (args.channels, args.guide_channels, args.films, args.shows, args.episodes, args.guide_days),
            (16830, 3034, 40000, 10000, 10, 7),
        )


class Login(unittest.TestCase):
    def test_u_and_p_is_an_active_account(self):
        with serving(*SMALL) as base:
            account = json.loads(player_api(base))
        self.assertEqual(account["user_info"]["status"], "Active")
        self.assertEqual(str(account["user_info"]["auth"]), "1")
        self.assertEqual(account["user_info"]["username"], "u")

    def test_any_other_password_is_rejected_as_settee_reads_it(self):
        with serving(*SMALL) as base:
            account = json.loads(player_api(base, password="nope"))
        self.assertEqual(account["user_info"]["auth"], 0)


def kinds(items, field):
    """The JSON types a field comes as across a list, 'missing' where an item leaves it out."""
    return {type(item[field]).__name__ if field in item else "missing" for item in items}


class Channels(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with serving(*SMALL) as base:
            cls.categories = json.loads(player_api(base, "get_live_categories"))
            cls.channels = json.loads(player_api(base, "get_live_streams"))

    def test_every_channel_asked_for_is_listed(self):
        self.assertEqual(len(self.channels), 40)
        self.assertEqual(len({str(c["stream_id"]) for c in self.channels}), 40)

    def test_only_the_guide_channels_have_a_guide_id(self):
        guided = [c for c in self.channels if c.get("epg_channel_id")]
        self.assertEqual(len(guided), 7)

    def test_each_channel_is_in_a_listed_category(self):
        listed = {c["category_id"] for c in self.categories}
        self.assertTrue(all(isinstance(c["category_name"], str) for c in self.categories))
        self.assertTrue({c["category_id"] for c in self.channels} <= listed)

    def test_numbers_come_as_numbers_and_as_strings_as_real_panels_send_them(self):
        self.assertEqual(kinds(self.channels, "stream_id"), {"int", "str"})
        self.assertEqual(kinds(self.channels, "num"), {"int", "str"})

    def test_optional_fields_are_sometimes_missing_or_null(self):
        self.assertIn("missing", kinds(self.channels, "tv_archive"))
        self.assertIn("NoneType", kinds(self.channels, "epg_channel_id"))


class FilmsAndShows(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with serving(*SMALL) as base:
            cls.film_categories = json.loads(player_api(base, "get_vod_categories"))
            cls.films = json.loads(player_api(base, "get_vod_streams"))
            cls.show_categories = json.loads(player_api(base, "get_series_categories"))
            cls.shows = json.loads(player_api(base, "get_series"))

    def test_every_film_and_show_asked_for_is_listed(self):
        self.assertEqual(len({str(f["stream_id"]) for f in self.films}), 30)
        self.assertEqual(len({str(s["series_id"]) for s in self.shows}), 12)

    def test_each_is_in_a_listed_category(self):
        self.assertTrue({f["category_id"] for f in self.films} <= {c["category_id"] for c in self.film_categories})
        self.assertTrue({s["category_id"] for s in self.shows} <= {c["category_id"] for c in self.show_categories})

    def test_every_film_has_a_name_and_a_made_up_poster(self):
        self.assertTrue(all(f["name"] for f in self.films))
        posters = [f["stream_icon"] for f in self.films if f.get("stream_icon")]
        self.assertTrue(posters)
        self.assertTrue(all(".example.com/" in p for p in posters))

    def test_film_numbers_come_as_numbers_and_as_strings(self):
        self.assertEqual(kinds(self.films, "stream_id"), {"int", "str"})
        self.assertLessEqual({"float", "str"}, kinds(self.films, "rating"))
        self.assertLessEqual({"int", "str"}, kinds(self.shows, "series_id"))

    def test_optional_film_and_show_fields_are_sometimes_missing_or_empty(self):
        self.assertIn("missing", kinds(self.films, "tmdb"))
        self.assertIn("missing", kinds(self.films, "year"))
        self.assertIn("", {f.get("rating") for f in self.films})
        self.assertIn("missing", kinds(self.shows, "cast"))

    def test_backdrops_come_as_an_array_and_as_a_string(self):
        self.assertLessEqual({"list", "str"}, kinds(self.shows, "backdrop_path"))


def episodes_of(reply):
    """Every episode under get_series_info's episodes, in either shape Settee reads."""
    seasons = reply["episodes"]
    buckets = seasons.values() if isinstance(seasons, dict) else seasons
    return [episode for bucket in buckets for episode in (bucket if isinstance(bucket, list) else [bucket])]


class OpeningAShow(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with serving(*SMALL) as base:
            shows = json.loads(player_api(base, "get_series"))
            cls.replies = [json.loads(player_api(base, "get_series_info", series_id=s["series_id"])) for s in shows]

    def test_every_show_has_the_episodes_asked_for(self):
        for reply in self.replies:
            episodes = episodes_of(reply)
            self.assertEqual(len(episodes), 5)
            self.assertEqual(len({e["id"] for e in episodes}), 5)
            self.assertTrue(all(isinstance(e["id"], str) for e in episodes))

    def test_seasons_come_keyed_by_number_and_as_a_list_as_panels_send_them(self):
        self.assertEqual({type(r["episodes"]).__name__ for r in self.replies}, {"dict", "list"})

    def test_episode_numbers_come_as_numbers_and_as_strings(self):
        episodes = [e for r in self.replies for e in episodes_of(r)]
        self.assertEqual(kinds(episodes, "episode_num"), {"int", "str"})

    def test_a_show_with_no_details_sends_an_empty_array(self):
        self.assertIn("list", {type(r["info"]).__name__ for r in self.replies})
        self.assertIn("dict", {type(r["info"]).__name__ for r in self.replies})


class OpeningAFilm(unittest.TestCase):
    def test_a_listed_film_has_details_and_its_name(self):
        with serving(*SMALL) as base:
            films = json.loads(player_api(base, "get_vod_streams"))
            replies = [json.loads(player_api(base, "get_vod_info", vod_id=f["stream_id"])) for f in films]
        for film, reply in zip(films, replies):
            self.assertEqual(reply["movie_data"]["name"], film["name"])
            self.assertEqual(str(reply["movie_data"]["stream_id"]), str(film["stream_id"]))
        self.assertTrue(any(isinstance(r["info"], dict) and r["info"].get("plot") for r in replies))


class Guide(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with serving(*SMALL) as base:
            cls.channels = json.loads(player_api(base, "get_live_streams"))
            cls.guide = ElementTree.fromstring(fetch(f"{base}/xmltv.php?username=u&password=p"))

    def test_the_guide_has_each_guide_channel_the_channel_list_names(self):
        self.assertEqual(self.guide.tag, "tv")
        named = {c["epg_channel_id"] for c in self.channels if c.get("epg_channel_id")}
        self.assertEqual({c.get("id") for c in self.guide.iter("channel")}, named)

    def test_each_channel_has_programmes_end_to_end_for_the_days_asked_for(self):
        by_channel = {}
        for programme in self.guide.iter("programme"):
            by_channel.setdefault(programme.get("channel"), []).append(programme)
        self.assertEqual(len(by_channel), 7)
        for programmes in by_channel.values():
            self.assertEqual(programmes[0].get("start"), "20261201000000 +0000")
            self.assertEqual(programmes[-1].get("stop"), "20261203000000 +0000")
            for before, after in zip(programmes, programmes[1:]):
                self.assertEqual(before.get("stop"), after.get("start"))
            self.assertTrue(all(p.findtext("title") for p in programmes))

    def test_the_guide_comes_gzipped_when_asked_for_as_real_providers_send_it(self):
        url = "/xmltv.php?username=u&password=p"
        with serving(*SMALL) as base:
            plain = fetch(base + url)
            asked = urllib.request.Request(base + url, headers={"Accept-Encoding": "gzip"})
            with urllib.request.urlopen(asked, timeout=30) as reply:
                encoding, body = reply.headers.get("Content-Encoding"), reply.read()
        self.assertEqual(encoding, "gzip")
        self.assertLess(len(body), len(plain))
        self.assertEqual(gzip.decompress(body), plain)

    def test_the_guide_comes_plain_when_gzip_isnt_asked_for(self):
        with serving(*SMALL) as base:
            with urllib.request.urlopen(f"{base}/xmltv.php?username=u&password=p", timeout=30) as reply:
                self.assertIsNone(reply.headers.get("Content-Encoding"))
                self.assertTrue(reply.read().startswith(b"<?xml"))


class Streams(unittest.TestCase):
    def test_a_stream_address_answers_with_a_placeholder_stream(self):
        with serving(*SMALL) as base:
            for path in ("/live/u/p/100000.ts", "/movie/u/p/200000.mp4", "/series/u/p/10000000.mkv"):
                with self.subTest(path=path):
                    request = urllib.request.Request(base + path, method="HEAD")
                    opener = urllib.request.build_opener(NoRedirect)
                    with self.assertRaises(urllib.error.HTTPError) as redirect:
                        opener.open(request, timeout=10)
                    redirect.exception.close()
                    self.assertEqual(redirect.exception.code, 302)
                    self.assertTrue(redirect.exception.headers["Location"].startswith("https://"))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


if __name__ == "__main__":
    unittest.main()
