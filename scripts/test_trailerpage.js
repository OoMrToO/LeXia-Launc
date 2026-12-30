// The trailer page's own script (TrailerWebPage), run against a fake YouTube player.
// No device, no network (pr-build). 22 Aralık: the first trailer opened slowly, the next one was
// asked for while YouTube's player was still loading, and was lost.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const { simulate, whole, kotlin } = require("./youtube_sim.js");

const dir = path.join(__dirname, "../app/src/main/java/tv/lexia/launcher");
const heroWeb = fs.readFileSync(path.join(dir, "HeroWeb.kt"), "utf8");
const page = fs.readFileSync(path.join(dir, "TrailerWebPage.kt"), "utf8");
const cut = (text, a, b) => {
  const from = text.indexOf(a);
  assert.ok(from >= 0, `${a} not found`);
  return text.slice(from + a.length, text.indexOf(b, from + a.length));
};
const SUBS = cut(heroWeb, 'const val SUBS_JS = """', '"""');
const FLOW = cut(heroWeb, 'const val FLOW_JS = """', '"""');

const TRIM = kotlin("TrailerTrim.kt", "JS");
const INSIDE = kotlin("TubeInside.kt", "PAGE_JS");

/** The page's script as the TV loads it with [first] at [start]. */
function pageScript(first, start, held = false) {
  const script = cut(page, '<script src="https://www.youtube.com/iframe_api"></script>', "</script></body>")
    .replace("<script>", "")
    .replaceAll("$first", () => first)
    .replaceAll("$start", () => String(start))
    .replace("$dubbed", () => "false")
    .replace("$held", () => String(held))
    .replace("${HeroWeb.SUBS_JS}", () => SUBS)
    .replace("${HeroWeb.FLOW_JS}", () => FLOW)
    .replace("${TubeInside.PAGE_JS}", () => INSIDE)
    .replace("$sharp", "hd1440")
    .replace("${TrailerTrim.JS}", () => TRIM);
  assert.ok(!script.includes("${"), "a Kotlin value this test does not fill in");
  return script;
}

/** What the page has before YouTube's script came: that one holds back all that stands after it. */
const EARLY = cut(page, '<div id="p1"></div></div>', '<script src="https://www.youtube.com/iframe_api">')
  .replaceAll("<script>", "").replaceAll("</script>", "");

/**
 * The page as the TV loads it with [first] at [start], and a fake YouTube that is ready when told. [video].early: what
 * the TV says to it while YouTube's script is still on its way.
 */
function open(first, start = 0, video = {}) {
  const v = { author: "Netflix", title: "Fragman", length: 120, now: start, state: -1, ...video };
  const timers = [];
  const every = [];
  const script = pageScript(first, start, video.held);
  const calls = [];
  const players = {};
  const boxes = { w0: { style: {} }, w1: { style: {} } };
  class Player {
    constructor(id, opts) {
      this.id = id;
      this.opts = opts;
      players[id] = this;
      calls.push(["new", id, opts.videoId, opts.playerVars.start || 0]);
    }
    setVolume() {}
    getVolume() { return 0; }
    playVideo() { calls.push(["play", this.id]); }
    pauseVideo() { calls.push(["pause", this.id]); }
    seekTo(t) { v.now = t; calls.push(["seek", t]); }
    stopVideo() { calls.push(["stop", this.id]); }
    loadVideoById(v, s) { calls.push(s ? ["load", this.id, v, s] : ["load", this.id, v]); }
    cueVideoById(v) { calls.push(["cue", this.id, v]); }
    getPlayerState() { return v.state; }
    getVideoData() { return { author: v.author, title: v.title, video_id: v.id || first }; }
    getDuration() { return v.length; }
    getCurrentTime() { return v.now; }
    getPlaybackQuality() { return ""; }
    getOption() { return []; }
    setOption() {}
    loadModule() {}
    unloadModule() {}
  }
  const ctx = {
    document: { title: "", getElementById: (id) => boxes[id] },
    YT: { Player },
    setInterval: (f) => { every.push(f); return every.length; }, clearInterval: () => {},
    setTimeout: (f, ms) => { timers.push([f, ms]); return timers.length; }, clearTimeout: (n) => { if (timers[n - 1]) timers[n - 1] = [() => {}, 0]; },
    addEventListener: (type, f) => { if (type === "message") ears.push(f); },
  };
  ctx.window = ctx;
  const ears = [];
  vm.createContext(ctx);
  vm.runInContext(EARLY.replaceAll("$held", String(!!video.held)), ctx);
  const born = ctx.document.title;
  if (video.early) vm.runInContext(video.early, ctx);
  vm.runInContext(script, ctx);
  return {
    calls,
    born,
    fail: (code, id = "p0") => players[id].opts.events.onError({ target: players[id], data: code }),
    run: (js) => vm.runInContext(js, ctx),
    apiReady: () => vm.runInContext("onYouTubeIframeAPIReady()", ctx),
    ready: (id = "p0") => players[id].opts.events.onReady({ target: players[id] }),
    state: (n, id = "p0") => { v.state = n; players[id].opts.events.onStateChange({ target: players[id], data: n }); },
    v,
    timers,
    title: () => ctx.document.title,
    word: (data, origin = "https://www.youtube.com") => ears.forEach((f) => f({ data, origin })),
    tick: () => every.forEach((f) => f()),
    later: () => timers.splice(0).forEach(([f]) => f()),
  };
}

