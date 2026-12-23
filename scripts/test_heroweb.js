// The embedded trailer page's script (HeroWeb.PAGE_JS + SUBS_JS), run against a fake YouTube player.
// No device, no network: `node --test scripts/` (pr-build). 20 Aralık: a trailer asked for while
// YouTube's player was still loading was lost, and the first film's trailer came up instead.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "../app/src/main/java/tv/lexia/launcher/HeroWeb.kt"), "utf8");
function constant(name) {
  const start = source.indexOf(`const val ${name} = """`);
  assert.ok(start >= 0, `${name} not found`);
  const from = source.indexOf('"""', start) + 3;
  return source.slice(from, source.indexOf('"""', from));
}
const SUBS = constant("SUBS_JS");
const PAGE = constant("PAGE_JS");

/** TrailerTrim.JS with its Kotlin numbers filled in. */
const trimSource = fs.readFileSync(path.join(__dirname, "../app/src/main/java/tv/lexia/launcher/TrailerTrim.kt"), "utf8");
const TRIM = trimSource.slice(trimSource.indexOf('const val JS = """') + 18, trimSource.lastIndexOf('"""'))
  .replace(/\$([A-Z]+)/g, (_, name) => trimSource.match(new RegExp(`const val ${name} = ([\\d_]+)`))[1].replace(/_/g, ""));

