"""30 Aralık: the open 1080p trailers. None may reach the TV that does not open, or that has nothing to read."""
import datetime
import json
import os
import struct
import sys
import time
import unittest
import urllib.error
from types import SimpleNamespace as O

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sharp_trailers as st  # noqa: E402

RT = "https://video.fandango.com/MPX/video/NBCU_Fandango/2026/11/3/Some_Film_(2026)-H-1080p.mp4"
RT2 = "https://video.fandango.com/MPX/video/NBCU_Fandango/2026/11/4/Other.mp4"
MC = "https://imdb-video.media-imdb.com/mc/vi3890792985/vi3890792985_1080p.mp4?Expires=1798685185&Signature=a~B-c_&Key-Pair-Id=K1"
VI = "https://imdb-video.media-imdb.com/vi1111111111/1434659607842-pgv4ql.mp4?Expires=1798685185&Signature=x&Key-Pair-Id=K1"
DAY = datetime.date(2026, 12, 30)


def head(width=1920, seconds=120, size=10_000_000):
    mvhd = b"mvhd" + bytes(4) + bytes(8) + struct.pack(">II", 1000, int(seconds * 1000))
    avc1 = b"stsd" + bytes(8) + b"avc1" + bytes(24) + struct.pack(">HH", width, 1080) + bytes(20)
    return mvhd + bytes(80) + avc1, size


def web(links, files):
    """What the internet answers: Trailerio's [links] and the [files]' beginnings; anything else is not there."""
    def get(url, first=0):
        if url.startswith("https://trailerio.cc/"):
            if links is None:
                raise OSError("no answer")
            return json.dumps({"meta": {"links": [{"provider": p, "trailers": u} for p, u in links]}})
        if url in files:
            return files[url]
        raise urllib.error.HTTPError(url, 403, "no", None, None)
    return get


def film(**more):
    return {"type": "movie", "id": 1, "imdb_id": "tt0092099", "title": "Bir Film", "countries": ["US"], "overview": "Konu.", **more}


def said(*lines, sure=0.9):
    """A piece of the model's: each word is a third of a second, the lines a second and a half apart."""
    words, at = [], 0.0
    for l in lines:
        for w in l.split():
            words.append(O(start=at, end=at + 0.3, word=" " + w, probability=sure))
            at += 0.3
        at += 1.5
    return O(words=words)


TALK = [[0, 900, "Who are you?"], [2000, 2900, "I am your father."], [4000, 4900, "That is not true."], [6000, 6900, "Search your feelings."]]
TURKISH = ["Sen kimsin?", "Ben senin babanım.", "Bu doğru değil.", "Duygularını yokla."]


def numbered(lines):
    return [{"n": n, "t": t} for n, t in enumerate(lines, 1)]


def sleepy(folder, line):
    """Never comes back from the first one."""
    while True:
        x, u = line.recv()
        time.sleep(60) if u == "a0" else line.send({"v": st.EAR, "l": "en", "t": TALK})