test("the page's trailer plays, from where it was left", () => {
  const p = open("AAAAAAAAAAA", 12);
  p.apiReady();
  p.ready();
  assert.deepStrictEqual(p.calls, [["new", "p0", "AAAAAAAAAAA", 12], ["play", "p0"]]);
});

test("another trailer asked for before YouTube's script came is the one made", () => {
  const p = open("AAAAAAAAAAA", 12);
  p.run("play('BBBBBBBBBBB')");
  p.apiReady();
  p.ready();
  assert.deepStrictEqual(p.calls, [["new", "p0", "BBBBBBBBBBB", 0], ["play", "p0"]]);
});

test("another trailer asked for while the player loads plays when it is ready, not the first", () => {
  const p = open("AAAAAAAAAAA", 12);
  p.apiReady();
  p.run("play('BBBBBBBBBBB')");
  p.ready();
  assert.deepStrictEqual(p.calls, [["new", "p0", "AAAAAAAAAAA", 12], ["load", "p0", "BBBBBBBBBBB"]]);
});

test("a second trailer asked for once the player is ready loads at once", () => {
  const p = open("AAAAAAAAAAA");
  p.apiReady();
  p.ready();
  p.run("play('BBBBBBBBBBB')");
  assert.deepStrictEqual(p.calls.at(-1), ["load", "p0", "BBBBBBBBBBB"]);
});

// kullanıcı, 29 Aralık: no empty wait; the page stands ready beside LeXia's own player.
test("made ready it does not play, and starts at once when it is asked for", () => {
  const p = open("AAAAAAAAAAA", 0, { held: true });
  p.apiReady();
  p.ready();
  assert.deepStrictEqual(p.calls, [["new", "p0", "AAAAAAAAAAA", 0]]);
  p.run("play('AAAAAAAAAAA',0)");
  assert.deepStrictEqual(p.calls.slice(1), [["play", "p0"]]);
});

test("made ready, another trailer or another second is loaded; asked before it is ready it is not lost", () => {
  const p = open("AAAAAAAAAAA", 0, { held: true });
  p.apiReady();
  p.ready();
  p.run("play('AAAAAAAAAAA',30)");
  assert.deepStrictEqual(p.calls.at(-1), ["load", "p0", "AAAAAAAAAAA", 30]);
  const q = open("AAAAAAAAAAA", 0, { held: true });
  q.apiReady();
  q.run("play('AAAAAAAAAAA',0)");
  q.ready();
  assert.deepStrictEqual(q.calls.at(-1), ["play", "p0"]);
});

// 30 Aralık (336: "Fragman yükleniyor da kalıyor filmlerde"): "Fragman" pressed while the page made ready was still
// loading. What it was told was lost, and it stood there for good.
test("told to play before YouTube's script came, it plays as soon as it can", () => {
  const told = "noSubs=true;sharp('hd1080');play('AAAAAAAAAAA',0)";
  const p = open("AAAAAAAAAAA", 0, { held: true, early: told });
  assert.strictEqual(p.run("noSubs"), true, "a dubbed one stays without subtitles");
  p.apiReady();
  p.ready();
  assert.deepStrictEqual(p.calls, [["new", "p0", "AAAAAAAAAAA", 0], ["play", "p0"]]);
  const q = open("AAAAAAAAAAA", 0, { held: true, early: "noSubs=false;sharp('hd1080');play('BBBBBBBBBBB',7)" });
  q.apiReady();
  q.ready();
  assert.deepStrictEqual(q.calls, [["new", "p0", "BBBBBBBBBBB", 7], ["play", "p0"]]);
});