/** A page as HeroWeb loads it with [first], and a fake YouTube that becomes ready when told. */
function page(first, start = 0, video = {}) {
  const v = { author: "UIP Türkiye", title: "Fragman", length: 120, now: 0, ...video };
  const timers = [];
  const waits = [];
  let tick = null;
  const calls = [];
  const titles = [];
  let player = null;
  const box = { style: {} };
  const doc = { getElementById: (id) => (id === "w" ? box : null) };
  Object.defineProperty(doc, "title", {
    get: () => titles[titles.length - 1] || "",
    set: (t) => titles.push(String(t).replace(/#\d+$/, "")),
  });
  class Player {
    constructor(id, opts) {
      this.opts = opts;
      this.state = -1;
      player = this;
      calls.push(["new", opts.videoId, opts.playerVars.start, opts.playerVars.autoplay]);
    }
    mute() {}
    unMute() {}
    isMuted() { return true; }
    setVolume() {}
    getVolume() { return 0; }
    playVideo() { calls.push(["play"]); }
    stopVideo() { calls.push(["stop"]); }
    loadVideoById(o) { calls.push(["load", o.videoId, o.startSeconds]); }
    getVideoData() { return { author: v.author, title: v.title }; }
    getDuration() { return v.length; }
    getCurrentTime() { return v.now; }
    getPlayerState() { return v.state; }
    seekTo(t) { v.now = t; calls.push(["seek", t]); }
    getPlaybackQuality() { return ""; }
    setPlaybackRate(r) { calls.push(["rate", r]); }
    getOption() { return []; }
    setOption() {}
    loadModule() {}
    unloadModule() {}
  }
  const ctx = {
    document: doc,
    YT: { Player },
    setInterval: (f) => { tick = f; return 1; },
    clearInterval: () => { tick = null; },
    setTimeout: (f, ms) => { timers.push(f); waits.push([f, ms]); return waits.length; },
    clearTimeout: (n) => { if (waits[n - 1]) waits[n - 1] = null; },
  };
  vm.createContext(ctx);
  vm.runInContext(`var subsOn=false,want={v:'${first}',s:${start}};\n${SUBS}\n${TRIM}\n${PAGE}`, ctx);
  return {
    ctx,
    calls,
    titles,
    run: (js) => vm.runInContext(js, ctx),
    apiReady: () => vm.runInContext("onYouTubeIframeAPIReady()", ctx),
    playerReady: () => player.opts.events.onReady({ target: player }),
    state: (n) => { v.state = n; player.opts.events.onStateChange({ target: player, data: n }); },
    v,
    box,
    tick: () => tick && tick(),
    /** The trailer runs on by [sec], its clock and the page's own timers with it. */
    play(sec) {
      const from = v.now;
      for (let i = 1; i <= Math.round(sec * 20); i++) {
        v.now = Math.round((from + i / 20) * 100) / 100;
        for (let k = 0; k < waits.length; k++) if (waits[k] && (waits[k][1] -= 50) <= 0) { const f = waits[k][0]; waits[k] = null; f(); }
        if (i % 40 === 0 && tick) tick();
        if (titles.includes("end")) return v.now;
      }
      return v.now;
    },
    later: () => timers.splice(0).forEach((f) => f()),
  };
}

test("a trailer asked for before YouTube's script came is the one made and played", () => {
  const p = page("AAAAAAAAAAA");
  p.run("go('BBBBBBBBBBB',7)");
  p.apiReady();
  p.playerReady();
  assert.deepStrictEqual(p.calls[0], ["new", "BBBBBBBBBBB", 7, 0]);
  assert.deepStrictEqual(p.calls.at(-1), ["play"]);
});

test("a trailer asked for while YouTube's player gets ready replaces the first one", () => {
  const p = page("AAAAAAAAAAA");
  p.apiReady();
  p.run("go('BBBBBBBBBBB',7)");
  p.playerReady();
  assert.deepStrictEqual(p.calls.at(-1), ["load", "BBBBBBBBBBB", 7]);
  assert.ok(!p.calls.some((c) => c[0] === "play"), "the first film's trailer must not start");
});

test("the player is made without autoplay: nothing starts before it is asked", () => {
  const p = page("AAAAAAAAAAA", 3);
  p.apiReady();
  assert.deepStrictEqual(p.calls[0], ["new", "AAAAAAAAAAA", 3, 0]);
});

test("the first trailer plays when nothing else was asked meanwhile", () => {
  const p = page("AAAAAAAAAAA");
  p.apiReady();
  p.playerReady();
  assert.deepStrictEqual(p.calls.at(-1), ["play"]);
  assert.ok(p.titles.includes("r"), "the page says it is ready");
});

test("stopped while loading: nothing plays once ready", () => {
  const p = page("AAAAAAAAAAA");
  p.run("halt()");
  p.apiReady();
  p.playerReady();
  assert.ok(!p.calls.some((c) => c[0] === "play" || c[0] === "load"));
});

test("a stopped trailer that starts anyway is stopped and not reported", () => {
  const p = page("AAAAAAAAAAA");
  p.apiReady();
  p.playerReady();
  p.run("halt()");
  p.state(1);
  assert.deepStrictEqual(p.calls.at(-1), ["stop"]);
  assert.ok(!p.titles.some((t) => t.startsWith("p|")));
});

test("once ready, a new trailer loads at once and reports its channel", () => {
  const p = page("AAAAAAAAAAA");
  p.apiReady();
  p.playerReady();
  p.run("go('CCCCCCCCCCC',0)");
  assert.deepStrictEqual(p.calls.at(-1), ["load", "CCCCCCCCCCC", 0]);
  p.state(1);
  assert.strictEqual(p.titles.at(-1), "p|UIP Türkiye");
});

test("several asks while loading: only the last one plays", () => {
  const p = page("AAAAAAAAAAA");
  p.run("go('BBBBBBBBBBB',0)");
  p.run("halt()");
  p.run("go('DDDDDDDDDDD',12)");
  p.apiReady();
  p.run("go('EEEEEEEEEEE',4)");
  p.playerReady();
  assert.deepStrictEqual(p.calls[0], ["new", "DDDDDDDDDDD", 12, 0]);
  const started = p.calls.filter((c) => c[0] === "load" || c[0] === "play");
  assert.deepStrictEqual(started, [["load", "EEEEEEEEEEE", 4]]);
});

/** SUBS_JS alone against a fake player whose caption list comes late; timers run when told. */
function captions(tracksAfter, title = "Official Trailer") {
  const timers = [];
  const box = { style: { top: "-20vh", height: "140vh" } };
  const set = [];
  let unloaded = 0;
  let asked = 0;
  const player = {
    getOption: () => (++asked > tracksAfter ? [{ languageCode: "en", kind: "" }] : []),
    setOption: (m, k, v) => set.push(v),
    loadModule() {},
    unloadModule() { unloaded++; },
    getVideoData: () => ({ title }),
  };
  const ctx = {
    document: { getElementById: (id) => (id === "w" ? box : null) },
    setTimeout: (f) => { timers.push(f); return timers.length; },
  };
  vm.createContext(ctx);
  vm.runInContext(SUBS, ctx);
  ctx.p = player;
  return {
    box, set, timers,
    unloaded: () => unloaded,
    subs: (on) => vm.runInContext(`lexiaSubs(p,${on})`, ctx),
    tick: () => { const l = timers.splice(0); l.forEach((f) => f()); },
    run: (js) => vm.runInContext(js, ctx),
  };
}

test("captions that come late on a slow TV are waited for, not turned off", () => {
  const c = captions(5);
  c.subs(true);
  for (let i = 0; i < 5; i++) c.tick();
  assert.strictEqual(c.unloaded(), 0, "the captions module must not be unloaded while waiting");
  assert.strictEqual(JSON.stringify(c.set.at(-1)), JSON.stringify({ languageCode: "en", translationLanguage: { languageCode: "tr", languageName: "Türkçe" } }));
});

test("with captions on, the player fits the screen after YouTube's title has gone", () => {
  const c = captions(0);
  c.subs(true);
  assert.strictEqual(c.box.style.height, "140vh", "not at once: YouTube's title is still up");
  c.tick();
  assert.strictEqual(c.box.style.top, "0");
  assert.strictEqual(c.box.style.height, "100vh");
});

test("captions off (sound heard, dubbed trailer) put the tall player back at once", () => {
  const c = captions(0);
  c.subs(true);
  c.tick();
  c.subs(false);
  assert.strictEqual(c.box.style.height, "140vh");
  assert.strictEqual(c.box.style.top, "-20vh");
});

test("a fit asked before captions went off does not come back late", () => {
  const c = captions(0);
  c.subs(true);
  c.subs(false);
  c.tick();
  assert.strictEqual(c.box.style.height, "140vh");
});

test("a dubbed trailer gets no captions and stays tall", () => {
  const c = captions(0, "Türkçe Dublajlı Fragman");
  c.subs(true);
  c.tick();
  assert.strictEqual(c.box.style.height, "140vh");
});

// kullanıcı, 23 Aralık: Box Office Türkiye's logo opens its trailers and a coloured screen closes them.
const ZELDA = { author: "Box Office Türkiye", title: "The Legend of Zelda | Altyazılı Fragman - 30 Nisan 2027'de Sinemalarda", length: 161 };
function playing(video, start = 0) {
  const p = page("L6lmu3Sl3EI", start, video);
  p.apiReady();
  p.playerReady();
  p.state(1);
  return p;
}
const told = (p) => p.titles.filter((t) => t.startsWith("p|"));

test("Box Office Türkiye: the logo is passed before anything shows, the end comes before the coloured screen", () => {
  const p = playing(ZELDA);
  assert.deepStrictEqual(p.calls.at(-1), ["seek", 2]);
  assert.deepStrictEqual(told(p), [], "nothing shows while the logo is on");
  p.state(3);
  p.state(1);
  assert.deepStrictEqual(told(p), ["p|Box Office Türkiye"]);
  assert.strictEqual(p.calls.filter((c) => c[0] === "seek").length, 1, "passed once");
  p.v.now = 10;
  const at = p.play(151);
  // The channel's screen comes in the last 20 to 20.4 seconds (measured, 23 Aralık).
  assert.ok(at >= 140.5 && at <= 140.8, `ended at ${at}`);
});

// kullanıcı, 23 Aralık: "sonu gelmeden kapanıyor, şu tarihte sinemalarda diyemeden ekrandan kayboluyor".
test("a trailer plays to its last moment, wherever the page's clock stands", () => {
  for (const begin of [0, 0.3, 0.75, 1.2, 1.95]) {
    const p = playing({ length: 159.6 });
    p.v.now = begin;
    const at = p.play(170);
    assert.ok(at >= 159.1 && at < 159.6, `begun at ${begin}, ended at ${at}`);
    assert.deepStrictEqual(p.calls.at(-1), ["rate", 0.25], "its last frames stay while it melts away: YouTube's own end never shows");
    assert.strictEqual(p.titles.filter((t) => t === "end").length, 1);
  }
});

test("the length known exactly only later: the end follows it", () => {
  const p = playing({ ...ZELDA, length: 162 });
  p.later();
  p.v.length = 160.5;
  p.v.now = 100;
  const at = p.play(60);
  assert.ok(at >= 140 && at <= 140.3, `ended at ${at}`);
});

test("it stops to load just before its end: the end waits for it", () => {
  const p = playing({ length: 120 });
  p.v.now = 118;
  p.tick();
  for (let i = 0; i < 5; i++) p.later();
  assert.ok(!p.titles.includes("end"), "still 1.6 seconds of the trailer to come");
  p.v.now = 119.7;
  p.tick();
  assert.strictEqual(p.titles.at(-1), "end");
});

test("a trailer left just before its end does not end the next one", () => {
  const p = playing({ length: 120 });
  p.v.now = 118;
  p.tick();
  p.run("go('BBBBBBBBBBB',0)");
  p.v.now = 0;
  p.state(1);
  p.play(5);
  assert.ok(!p.titles.includes("end"));
  p.run("halt()");
  p.v.now = 119.9;
  p.play(3);
  assert.ok(!p.titles.includes("end"), "nor does it speak once stopped");
});

test("over, it is not told as playing again while it melts away", () => {
  const p = playing({ length: 120 });
  p.v.now = 119.8;
  p.tick();
  p.state(3);
  p.state(1);
  assert.strictEqual(told(p).length, 1);
  assert.strictEqual(p.titles.at(-1), "end");
  p.run("go('BBBBBBBBBBB',0)");
  p.v.now = 0;
  p.state(1);
  assert.strictEqual(told(p).length, 2, "the next one is");
});

test("YouTube's own end (its other videos) never shows; the next trailer does", () => {
  const p = playing({ length: 120 });
  p.v.now = 119.8;
  p.tick();
  p.state(0);
  assert.strictEqual(p.box.style.opacity, 0);
  assert.strictEqual(p.titles.filter((t) => t === "end").length, 1);
  p.run("go('BBBBBBBBBBB',0)");
  assert.strictEqual(p.box.style.opacity, 1);
  const q = playing({ length: 8 });
  q.v.now = 8;
  q.state(0);
  assert.strictEqual(q.titles.at(-1), "end", "a very short video ends with YouTube's word");
  assert.strictEqual(q.box.style.opacity, 0);
});

test("Box Office Türkiye: YouTube says nothing after the jump: shown all the same", () => {
  const p = playing(ZELDA);
  p.later();
  assert.deepStrictEqual(told(p), ["p|Box Office Türkiye"]);
});

test("a jump of a trailer already left does not show the next one early", () => {
  const p = playing(ZELDA);
  p.run("go('BBBBBBBBBBB',0)");
  p.later();
  assert.deepStrictEqual(told(p), []);
});

test("picked up further on, nothing is passed", () => {
  const p = playing({ ...ZELDA, now: 40 }, 40);
  assert.ok(!p.calls.some((c) => c[0] === "seek"));
  assert.strictEqual(told(p).length, 1);
});

test("the others play as they are: distributors, Netflix's card, Box Office Türkiye's old videos", () => {
  for (const video of [{ author: "WarnerBrosTurkey", title: "F1 | Türkçe Alt Yazılı Fragman" }, { author: "Netflix", title: "X | Trailer" },
    { author: "Box Office Türkiye", title: "Ayla - Fragman" }, { author: "Box Office Türkiye", title: "Venom 3'e Bir Bakış | Bilmeniz Gerekenler" }]) {
    const p = playing({ ...video, length: 120 });
    assert.ok(!p.calls.some((c) => c[0] === "seek"), video.title);
    assert.strictEqual(told(p).length, 1);
    p.v.now = 100;
    const at = p.play(30);
    const want = video.author === "Netflix" ? 107.6 : 119.6;
    assert.ok(Math.abs(at - want) <= 0.15, `${video.title} ended at ${at}`);
  }
});

test("the next trailer in the same player: its logo is passed too", () => {
  const p = playing(ZELDA);
  p.state(1);
  p.run("go('BBBBBBBBBBB',0)");
  p.v.now = 0;
  p.state(1);
  assert.strictEqual(p.calls.filter((c) => c[0] === "seek").length, 2);
  assert.strictEqual(told(p).length, 1);
  p.state(1);
  assert.strictEqual(told(p).length, 2);
});