class Finding(unittest.TestCase):
    def test_both_of_imdbs_addresses_are_known(self):
        self.assertEqual(("vi3890792985", "vi1111111111"), (st.named(MC), st.named(VI)))
        self.assertRegex(st.named(RT), r"^r[0-9a-f]{12}$")
        self.assertEqual("", st.named("https://example.com/a.mp4"))
        self.assertEqual("", st.named(RT.replace("https", "http")))

    def test_the_sharpest_first_and_only_1080p(self):
        get = web([("IMDb 1080p", VI), ("MUBI 720p", RT2), ("⭐ Rotten Tomatoes 1080p", RT), ("Başka 1080p", "https://example.com/a.mp4")], {})
        self.assertEqual([RT, VI], st.offered(film(), get))

    def test_a_title_nobody_has_is_no_error(self):
        def none(url, first=0):
            raise urllib.error.HTTPError(url, 404, "no", None, None)
        self.assertEqual([], st.offered(film(), none))

    def test_what_stands_in_the_file_is_believed(self):
        self.assertEqual({"w": 1920, "s": 120.0, "m": 0.7}, st.read(*head()))
        self.assertIsNone(st.read(b"<html>", 6))
        for bad in (head(width=1280), head(seconds=20), head(seconds=900), head(size=900_000_000)):
            self.assertFalse(st.fits(st.read(*bad)))

    def test_a_whole_one_goes_before_a_spot_and_the_closed_are_passed(self):
        self.assertEqual(VI, st.best([RT, MC, VI], web([], {MC: head(seconds=50), VI: head()}))["u"])
        self.assertEqual(MC, st.best([RT, MC], web([], {MC: head(seconds=50)}))["u"])
        self.assertIsNone(st.best([RT], web([], {})))

    def found(self, x, memory, heard, get, day=DAY):
        st.find({"picks": [x]}, memory, heard, day, get)
        return memory.get("tt0092099")

    def test_the_dub_goes_first(self):
        x = film(trailers=[{"k": "a", "n": "Türkçe dublaj fragman"}])
        self.assertIsNone(self.found(x, {}, {}, web([("Rotten Tomatoes 1080p", RT)], {RT: head()})))
        x = film(trailers=[{"k": "a", "n": "Türkçe altyazılı fragman"}])
        self.assertEqual(RT, self.found(x, {}, {}, web([("Rotten Tomatoes 1080p", RT)], {RT: head()}))["u"])

    def test_the_one_that_was_listened_to_stays_with_its_address_of_today(self):
        memory = {"tt0092099": {"day": "2026-12-29", "u": MC, "k": "vi3890792985", "s": 120}}
        new = MC.replace("Signature=a", "Signature=z")
        got = self.found(film(), memory, {}, web([("Rotten Tomatoes 1080p", RT), ("IMDb 1080p", new)], {RT: head(), new: head()}))
        self.assertEqual(new, got["u"])

    def test_a_newer_trailer_takes_the_olds_place_the_same_day(self):
        memory = {"tt0092099": {"day": "2026-12-30", "u": RT, "k": st.named(RT), "s": 120}}
        got = self.found(film(), memory, {}, web([("Rotten Tomatoes 1080p", RT2)], {RT: head(), RT2: head()}))
        self.assertEqual(RT2, got["u"])

    def test_one_that_is_gone_leaves(self):
        memory = {"tt0092099": {"day": "2026-12-29", "u": RT, "k": st.named(RT), "s": 120}}
        self.assertNotIn("u", self.found(film(), memory, {}, web([], {})))

    def test_nobody_answers_and_what_was_heard_stays(self):
        k = st.named(RT)
        memory = {"tt0092099": {"day": "2026-12-01", "u": RT, "k": k, "s": 120}}
        heard = {k: {"v": 1, "l": "en", "t": TALK}, "vi3890792985": {"v": 1, "l": "en", "t": TALK}, "old": {"v": 1, "l": "en", "t": TALK, "gone": "2026-10-01"}}
        self.assertEqual(RT, self.found(film(), memory, heard, web(None, {RT: head()}))["u"])
        self.assertEqual({k, "vi3890792985"}, set(heard))
        self.assertNotIn("gone", heard[k])

    def test_one_with_nothing_to_write_down_gives_way_to_the_titles_other(self):
        heard = {st.named(RT): {"v": st.EAR, "l": "en", "t": []}}
        get = web([("Rotten Tomatoes 1080p", RT), ("IMDb 1080p", MC)], {RT: head(), MC: head()})
        memory = {"tt0092099": {"day": "2026-12-29", "u": RT, "k": st.named(RT), "s": 120}}
        self.assertEqual("vi3890792985", self.found(film(), memory, heard, get)["k"])