test("the page made ready says when it can be told anything; one that plays by itself does not", () => {
  assert.strictEqual(open("AAAAAAAAAAA", 0, { held: true }).born, "l");
  assert.strictEqual(open("AAAAAAAAAAA").born, "");
});

test("closed or gone, found out while it was made ready: told when it is asked for, not waited for", () => {
  const p = open("AAAAAAAAAAA", 0, { held: true });
  p.apiReady();
  p.ready();
  p.fail(150);
  assert.ok(!p.title().startsWith("e:"), "nobody listens yet");
  p.run("play('AAAAAAAAAAA',0)");
  assert.strictEqual(p.title(), "e:150");
  p.run("play('BBBBBBBBBBB')");
  assert.deepStrictEqual(p.calls.at(-1), ["load", "p0", "BBBBBBBBBBB"]);
  assert.strictEqual(p.title(), "");
});

test("a bad moment while it was made ready: the same one is loaded anew", () => {
  const p = open("AAAAAAAAAAA", 0, { held: true });
  p.apiReady();
  p.ready();
  p.fail(5);
  p.run("play('AAAAAAAAAAA',0)");
  assert.deepStrictEqual(p.calls.at(-1), ["load", "p0", "AAAAAAAAAAA"]);
});

test("a marathon's next trailer, ready in the hidden player, still starts there", () => {
  const p = open("AAAAAAAAAAA");
  p.apiReady();
  p.ready();
  p.run("prep('BBBBBBBBBBB')");
  p.ready("p1");
  p.run("play('BBBBBBBBBBB')");
  assert.deepStrictEqual(p.calls.at(-1), ["play", "p1"]);
});

// kullanıcı, 23 Aralık: "başta kendi logosu, sonunda gereksiz bir renkli ekran" (a video of 2:41, the film from 0:02, the screen at 2:20).
const ZELDA = { author: "Box Office Türkiye", title: "The Legend of Zelda | Altyazılı Fragman - 30 Nisan 2027'de Sinemalarda", length: 161 };
function playing(video, start = 0) {
  const p = open("L6lmu3Sl3EI", start, video);
  p.apiReady();
  p.ready();
  p.state(1);
  return p;
}

test("Box Office Türkiye: the logo is passed while the picture still covers the screen", () => {
  const p = playing(ZELDA);
  assert.deepStrictEqual(p.calls.at(-1), ["seek", 2]);
  assert.strictEqual(p.title(), "", "not told as playing yet");
  p.state(2);
  assert.strictEqual(p.title(), "", "nor as paused");
  p.state(3);
  p.state(1);
  assert.ok(p.title().startsWith("p|Box Office Türkiye|"));
  assert.strictEqual(p.calls.filter((c) => c[0] === "seek").length, 1);
});

test("Box Office Türkiye: it ends just as the coloured screen would come up", () => {
  const p = playing(ZELDA);
  p.state(1);
  p.v.now = 139.3;
  p.tick();
  assert.ok(!p.calls.some((c) => c[0] === "pause"));
  p.v.now = 140.3;
  p.tick();
  const soon = p.timers.filter(([, ms]) => ms > 250 && ms < 350);
  assert.strictEqual(soon.length, 1, "the last look is timed");
  p.v.now = 140.6;
  soon[0][0]();
  assert.strictEqual(p.title(), "end");
  assert.deepStrictEqual(p.calls.at(-1), ["pause", "p0"]);
  p.state(2);
  assert.strictEqual(p.title(), "end", "this pause is not the viewer's");
});

test("Box Office Türkiye: the bar knows the film's own part, and skipping stays in it", () => {
  const p = playing(ZELDA);
  p.state(1);
  p.v.now = 10;
  assert.strictEqual(p.run("place()"), "10|140.6|1|2");
  p.run("seek(-30)");
  assert.strictEqual(p.v.now, 2);
  p.v.now = 135;
  p.run("seek(10)");
  assert.strictEqual(p.v.now, 139.6);
});

test("the length known exactly only later: the cut and the bar follow it", () => {
  const p = playing({ ...ZELDA, length: 162 });
  p.state(1);
  p.v.now = 100;
  p.v.length = 160.5;
  p.tick();
  assert.strictEqual(p.run("place()"), "100|140.1|1|2");
  p.v.now = 140.1;
  p.tick();
  assert.strictEqual(p.title(), "end");
});

