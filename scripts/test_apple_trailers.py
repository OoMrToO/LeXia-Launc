"""Run: python3 -m unittest scripts/test_apple_trailers.py"""
import datetime
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import apple_trailers as at  # noqa: E402

TODAY = datetime.date(2026, 12, 28)
ADDRESS = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=651376673&id=48139251&l=en-GB&aec=HD"


def sound(lang, extra=""):
    return f'#EXT-X-MEDIA:TYPE=AUDIO,NAME="x",GROUP-ID="a",LANGUAGE="{lang}",CHANNELS="6"{extra},URI="https://vod-fa-amt.tv.apple.com/a.m3u8"'


def listing(width, *sounds):
    return "\n".join(["#EXTM3U", *sounds, f"#EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION={width}x800", "https://vod-fa-amt.tv.apple.com/v.m3u8"])


def page(name, date="1986-05-16", address=ADDRESS):
    return (f'<script type="application/ld+json">{{"@type":"Movie","name":"{name}","datePublished":"{date}T00:00:00.000Z",'
            f'"director":[{{"name":"Tony Scott"}}]}}</script><script>{{"url":"{address.replace("&", "&amp;")}"}}</script>')


def film(**more):
    return {"type": "movie", "title": "Top Gun", "original_title": "Top Gun", "year": "1986", "imdb_id": "tt0092099", "director": "Tony Scott",
            "trailer": "abcdefghijk", "trailers": [{"k": "abcdefghijk", "n": "Fragman"}], **more}


class ReadTest(unittest.TestCase):
    def test_turkish_sound_and_width(self):
        for width, dub, sounds in ((1912, True, ("en", "tr-TR")), (3840, False, ("en",))):
            r = at.read(listing(width, *map(sound, sounds)))
            self.assertEqual((width, dub), (r["w"], r["dub"]))

    def test_a_track_for_the_blind_is_not_a_dub(self):
        told = sound("tr", ',CHARACTERISTICS="public.accessibility.describes-video"')
        self.assertFalse(at.read(listing(1912, sound("en"), told))["dub"])

    def test_the_address_is_apples_own_only(self):
        self.assertEqual([ADDRESS], at.addresses(page("Top Gun")))
        self.assertEqual([], at.addresses(page("Top Gun", address="https://example.com/hls/playlist.m3u8?a=1")))


class SameFilmTest(unittest.TestCase):
    def test_by_its_name_or_its_director_and_year(self):
        self.assertTrue(at.same(film(), page("Top Gun", "2000-01-01")))
        self.assertTrue(at.same(film(title="Üst Silah", original_title=""), page("Best Gun", "1987-01-01")))

    def test_another_film_is_not_it(self):
        self.assertFalse(at.same(film(title="Üst Silah", original_title=""), page("Best Gun", "2022-01-01")))
        self.assertFalse(at.same(film(), "<html></html>"))