class Hearing(unittest.TestCase):
    def test_a_line_for_each_sentence(self):
        got = st.chosen([said("Who are you?", "I am your father.", "That is not true.", "Search your feelings.")], "en")
        self.assertEqual([t for _, _, t in TALK], [t for _, _, t in got["t"]])
        self.assertEqual([0, 900], got["t"][0][:2])

    def test_without_full_stops_it_is_cut_where_the_speaker_waits(self):
        got = st.chosen([said("we have to go now", "they are coming", "take the children", "do not look back")], "en")
        self.assertEqual(["we have to go now", "they are coming", "take the children", "do not look back"], [t for _, _, t in got["t"]])
        long = st.sentences([(w.start, w.end, w.word, 1) for w in said(" ".join(["seven words and then comes a comma,"] * 12)).words])
        self.assertTrue(all(len(t) <= 100 and t.endswith("comma,") for _, _, t, _ in long[:-1]), long)
        self.assertEqual(84, sum(len(t.split()) for _, _, t, _ in long))

    def test_a_sentences_first_word_goes_with_the_rest_of_it(self):
        got = st.chosen([said("I don't think so.", "But", "what if I see something?", "Odysseus,", "don't you remember?")], "en")["t"]
        self.assertEqual(["I don't think so.", "But what if I see something?", "Odysseus,", "don't you remember?"], [t for _, _, t in got])
        self.assertEqual(4500, got[1][0], "when the rest is said")

    def test_a_name_is_not_an_end(self):
        got = st.chosen([said("Good evening Mr. Bond.", "We meet again.", "Do you expect me to talk?", "No.")], "en")
        self.assertEqual("Good evening Mr. Bond.", got["t"][0][2])

    def test_each_listens_to_its_own_part_and_all_are_put_together(self):
        d = {"picks": [film(id=n, imdb_id=f"tt000000{n}") for n in range(5)]}
        memory = {f"tt000000{n}": {"u": f"a{n}", "k": f"k{n}"} for n in range(5)}
        done = []
        for n in range(2):
            st.hear(d, memory, {}, 1, lambda x, u: done.append(u) or {"v": st.EAR, "l": "en", "t": []}, (n, 2))
        self.assertEqual(["a0", "a2", "a4", "a1", "a3"], done)

    def test_one_that_never_ends_is_cut_off_and_given_up_the_second_time(self):
        d = {"picks": [film(id=n, imdb_id=f"tt000000{n}") for n in range(2)]}
        memory = {f"tt000000{n}": {"u": f"a{n}", "k": f"k{n}"} for n in range(2)}
        listen = st.Ear("", limit=1.5, work=sleepy)
        heard = {}
        st.hear(d, memory, heard, 1, listen)
        self.assertEqual({"k0": {"late": 1}, "k1": {"v": st.EAR, "l": "en", "t": TALK}}, heard)
        self.assertEqual(["k0"], [k for _, _, k in st.to_hear(d, memory, heard)])
        st.hear(d, memory, heard, 1, listen)
        self.assertEqual([], st.to_hear(d, memory, heard))
        self.assertTrue(st.useless(heard["k0"], film()), "the title's other trailer may do")
        self.assertEqual("", st.ready(film(), heard["k0"]))

    def test_what_is_doubted_or_made_up_is_not_shown(self):
        self.assertEqual([], st.chosen([said(*[t for _, _, t in TALK], sure=0.6)], "en")["t"])
        self.assertEqual([t for _, _, t in TALK], [t for _, _, t in st.chosen([said(*[t for _, _, t in TALK]), said("Kill all of them.", sure=0.3)], "en")["t"]])
        self.assertEqual(4, len(st.chosen([said(*[t for _, _, t in TALK]), said("Thank you.", sure=0.6)], "en")["t"]))
        self.assertEqual(5, len(st.chosen([said(*[t for _, _, t in TALK]), said("Thank you.", sure=0.95)], "en")["t"]))
        self.assertEqual([], st.chosen([said("Only this.")], "en")["t"])
        got = st.chosen([said(*[t for _, _, t in TALK]), said("Thanks for watching!"), said("Subtitles by nobody.")], "en")
        self.assertEqual(4, len(got["t"]))
        self.assertEqual(4, len(st.chosen([said("Go!", "Go!", "Go!", "Go!", "Now we run.", "Stay with me.", "It is over.")], "en")["t"]))

    def test_loudness(self):
        self.assertEqual(-22.4, st.loudness("    I:         -22.4 LUFS"))
        self.assertIsNone(st.loudness("    I:         -70.0 LUFS"))