test("Box Office Türkiye: picked up where it was left; left in the coloured screen, from the start", () => {
  const p = playing(ZELDA, 72);
  assert.ok(!p.calls.some((c) => c[0] === "seek"));
  const q = playing(ZELDA, 150);
  assert.deepStrictEqual(q.calls.at(-1), ["seek", 2]);
});

test("Box Office Türkiye: YouTube says nothing after the jump: told all the same, but never for another trailer", () => {
  const p = playing(ZELDA);
  p.later();
  assert.ok(p.title().startsWith("p|"));
  const q = playing(ZELDA);
  q.run("play('BBBBBBBBBBB')");
  q.later();
  assert.strictEqual(q.title(), "");
});

test("the others play to their end: distributors, Box Office Türkiye's old videos, a card nobody told of", () => {
  for (const video of [{ author: "WarnerBrosTurkey", title: "F1 | Türkçe Alt Yazılı Fragman" }, { author: "Netflix", title: "X | Trailer" }, { author: "Box Office Türkiye", title: "Ayla - Fragman" }]) {
    const p = playing({ ...video, length: 120 });
    assert.ok(p.title().startsWith("p|"), video.title);
    assert.ok(!p.calls.some((c) => c[0] === "seek"));
    p.v.now = 100;
    assert.strictEqual(p.run("place()"), "100|120|1|0");
    p.v.now = 119.5;
    p.tick();
    assert.notStrictEqual(p.title(), "end", video.title);
  }
});

// kullanıcı, 24 Aralık: "bazı kanallar logo veriyo, bazı fragmanlar erken kapanıyor sonunu göremiyorum".
test("a page's own card is left out where YouTube's end screen starts, and the bar ends there; a film under it is not cut", () => {
  for (const [author, cutAt] of [["Netflix", 108.2], ["Apple TV", 108.2], ["WarnerBrosTurkey", 0]]) {
    const p = playing({ author, title: "X | Trailer", length: 120 });
    p.v.now = 100;
    p.word("lexia|L6lmu3Sl3EI|108200");
    p.tick();
    assert.strictEqual(p.run("place()"), `100|${cutAt || 120}|1|0`, author);
    p.run("seek(30)");
    assert.strictEqual(p.v.now, cutAt ? 107.2 : 130, "skipping stays before the card");
    p.v.now = 108.2;
    p.tick();
    assert.strictEqual(p.title() === "end", !!cutAt, author);
    p.tick();
    p.state(2);
    assert.strictEqual(p.title() === "end", !!cutAt, "told once, and its pause is not the viewer's");
  }
  const p = playing({ author: "Netflix", title: "X | Trailer", length: 120 });
  p.word("lexia|BBBBBBBBBBB|50000");
  p.word("lexia|L6lmu3Sl3EI|50000", "https://example.com");
  p.v.now = 100;
  p.tick();
  assert.strictEqual(p.run("place()"), "100|120|1|0", "another trailer's, another page's");
});

test("told before it plays: the end is right from the first moment", () => {
  const p = open("L6lmu3Sl3EI", 0, { author: "Netflix", title: "X | Trailer", length: 120 });
  p.apiReady();
  p.word("lexia|in");
  p.word("lexia|L6lmu3Sl3EI|108200");
  p.ready();
  p.v.now = 1;
  p.state(1);
  assert.strictEqual(p.run("place()"), "1|108.2|1|0");
});

test("the next trailer in the same player: its logo is passed too", () => {
  const p = playing(ZELDA);
  p.state(1);
  p.run("play('BBBBBBBBBBB')");
  p.v.now = 0;
  p.state(1);
  assert.strictEqual(p.calls.filter((c) => c[0] === "seek").length, 2);
  assert.strictEqual(p.title(), "");
  p.state(1);
  assert.ok(p.title().startsWith("p|"));
});

// kullanıcı, 24 Aralık (TV fotoğrafı): the trailer stuck, and YouTube's title, "Diğer videolar" and logo
// stood on the screen. Against the player as it really behaves (youtube_sim.js).
const box = () => ({ w0: { style: { top: "-20vh", height: "140vh" } }, w1: { style: { top: "-20vh" } } });
const PLAYER = "player";
const real = (o = {}) => simulate(pageScript("oAmCTknTA6I", 0), { boxes: box(), ...o });

