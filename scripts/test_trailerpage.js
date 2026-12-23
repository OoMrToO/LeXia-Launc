// The trailer page's own script (TrailerActivity.load), run against a fake YouTube player.
// No device, no network (pr-build). 22 Aralık: the first trailer opened slowly, the next one was
// asked for while YouTube's player was still loading, and was lost.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const dir = path.join(__dirname, "../app/src/main/java/tv/lexia/launcher");
const heroWeb = fs.readFileSync(path.join(dir, "HeroWeb.kt"), "utf8");
const page = fs.readFileSync(path.join(dir, "TrailerActivity.kt"), "utf8");
const cut = (text, a, b) => {
  const from = text.indexOf(a);
  assert.ok(from >= 0, `${a} not found`);
  return text.slice(from + a.length, text.indexOf(b, from + a.length));
};
const SUBS = cut(heroWeb, 'const val SUBS_JS = """', '"""');

/** TrailerTrim.JS with its Kotlin numbers filled in. */
const trimSource = fs.readFileSync(path.join(__dirname, "../app/src/main/java/tv/lexia/launcher/TrailerTrim.kt"), "utf8");
const TRIM = trimSource.slice(trimSource.indexOf('const val JS = """') + 18, trimSource.lastIndexOf('"""'))
  .replace(/\$([A-Z]+)/g, (_, name) => trimSource.match(new RegExp(`const val ${name} = ([\\d_]+)`))[1].replace(/_/g, ""));

/** The page as the TV loads it with [first] at [start], and a fake YouTube that is ready when told. */
function open(first, start = 0, video = {}) {
  const v = { author: "Netflix", title: "Fragman", length: 120, now: start, state: -1, ...video };
  const timers = [];
  const every = [];
  const script = cut(page, '<script src="https://www.youtube.com/iframe_api"></script>', "</script></body>")
    .replace("<script>", "")
    .replace("${jsId(id)}", () => first)
    .replace("$start", () => String(start))
    .replace("${currentTrailerDubbed()}", () => "false")
    .replace("${HeroWeb.SUBS_JS}", () => SUBS)
    .replace("${TrailerTrim.JS}", () => TRIM);
  assert.ok(!script.includes("${"), "a Kotlin value this test does not fill in");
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
    loadVideoById(v) { calls.push(["load", this.id, v]); }
    cueVideoById(v) { calls.push(["cue", this.id, v]); }
    getPlayerState() { return v.state; }
    getVideoData() { return { author: v.author, title: v.title }; }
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
  };
  vm.createContext(ctx);
  vm.runInContext(script, ctx);
  return {
    calls,
    run: (js) => vm.runInContext(js, ctx),
    apiReady: () => vm.runInContext("onYouTubeIframeAPIReady()", ctx),
    ready: (id = "p0") => players[id].opts.events.onReady({ target: players[id] }),
    state: (n, id = "p0") => { v.state = n; players[id].opts.events.onStateChange({ target: players[id], data: n }); },
    v,
    timers,
    title: () => ctx.document.title,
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

test("the others play as they did", () => {
  for (const video of [{ author: "WarnerBrosTurkey", title: "F1 | Türkçe Alt Yazılı Fragman" }, { author: "Netflix", title: "X | Trailer" }, { author: "Box Office Türkiye", title: "Ayla - Fragman" }]) {
    const p = playing({ ...video, length: 120 });
    assert.ok(p.title().startsWith("p|"), video.title);
    assert.ok(!p.calls.some((c) => c[0] === "seek"));
    p.v.now = 100;
    assert.strictEqual(p.run("place()"), "100|120|1|0");
    p.tick();
    assert.notStrictEqual(p.title(), "end");
    p.v.now = 107;
    p.tick();
    assert.notStrictEqual(p.title(), "end");
    p.v.now = 107.6;
    p.tick();
    assert.strictEqual(p.title() === "end", video.author === "Netflix", video.title);
  }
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