class Turkish(unittest.TestCase):
    def setUp(self):
        self.k = st.named(RT)
        self.d = {"picks": [film()], "top10": [film()]}
        self.memory = {"tt0092099": {"day": "2026-12-30", "u": RT, "k": self.k, "s": 120}}
        self.heard = {self.k: {"v": st.EAR, "l": "en", "t": TALK, "lu": -23.0}}

    def test_line_for_line(self):
        lines = [t for _, _, t in TALK]
        self.assertEqual(TURKISH, st.good(lines, numbered(TURKISH)))
        self.assertEqual(TURKISH, st.good(lines, numbered(TURKISH)[::-1]), "each by its number")
        self.assertIsNone(st.good(lines, numbered(TURKISH[:3])))
        self.assertIsNone(st.good(lines, numbered(lines)), "came back as it went")
        self.assertIsNone(st.good(lines, numbered(["Sen kimsin?", "", "", ""])))
        self.assertIsNone(st.good(lines, None))
        self.assertIsNone(st.good(lines, TURKISH))
        # One of many that was not understood is passed over, and moves no other.
        self.assertEqual(TURKISH + [""] + TURKISH, st.good(lines + ["Mumble."] + lines, [o for o in numbered(TURKISH + ["x"] + TURKISH) if o["n"] != 5]))

    def test_nothing_reaches_the_tv_before_its_lines(self):
        words = {}
        st.settle(self.d, self.memory, self.heard, words)
        self.assertNotIn("net", self.d["picks"][0])
        st.say(self.d, self.memory, self.heard, ask=lambda rows: [{"id": rows[0]["id"], "lines": numbered(TURKISH)}], pause=0)
        st.settle(self.d, self.memory, self.heard, words)
        for row in ("picks", "top10"):
            self.assertEqual({"u": RT, "k": self.k, "l": "tr", "lu": -23.0}, self.d[row][0]["net"])
        self.assertEqual({self.k: {"e": [[a, b, t] for (a, b, _), t in zip(TALK, TURKISH)]}}, words)

    def test_a_title_of_ours_dubbed_for_abroad_is_not_shown(self):
        hindi = {"v": st.EAR, "l": "hi", "t": TALK, "tr": TURKISH, "hv": st.HAND}
        self.assertEqual("", st.ready(film(countries=["TR"]), hindi))
        self.assertTrue(st.useless(hindi, film(countries=["TR"])), "its other trailer may speak Turkish")
        self.assertEqual("l", st.ready(film(countries=["IN"]), hindi))
        self.assertFalse(st.useless(hindi, film(countries=["IN"])))

    def test_what_nobody_said_is_not_shown(self):
        x = film(title="The Batman", cast=[{"role": "Carmine Falcone"}, {"role": "The Riddler (voice)"}, {"role": "Bruce Wayne / Batman"}])
        for no in ("Carmine Falcone, The Riddler, Carmine Falcone,", "The Riddler, Carmine Falcone, The Ridd", "Gracias por ver el video.", "한글자막 by 한효주",
                   "Sous-titrage Société Radio-Canada", "Субтитры делал DimaTorzok", "Thanks for watching!"):
            self.assertFalse(st.real(x, 0, 3000, no), no)
        for yes in ("Carmine Falcone.", "Batman, Batman!", "The Batman, Carmine Falcone.", "I am the Batman.", "Bruce Wayne, you are the Riddler's friend.", "No, no, no!", "Thank you."):
            self.assertTrue(st.real(x, 0, 3000, yes), yes)
        self.assertFalse(st.real(x, 0, 300, "We'll be right back."), "in no time")
        self.heard[self.k].update(t=TALK + [[8000, 9000, "Amara.org"]], tr=TURKISH + ["Amara.org"], hv=st.HAND)
        words = {}
        st.settle(self.d, self.memory, self.heard, words)
        self.assertEqual(TURKISH, [t for _, _, t in words[self.k]["e"]])

    def test_another_language_may_have_lines_in_its_picture(self):
        self.heard[self.k].update(l="ja", tr=TURKISH, hv=st.HAND)
        words = {}
        st.settle(self.d, self.memory, self.heard, words)
        self.assertEqual(1, words[self.k]["h"])

    def test_a_turkish_film_needs_no_lines_and_a_foreign_one_said_to_be_turkish_is_not_believed(self):
        self.heard[self.k].update(l="tr")
        words = {}
        st.settle(self.d, self.memory, self.heard, words)
        self.assertNotIn("net", self.d["picks"][0])
        self.d["picks"][0]["countries"] = ["TR"]
        st.settle({"picks": [self.d["picks"][0]]}, self.memory, self.heard, words)
        self.assertEqual(1, self.d["picks"][0]["net"]["d"])
        self.assertEqual({}, words)

    def test_one_that_does_not_come_back_whole_is_asked_alone_and_then_left(self):
        asked = []

        def ask(rows):
            asked.append(len(rows))
            return [{"id": r["id"], "lines": numbered(TURKISH[:2])} for r in rows]
        other = film(id=2, imdb_id="tt0000002")
        self.d["picks"].append(other)
        self.memory["tt0000002"] = {"day": "2026-12-30", "u": RT2, "k": st.named(RT2), "s": 120}
        self.heard[st.named(RT2)] = {"v": st.EAR, "l": "en", "t": TALK}
        for _ in range(st.TRIES + 1):
            st.say(self.d, self.memory, self.heard, ask=ask, pause=0)
        self.assertEqual([2, 1, 1] * st.TRIES, asked)
        words = {}
        st.settle(self.d, self.memory, self.heard, words)
        self.assertEqual({}, words)

    def test_when_the_day_is_used_up_the_rest_waits(self):
        def ask(rows):
            raise st.Enough("Gemini 429")
        st.say(self.d, self.memory, self.heard, ask=ask, pause=0)
        self.assertNotIn("tr", self.heard[self.k])
        self.assertNotIn("no", self.heard[self.k])


if __name__ == "__main__":
    unittest.main()