test("the trailer sticks: the film's picture covers it, and it goes on where it was, with nothing of YouTube's on it", () => {
  const p = real();
  p.go(20);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 1;
  assert.ok(p.until(p.covered, 5), "covered soon after it stuck");
  const at = p.at();
  p.go(6);
  p.yt.rate = 3;
  assert.ok(p.until(() => !p.covered(), 9), "back within 9 s of the line's return");
  assert.strictEqual(p.yt.pace, 1, "at its own speed");
  const back = p.clock();
  p.go(15);
  assert.deepStrictEqual(p.said(), ["p", "w", "c"]);
  assert.strictEqual(whole(p.seen), "");
  assert.deepStrictEqual(p.seen.filter((s) => s.words), [], "YouTube's words on the screen");
  const after = p.seen.filter((s) => s.now > back);
  assert.ok(Math.abs(after[0].pos - at) < 0.3, `went on at ${after[0].pos}, stuck at ${at}`);
  assert.deepStrictEqual(after.filter((s) => s.sign), [], "its sign in the middle");
  assert.ok(after[10].captions, "the captions are back with the picture");
});

test("a slow line: one longer wait, not one after another", () => {
  const p = real();
  p.go(12);
  p.yt.end = p.yt.pos + 0.5;
  p.yt.rate = 0.6;
  assert.ok(p.until(p.covered, 10));
  assert.ok(p.until(() => !p.covered(), 40));
  const from = p.clock();
  p.until(p.covered, 30);
  assert.ok(p.clock() - from >= 15000, `stuck again after ${p.clock() - from} ms`);
  assert.strictEqual(whole(p.seen), "");
  assert.deepStrictEqual(p.seen.filter((s) => s.words), []);
});

test("a very slow line: it does not wait for ever, and nothing is skipped or seen twice", () => {
  for (const [rate, most] of [[0.25, 20], [0.08, 45]]) {
    const p = real();
    p.go(12);
    p.yt.end = p.yt.pos + 0.2;
    p.yt.rate = rate;
    assert.ok(p.until(p.covered, 10));
    assert.ok(p.until(() => !p.covered(), most), `at ${rate}`);
    p.go(1);
    assert.strictEqual(whole(p.seen), "", `at ${rate}`);
  }
});

test("a player that does not tell how much is loaded is not waited for", () => {
  const p = real({ tells: false });
  assert.ok(p.until(() => !p.covered(), 1.5));
});

test("it starts once some seconds of it are here, and at once on a good line", () => {
  const slow = real({ rate: 1.5 });
  assert.ok(slow.until(() => !slow.covered(), 12));
  assert.ok(slow.yt.end - slow.yt.pos >= 4, `only ${(slow.yt.end - slow.yt.pos).toFixed(1)} s ahead`);
  slow.go(20);
  assert.deepStrictEqual(slow.said(), ["p"]);
  assert.ok(slow.seen[0].pos < 1.5, "from its first second");
  assert.strictEqual(slow.yt.pace, 1);
  const good = real();
  assert.ok(good.until(() => !good.covered(), 1.5), "a good line does not wait");
  good.go(8);
  assert.strictEqual(whole(good.seen), "");
});

test("little comes: it starts with two seconds in hand, and nothing at all is not shown", () => {
  const p = real({ rate: 0.6 });
  assert.ok(p.until(() => !p.covered(), 12));
  assert.ok(p.yt.end - p.yt.pos >= 2, `only ${(p.yt.end - p.yt.pos).toFixed(1)} s ahead`);
  const none = real();
  none.yt.rate = 0;
  none.yt.end = 1;
  none.go(30);
  assert.deepStrictEqual(none.said(), []);
});

test("even a blink is covered: YouTube's sign would stand in the middle for four seconds after it", () => {
  const p = real();
  p.go(20);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.go(0.8);
  p.yt.rate = 40;
  p.go(15);
  assert.deepStrictEqual(p.said(), ["p", "w", "c"]);
  assert.deepStrictEqual(p.seen.filter((s) => s.words), []);
  assert.deepStrictEqual(p.seen.filter((s) => s.now > 21500 && s.sign), []);
  assert.strictEqual(whole(p.seen), "");
  assert.ok(p.seen.at(-1).captions, "the captions come back");
});

test("captions found while it waits do not bring YouTube's words in", () => {
  const p = real({ captions: true, rate: 40 });
  p.until(() => !p.covered(), 3);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.1;
  p.go(0.2);
  p.run("subs(" + PLAYER + ")");
  p.go(5);
  p.yt.rate = 40;
  p.go(12);
  assert.deepStrictEqual(p.seen.filter((s) => s.words), []);
  assert.strictEqual(whole(p.seen), "");
});

function stuck(at = 20) {
  const p = real();
  p.go(at);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 5));
  return p;
}