class FillTest(unittest.TestCase):
    def fill(self, d, memory, pages, lists, ids=None, length=140, texts=None, shut=False):
        self.asked, self.touched = [], []

        def get(u):
            self.asked.append(u)
            for part, answer in {**pages, **lists, "/v.m3u8": f"#EXTINF:{length - 6},\na\n#EXTINF:6.0,\nb"}.items():
                if part in u:
                    if isinstance(answer, Exception):
                        raise answer
                    return answer
            raise OSError("yok")
        self.texts = {} if texts is None else texts

        def touch(u):
            self.touched.append(u)
            if shut:
                raise OSError("403")
        return at.fill(d, TODAY, memory, self.texts, ids=lambda wanted: ids or {"tt0092099": "umc.cmc.abc"}, get=get, touch=touch)

    def test_a_dubbed_one_is_written_beside_the_films_trailers(self):
        d, memory = {"films": [film()]}, {}
        self.fill(d, memory, {"/tr/movie/": page("Top Gun")}, {"play-edge": listing(1912, sound("tr-TR"))})
        x = d["films"][0]
        self.assertEqual({"u": ADDRESS, "w": 1912, "d": 1}, x["atv"])
        # Older versions of LeXia read these two: they stay YouTube's.
        self.assertEqual(("abcdefghijk", [{"k": "abcdefghijk", "n": "Fragman"}]), (x["trailer"], x["trailers"]))

    def test_the_sharper_shop_wins(self):
        d = {"films": [film()]}
        us = ADDRESS.replace("cc=TR", "cc=US")
        self.fill(d, {}, {"/tr/movie/": page("Top Gun"), "/us/movie/": page("Top Gun", address=us)},
                  {"cc=TR": listing(1912, sound("tr")), "cc=US": listing(3840, sound("tr"))})
        self.assertEqual({"u": us, "w": 3840, "d": 1}, d["films"][0]["atv"])

    def test_without_turkish_sound_it_is_not_put_in_the_list(self):
        d, memory = {"films": [film()]}, {}
        self.fill(d, memory, {"/movie/": page("Top Gun")}, {"play-edge": listing(3840, sound("en"))})
        self.assertNotIn("atv", d["films"][0])
        self.assertEqual((1, ""), (memory["tt0092099"]["s"], memory["tt0092099"]["t"]))

    def test_too_small_a_picture_is_left(self):
        d = {"films": [film()]}
        self.fill(d, {}, {"/movie/": page("Top Gun")}, {"play-edge": listing(1280, sound("tr"))})
        self.assertNotIn("atv", d["films"][0])

    def test_a_half_minute_spot_is_not_a_trailer(self):
        d = {"films": [film()]}
        self.fill(d, {}, {"/movie/": page("Top Gun")}, {"play-edge": listing(3840, sound("tr"))}, length=31)
        self.assertNotIn("atv", d["films"][0])

    def test_another_films_page_is_left(self):
        d = {"films": [film()]}
        self.fill(d, {}, {"/movie/": page("Başka Film", "2010-01-01")}, {"play-edge": listing(1912, sound("tr"))})
        self.assertNotIn("atv", d["films"][0])

    def test_the_answer_is_kept_for_a_while_but_a_failure_is_not(self):
        d, memory = {"films": [film()]}, {}
        self.fill(d, memory, {"/movie/": OSError("ağ")}, {})
        self.assertEqual({}, memory)
        self.fill(d, memory, {"/movie/": page("Top Gun")}, {"play-edge": listing(1912, sound("tr"))})
        fresh = {"films": [film()]}
        self.fill(fresh, memory, {"/movie/": OSError("ağ")}, {"play-edge": listing(1912, sound("tr"))})
        self.assertEqual({"u": ADDRESS, "w": 1912, "d": 1}, fresh["films"][0]["atv"])
        # Known already: it is only opened, down to the first piece of its picture.
        self.assertEqual([ADDRESS, "https://vod-fa-amt.tv.apple.com/v.m3u8"], self.asked)
        self.assertEqual(["https://vod-fa-amt.tv.apple.com/a"], self.touched)

    def test_one_whose_picture_does_not_come_is_not_handed_out(self):
        # 30 Aralık: "bir fragman açılamadı sorunu istemiyorum": the list answered, the picture behind it did not.
        d, memory = {"films": [film()]}, {}
        self.fill(d, memory, {"/movie/": page("Top Gun")}, {"play-edge": listing(1912, sound("tr"))}, shut=True)
        self.assertNotIn("atv", d["films"][0])
        self.assertEqual({}, memory)

    def test_a_new_films_is_asked_about_every_day_until_there_is_a_turkish_one(self):
        # 29 Aralık: "yeni yapımları nasıl takip edicek": an answer of "none" held a week for a film whose trailers were still coming.
        kept = lambda days, **more: {"day": (TODAY - datetime.timedelta(days=days)).isoformat(), "v": at.VERSION, **more}
        new, old = film(release="2027-01-15"), film(release="1986-05-16")
        self.assertTrue(at.due(new, kept(1), TODAY))
        self.assertFalse(at.due(new, kept(0), TODAY), "once a day")
        self.assertTrue(at.due(new, kept(1, u=ADDRESS, w=1912, s=1, t=""), TODAY), "in its own language, nothing to read")
        self.assertFalse(at.due(new, kept(1, u=ADDRESS, w=1912), TODAY))
        self.assertFalse(at.due(new, kept(1, u=ADDRESS, w=1912, s=1, t=self.WORDS), TODAY))
        self.assertFalse(at.due(old, kept(1), TODAY))
        self.assertTrue(at.due(old, kept(7), TODAY))
        self.assertTrue(at.due(film(release="2019-01-01", season_new=True), kept(1), TODAY))

    def test_one_asked_again_in_vain_plays_on(self):
        old = {"tt0092099": {"day": "2026-12-01", "v": at.VERSION, "u": ADDRESS, "w": 1912}}
        d, memory = {"films": [film()]}, {k: dict(v) for k, v in old.items()}
        self.fill(d, memory, {"/movie/": OSError("ağ")}, {"play-edge": listing(1912, sound("tr"))})
        self.assertEqual({"u": ADDRESS, "w": 1912, "d": 1}, d["films"][0]["atv"])
        self.assertEqual(old, memory)

    @staticmethod
    def plain(u):
        return listing(1912, sound("tr")) if "play-edge" in u else "#EXTINF:6.0,\na"

    def test_when_wikidata_does_not_answer_what_is_kept_still_plays(self):
        # 29 Aralık: "429 Too many requests" ended the whole step; that day no film would have had its trailer from Apple.
        def busy(_):
            raise OSError("HTTP Error 429: Too many requests")
        old = {"tt0092099": {"day": "2026-12-01", "v": at.VERSION, "u": ADDRESS, "w": 1912}}
        memory, d = {k: dict(v) for k, v in old.items()}, {"films": [film()]}
        at.fill(d, TODAY, memory, {}, ids=busy, get=self.plain, touch=lambda u: None)
        self.assertEqual({"u": ADDRESS, "w": 1912, "d": 1}, d["films"][0]["atv"])
        # Still due: asked again the next day. One never asked about is not taken for one without.
        self.assertEqual(old, memory)
        empty = {}
        at.fill({"films": [film()]}, TODAY, empty, {}, ids=busy, get=self.plain, touch=lambda u: None)
        self.assertEqual({}, empty)

    def test_a_kept_address_that_went_is_not_handed_out(self):
        memory = {"tt0092099": {"day": "2026-12-27", "v": at.VERSION, "u": ADDRESS, "w": 1912}}
        d = {"films": [film(atv={"u": ADDRESS, "w": 1912})]}
        self.fill(d, memory, {}, {"play-edge": OSError("404")})
        self.assertNotIn("atv", d["films"][0])

    WORDS = "https://vod-fa-aoc.tv.apple.com/t.m3u8"

    def test_apples_own_series_with_its_turkish_subtitles(self):
        # 29 Aralık: the page's first video is a half-minute spot, the whole trailers stand after it.
        spot, whole = ADDRESS.replace("id=48139251", "id=1"), ADDRESS.replace("id=48139251", "id=2")
        words = '#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",LANGUAGE="tr",NAME="Türkçe",FORCED=NO,URI="https://vod-fa-aoc.tv.apple.com/t.m3u8"'
        its = page("Surface", address=spot).replace("Movie", "TVSeries") + f'"{whole}"'
        x = film(type="tv", title="Surface", original_title="Surface")
        lists = {"id=1": listing(3840, sound("en"), words).replace("/v.m3u8", "/spot.m3u8"), "id=2": listing(3840, sound("en"), words),
                 "/spot.m3u8": "#EXTINF:30.0,\na", "/t.m3u8": "#EXTM3U\n#EXTINF:6,\nt-.webvtt\n"}
        d, memory = {"series": [x]}, {}
        self.fill(d, memory, {"/show/": its}, lists)
        # Its subtitles did not come whole: YouTube's plays, nobody sees one with nothing to read.
        self.assertNotIn("atv", x)
        self.assertEqual({}, self.texts)
        kept = {"day": "2026-12-28", "v": at.VERSION, "u": whole, "w": 3840, "s": 1, "t": self.WORDS}
        self.assertEqual({"tt0092099": kept}, memory)
        lists["t-.webvtt"] = "WEBVTT\n\n" + "\n\n".join(f"00:00:0{n}.000 --> 00:00:0{n}.900 line:90%\n<i>Satır &amp; {n}</i>" for n in range(1, 6))
        again = {"series": [film(type="tv", title="Surface")]}
        self.fill(again, memory, {}, lists)
        self.assertEqual({"u": whole, "w": 3840, "l": "tr"}, again["series"][0]["atv"])
        self.assertEqual({"tStartMs": 1000, "dDurationMs": 900, "segs": [{"utf8": "Satır & 1"}]}, self.texts["651376673"]["events"][0])
        self.assertEqual({"tt0092099": kept}, memory)
        # The title went from the list: its words go too.
        self.fill({"series": []}, memory, {}, lists, texts=self.texts)
        self.assertEqual({}, self.texts)
        # Words of the picture's signs alone are no subtitles.
        self.assertFalse(at.read(listing(3840, words.replace("FORCED=NO", "FORCED=YES")))["sub"])

    def test_the_one_that_speaks_turkish_goes_before_a_sharper_subtitled_one(self):
        d = {"films": [film()]}
        us = ADDRESS.replace("cc=TR", "cc=US")
        words = '#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",LANGUAGE="tr",FORCED=NO,URI="t.m3u8"'
        self.fill(d, {}, {"/tr/movie/": page("Top Gun"), "/us/movie/": page("Top Gun", address=us)},
                  {"cc=TR": listing(1912, sound("tr")), "cc=US": listing(3840, sound("en"), words)})
        self.assertEqual({"u": ADDRESS, "w": 1912, "d": 1}, d["films"][0]["atv"])

    def test_a_pages_episodes_and_interviews_are_no_trailers(self):
        part = lambda kind, n, title="Trailer #1": {"type": kind, "playable": {"title": title, "assets": {"hlsUrl": ADDRESS.replace("a=651376673", f"a={n}")}}}
        o = {"items": [part("Episode", 1), part("Preview", 2), part("Bonus", 3), {"title": "Behind the Scenes", "playable": {"hlsUrl": ADDRESS}}]}
        got = at.addresses(f'<script type="application/json" id="x">{at.json.dumps(o)}</script>')
        self.assertEqual([ADDRESS.replace("a=651376673", "a=2")], got)

    def test_a_subscribers_video_is_passed_over(self):
        shut = at.urllib.error.HTTPError(ADDRESS, 403, "", None, None)
        two = ADDRESS.replace("id=48139251", "id=2")
        d = {"films": [film()]}
        self.fill(d, {}, {"/movie/": page("Top Gun") + f'"{two}"'}, {"id=48139251": shut, "id=2": listing(1912, sound("tr"))})
        self.assertEqual({"u": two, "w": 1912, "d": 1}, d["films"][0]["atv"])


if __name__ == "__main__":
    unittest.main()