test("the bar stands where the trailer stuck while its last seconds play unseen", () => {
  const p = stuck();
  const at = p.at();
  p.yt.rate = 5;
  while (p.covered()) { p.go(0.1); if (p.covered()) assert.ok(Math.abs(parseFloat(p.run("place()")) - at) < 0.1); }
});

test("OK while it waits pauses it there; OK again goes on from there", () => {
  for (const wait of [0.2, 2, 5]) {
    const p = stuck();
    const at = p.at();
    p.yt.rate = 2;
    p.go(wait);
    if (!p.covered()) continue;
    p.run("toggle()");
    assert.strictEqual(p.heard.at(-1)[1], "pause", `after ${wait} s`);
    p.go(10);
    assert.strictEqual(p.yt.playing, false, "stays paused");
    assert.ok(Math.abs(p.yt.pos - at) < 0.2);
    p.run("toggle()");
    p.go(8);
    assert.ok(p.heard.at(-1)[1].startsWith("p|") || p.heard.at(-1)[1].startsWith("q:"));
    assert.ok(p.yt.pos > at + 5);
    assert.deepStrictEqual(p.seen.filter((s) => s.words), []);
  }
});

test("skipping while it waits skips from where it stuck", () => {
  const p = stuck(40);
  const at = p.at();
  p.yt.rate = 20;
  p.go(1);
  p.run("seek(-10)");
  p.go(1.5);
  assert.ok(!p.covered());
  assert.ok(Math.abs(p.yt.pos - (at - 10)) < 2, `${p.yt.pos} from ${at}`);
  assert.ok(p.yt.playing);
});

test("pausing, going on and skipping keep YouTube's words outside the screen", () => {
  const p = real();
  p.go(12);
  for (const js of ["toggle()", "toggle()", "seek(10)", "seek(-10)", "toggle()", "seek(30)", "toggle()"]) { p.run(js); p.go(1.3); }
  p.go(8);
  assert.deepStrictEqual(p.seen.filter((s) => s.words), []);
  assert.ok(!p.said().includes("w"), "the viewer's own skip is not a trailer that stuck");
  assert.ok(p.seen.at(-1).captions);
});

test("leaving while it waits: nothing plays behind Home, and it goes on after", () => {
  for (const at of [0.1, 20]) {
    const p = real({ rate: at < 1 ? 1 : 40 });
    p.go(at < 1 ? 1.2 : at);
    if (at >= 1) { p.yt.rate = 0; p.yt.end = p.yt.pos + 0.2; assert.ok(p.until(p.covered, 5)); p.yt.rate = 40; }
    p.run("lexiaAway=rest()");
    p.go(15);
    assert.strictEqual(p.yt.playing, false, `left at ${at}`);
    p.run("if(lexiaAway){lexiaAway=false;goOn();}");
    p.go(8);
    assert.ok(p.yt.playing);
    assert.ok(!p.covered());
  }
});

test("the next trailer asked for while this one waits starts clean", () => {
  const p = stuck();
  p.run("play('BBBBBBBBBBB')");
  p.yt.rate = 40;
  p.go(6);
  assert.ok(!p.covered());
  assert.ok(p.yt.pos > 4 && p.yt.pos < 6.5, `at ${p.yt.pos}`);
  assert.strictEqual(p.yt.volume, 100);
});

test("the remote's own Pause and Play keys work while it waits, and after", () => {
  const p = stuck();
  const at = p.at();
  p.run("playNow()");
  p.go(1);
  assert.ok(p.covered(), "Play does not break the wait");
  p.run("pauseNow()");
  assert.strictEqual(p.heard.at(-1)[1], "pause");
  p.yt.rate = 40;
  p.go(5);
  assert.strictEqual(p.yt.playing, false);
  p.run("playNow()");
  p.go(3);
  assert.ok(p.yt.playing && !p.covered());
  assert.ok(p.yt.pos > at + 2);
  p.run("pauseNow()");
  p.go(0.2);
  assert.strictEqual(p.yt.playing, false);
});

test("let go while it waits (LeXia's own player takes over): it does not start by itself", () => {
  const p = stuck();
  p.run("halt()");
  p.yt.rate = 40;
  p.go(20);
  assert.strictEqual(p.yt.playing, false);
  assert.deepStrictEqual(p.said(), ["p", "w"]);
});

test("a trailer picked up from the middle goes back no further than where it was picked up", () => {
  const p = real({ rate: 3 });
  p.go(6);
  p.run("seek(60)");
  p.go(2);
  const from = p.yt.pos;
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 5));
  p.yt.rate = 20;
  let low = 999;
  while (p.covered()) { p.go(0.1); low = Math.min(low, p.yt.pos); }
  assert.ok(low >= from - 2.5, `back to ${low}, what is loaded starts at about ${from - 2}`);
});

test("the viewer's own skip may take a moment: the picture does not jump in front of it", () => {
  const p = real();
  p.go(12);
  p.yt.seekMs = 700;
  p.run("seek(10)");
  p.go(8);
  assert.deepStrictEqual(p.said().filter((m) => m !== "p"), []);
  p.yt.seekMs = 60_000;
  p.run("seek(10)");
  p.go(3);
  assert.ok(p.covered(), "one that does not come is covered");
});

test("a skip that does not come: it waits where the viewer went, not where they came from", () => {
  const p = real({ rate: 3 });
  p.go(6);
  const from = p.at();
  p.yt.rate = 1.5;
  p.yt.seekMs = 1200;
  p.run("seek(60)");
  assert.ok(p.until(p.covered, 3));
  assert.ok(Math.abs(parseFloat(p.run("place()")) - from - 60) < 1, `the bar at ${p.run("place()")}`);
  p.yt.seekMs = 250;
  assert.ok(p.until(() => !p.covered(), 20));
  assert.ok(p.yt.end - p.yt.pos >= 4, "with some seconds in hand");
  assert.ok(Math.abs(p.yt.pos - from - 60) < 1, `at ${p.yt.pos}`);
});

test("skips one after another add up, though YouTube still tells the old place", () => {
  const p = real();
  p.go(10);
  const from = p.at();
  for (let i = 0; i < 3; i++) { p.run("seek(10)"); p.go(0.1); }
  p.go(2);
  assert.ok(Math.abs(p.yt.pos - from - 30) < 3, `at ${p.yt.pos}, from ${from}`);
});

test("OK, then OK again while nothing comes: the second one goes on, it does not pause once more", () => {
  const p = real({ rate: 3 });
  p.go(6);
  p.yt.rate = 0;
  p.run("seek(60)");
  assert.ok(p.until(p.covered, 3));
  p.go(3);
  p.run("toggle()");
  assert.strictEqual(p.heard.at(-1)[1], "pause");
  assert.strictEqual(p.yt.playing, false);
  p.go(2);
  assert.strictEqual(p.yt.state, 3, "YouTube still says it waits");
  p.run("toggle()");
  assert.strictEqual(p.yt.playing, true);
  p.yt.rate = 40;
  p.go(3);
  assert.ok(p.yt.playing && p.yt.state === 1);
  p.run("toggle()");
  p.go(1);
  assert.strictEqual(p.yt.playing, false, "and pauses again when asked");
  // Paused by the viewer, leaving and coming back does not start it.
  assert.strictEqual(p.run("rest()"), false);
});

// Yumuşak duraklatma (24 Aralık): cut at once, the sound of a paused trailer ended with a hard edge.
test("paused, the sound goes down first and then it stops; going on, it comes up again", () => {
  const p = real();
  p.go(12);
  assert.strictEqual(p.yt.volume, 100);
  p.run("toggle()");
  assert.ok(p.yt.playing, "still plays while it goes quiet");
  const levels = [];
  while (p.yt.playing) { p.go(0.05); levels.push(p.yt.volume); assert.ok(levels.length < 6, "stops soon"); }
  assert.deepStrictEqual([...levels].sort((a, b) => b - a), levels, "down, never up");
  assert.ok(levels[0] > 30 && levels[0] < 100, `begins gently: ${levels}`);
  assert.strictEqual(levels.at(-1), 0, "silent as it stops");
  p.go(1);
  assert.strictEqual(p.heard.at(-1)[1], "pause");
  p.run("toggle()");
  p.go(0.05);
  assert.ok(p.yt.volume < 60, `up softly: ${p.yt.volume}`);
  p.go(1);
  assert.ok(p.yt.playing);
  assert.strictEqual(p.yt.volume, 100);
});

test("the next trailer asked for while this one goes quiet is not the one that stops", () => {
  const p = real();
  p.go(12);
  p.run("pauseNow();play('BBBBBBBBBBB')");
  p.go(6);
  assert.ok(p.yt.playing);
  assert.strictEqual(p.yt.volume, 100);
});

test("paused and the page left in the same moment: it stays paused after", () => {
  const p = real();
  p.go(12);
  p.run("pauseNow();lexiaAway=rest()");
  p.go(1);
  assert.strictEqual(p.yt.playing, false);
  p.run("if(lexiaAway){lexiaAway=false;goOn();}");
  p.go(1);
  assert.strictEqual(p.yt.playing, false);
  p.run("toggle()");
  p.go(1);
  assert.strictEqual(p.yt.volume, 100);
});

test("back from the film's page (its sound had gone down with the curtain): heard again, after a wait too", () => {
  const activity = fs.readFileSync(path.join(dir, "TrailerActivity.kt"), "utf8");
  const back = cut(activity, "if (curtainClosedForFilm) {", "openCurtain()").match(/web\?\.evaluateJavascript\("([^"]+)"/)[1];
  const p = real();
  p.go(12);
  p.run("fadeTo(0,420)");
  p.go(0.6);
  p.run("lexiaAway=rest()");
  p.go(5);
  assert.strictEqual(p.yt.volume, 0);
  p.run(back);
  p.run("if(lexiaAway){lexiaAway=false;goOn();}");
  p.go(3);
  assert.ok(p.yt.playing);
  assert.strictEqual(p.yt.volume, 100);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 5));
  p.yt.rate = 40;
  assert.ok(p.until(() => !p.covered(), 20));
  p.go(2);
  assert.strictEqual(p.yt.volume, 100, "heard after it stuck as well");
});

test("cut before the channel's own card, its last sound goes down with it; gone back, it is heard again", () => {
  const p = real({ inside: true, end: 107600 });
  p.go(8);
  p.run("seek(98)");
  assert.ok(p.until(() => p.yt.pos > 107.6 - 1.2 && p.yt.state === 1, 5), `at ${p.yt.pos}`);
  assert.strictEqual(p.yt.volume, 100);
  assert.ok(p.until(() => p.yt.volume < 60, 2), "goes down before the cut");
  p.run("seek(-10)");
  p.go(2);
  assert.strictEqual(p.yt.volume, 100, "gone back, heard again");
  assert.ok(p.until(() => p.heard.at(-1)[1] === "end", 12), `at ${p.yt.pos}`);
  assert.ok(p.yt.volume <= 15, `quiet at the cut: ${p.yt.volume}`);
  assert.ok(Math.abs(p.yt.pos - 107.6) < 0.2, `cut at ${p.yt.pos}`);
  p.run("play('BBBBBBBBBBB')");
  p.go(6);
  assert.strictEqual(p.yt.volume, 100, "the next one is heard");
});

// 24 Aralık: where the TV's web engine allows it, a script of LeXia's own runs inside YouTube's player (TubeInside).
const inside = (o = {}) => real({ inside: true, ...o });

test("with its words hidden inside, both boxes fit the screen from the start and stay so", () => {
  const p = inside();
  assert.deepStrictEqual([p.boxes.w0.style.height, p.boxes.w1.style.height], ["100vh", "100vh"]);
  p.go(10);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 12));
  p.run("play('BBBBBBBBBBB')");
  assert.deepStrictEqual([p.boxes.w0.style.height, p.boxes.w1.style.height], ["100vh", "100vh"]);
});

test("with its words hidden inside, a short stop just stands for a moment, and a long one is back at once", () => {
  const p = inside();
  p.go(20);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.go(5);
  p.yt.rate = 40;
  p.go(8);
  assert.ok(!p.said().includes("w"), "a short one is not covered");
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 12));
  p.go(4);
  p.yt.rate = 40;
  assert.ok(p.until(() => !p.covered(), 2));
  p.go(3);
  assert.strictEqual(whole(p.seen), "");
});

// 30 Aralık (kullanıcı, TV fotoğrafı: "yüklemeyi bekliyor, açıldı, kasıyor, sürekli bu ekranı gösteriyor").
test("with its words hidden inside, a slow line shows the trailer as soon as YouTube plays it, and its stops stand on its own picture", () => {
  const p = inside({ rate: 0.4 });
  assert.ok(p.until(() => !p.covered(), 4), "it waited for five seconds of the trailer to come");
  p.go(60);
  assert.ok(!p.said().includes("w"), "the film's picture came over it");
});

test("LeXia writes the subtitles itself: YouTube's stay off, unless LeXia could not have them", () => {
  const p = inside();
  p.go(14);
  assert.ok(!p.yt.track || !p.yt.track.languageCode);
  p.run("tubeSubs=true;subs(player)");
  p.go(2);
  assert.strictEqual(p.yt.track.translationLanguage.languageCode, "tr");
  p.run("play('BBBBBBBBBBB')");
  p.go(6);
  assert.ok(!p.yt.track || !p.yt.track.languageCode, "the next one starts without");
});
