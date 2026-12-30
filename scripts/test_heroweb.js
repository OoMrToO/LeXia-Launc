// The embedded trailer page's script (HeroWeb.PAGE_JS + SUBS_JS), run against a fake YouTube player.
// No device, no network: `node --test scripts/` (pr-build). 20 Aralık: a trailer asked for while
// YouTube's player was still loading was lost, and the first film's trailer came up instead.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const { simulate, whole, kotlin } = require("./youtube_sim.js");

const source = fs.readFileSync(path.join(__dirname, "../app/src/main/java/tv/lexia/launcher/HeroWeb.kt"), "utf8");
function constant(name) {
  const start = source.indexOf(`const val ${name} = """`);
  assert.ok(start >= 0, `${name} not found`);
  const from = source.indexOf('"""', start) + 3;
  return source.slice(from, source.indexOf('"""', from));
}
const SUBS = constant("SUBS_JS");
const FLOW = constant("FLOW_JS");
const PAGE = constant("PAGE_JS");

const TRIM = kotlin("TrailerTrim.kt", "JS");
const INSIDE = kotlin("TubeInside.kt", "PAGE_JS");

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
    addEventListener: (type, f) => { if (type === "message") ears.push(f); },
  };
  ctx.window = ctx;
  const ears = [];
  vm.createContext(ctx);
  vm.runInContext(`var subsOn=false,want={v:'${first}',s:${start}};\n${SUBS}\n${INSIDE}\n${FLOW}\n${TRIM}\n${PAGE}`, ctx);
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
    word: (data, source, origin = "https://www.youtube.com") => ears.forEach((f) => f({ data, origin, source })),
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

test("the others play to their last moment: distributors, Box Office Türkiye's old videos, a card nobody told of", () => {
  for (const video of [{ author: "WarnerBrosTurkey", title: "F1 | Türkçe Alt Yazılı Fragman" }, { author: "Netflix", title: "X | Trailer" },
    { author: "Box Office Türkiye", title: "Ayla - Fragman" }, { author: "Box Office Türkiye", title: "Venom 3'e Bir Bakış | Bilmeniz Gerekenler" }]) {
    const p = playing({ ...video, length: 120 });
    assert.ok(!p.calls.some((c) => c[0] === "seek"), video.title);
    assert.strictEqual(told(p).length, 1);
    p.v.now = 100;
    const at = p.play(30);
    assert.ok(Math.abs(at - 119.6) <= 0.15, `${video.title} ended at ${at}`);
  }
});

// kullanıcı, 24 Aralık: "bazı kanallar logo veriyo, bazı fragmanlar erken kapanıyor sonunu göremiyorum".
test("a page's own card is left out where YouTube's end screen starts; a film still running under it is not cut", () => {
  for (const [author, want] of [["Netflix", 108.2], ["Apple TV", 108.2], ["WarnerBrosTurkey", 119.6], ["Sony Filmleri Türkiye", 119.6]]) {
    const p = playing({ author, title: "X | Trailer", length: 120 });
    p.word("lexia|L6lmu3Sl3EI|108200");
    p.v.now = 100;
    const at = p.play(30);
    assert.ok(Math.abs(at - want) <= 0.15, `${author} ended at ${at}`);
  }
  // Another trailer's end screen, or another page's word, says nothing about this one.
  const p = playing({ author: "Netflix", title: "X | Trailer", length: 120 });
  p.word("lexia|BBBBBBBBBBB|50000");
  p.word("lexia|L6lmu3Sl3EI|50000", undefined, "https://example.com");
  p.v.now = 100;
  assert.ok(Math.abs(p.play(30) - 119.6) <= 0.15);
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

// kullanıcı, 24 Aralık (TV fotoğrafı): the trailer stuck, and YouTube's title, "Diğer videolar" and logo
// stood on the screen. Against the player as it really behaves (youtube_sim.js).
const box = () => ({ w: { style: { top: "-20vh", height: "140vh" } } });
const PLAYER = "pl";
const real = (o = {}) => simulate(`var subsOn=true,want={v:'oAmCTknTA6I',s:0};\n${SUBS}\n${INSIDE}\n${FLOW}\n${TRIM}\n${PAGE}`, { boxes: box(), ...o });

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

test("its sound comes back as loud as it was, and is not heard while covered", () => {
  const p = real();
  p.go(10);
  p.run("vol(70,500)");
  p.go(2);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.until(p.covered, 5);
  p.yt.rate = 10;
  while (p.covered()) { p.go(0.05); if (p.covered()) assert.ok(p.yt.muted || p.yt.volume === 0, "heard under the picture"); }
  p.go(3);
  assert.strictEqual(p.yt.muted, false);
  assert.strictEqual(p.yt.volume, 70);
});

test("the page moves on while the trailer waits: nothing of the old one is left", () => {
  const p = real();
  p.go(20);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.until(p.covered, 5);
  p.run("halt()");
  p.yt.rate = 40;
  p.go(20);
  assert.deepStrictEqual(p.said(), ["p", "w"]);
  assert.strictEqual(p.yt.playing, false);
});

test("another trailer asked for while this one waits plays as if nothing had happened", () => {
  const p = real();
  p.go(20);
  p.run("vol(70,500)");
  p.go(1);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 5));
  p.run("go('BBBBBBBBBBB',0)");
  p.yt.rate = 40;
  p.go(6);
  assert.ok(!p.covered());
  assert.ok(p.yt.pos > 4 && p.yt.pos < 6.5, `at ${p.yt.pos}`);
  assert.strictEqual(p.yt.muted, true, "silent until its own sound is asked");
});

test("its sound asked for while it waits is heard only when it is back", () => {
  const p = real();
  p.go(10);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.until(p.covered, 5);
  p.run("vol(70,500)");
  p.go(1);
  assert.strictEqual(p.yt.muted, true);
  p.yt.rate = 40;
  p.until(() => !p.covered(), 15);
  p.go(2);
  assert.strictEqual(p.yt.muted, false);
  assert.strictEqual(p.yt.volume, 70);
});

// kullanıcı, 26 Aralık: the screensaver's trailers "ağır çekimdeymiş gibi". A trailer melts away at a quarter of its
// speed; the next one in the same player went on so (24 pictures a second became 6).
test("after a trailer that ended, the next one plays at its own speed", () => {
  for (const o of [{}, { inside: true }]) for (const keepsPace of [false, true]) for (const stopped of [true, false]) {
    const p = real({ length: 30, keepsPace, ...o });
    assert.ok(p.until(() => p.said().includes("end"), 40));
    assert.strictEqual(p.yt.pace, 0.25, "its last frames go slowly");
    p.go(1.6);
    if (stopped) { p.run("halt()"); p.go(4); }
    p.run("go('BBBBBBBBBBB',0)");
    assert.ok(p.until(() => p.said().filter((m) => m === "p").length === 2, 10));
    const from = p.yt.pos;
    p.go(10);
    assert.ok(Math.abs(p.yt.pos - from - 10) < 0.5, `${(p.yt.pos - from).toFixed(1)} s of it in 10 s (keepsPace ${keepsPace}, stopped ${stopped})`);
  }
});

test("the last trailer's sound on its way up does not come up in the next one", () => {
  const p = real();
  p.go(10);
  p.run("vol(70,2500)");
  p.go(0.5);
  p.run("go('BBBBBBBBBBB',0)");
  p.go(8);
  assert.strictEqual(p.yt.muted, true);
  assert.strictEqual(p.yt.volume, 0);
});

test("slowed by YouTube itself, it is back at its own speed in two seconds", () => {
  const p = real();
  p.go(10);
  p.yt.pace = 0.25;
  p.go(2.1);
  assert.strictEqual(p.yt.pace, 1);
  // While it gathers more of itself it goes slowly on purpose.
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 5));
  p.go(6);
  assert.strictEqual(p.yt.pace, 0.25);
});

test("waiting on its very last frames, while it melts away, is no wait any more", () => {
  const p = real({ length: 30 });
  assert.ok(p.until(() => p.said().includes("end"), 40));
  p.yt.busy = 800;
  p.go(3);
  assert.deepStrictEqual(p.said(), ["p", "end"]);
});

// 24 Aralık: where the TV's web engine allows it, a script of LeXia's own runs inside YouTube's player
// (TubeInside): its words, logo and other videos are not drawn at all.
const inside = (o = {}) => real({ inside: true, ...o });

test("with its words hidden inside, the player fits the screen from the start and stays so", () => {
  const p = inside();
  assert.strictEqual(p.boxes.w.style.height, "100vh");
  p.go(10);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 12));
  assert.strictEqual(p.boxes.w.style.height, "100vh");
  p.run("go('BBBBBBBBBBB',0)");
  assert.strictEqual(p.boxes.w.style.height, "100vh");
});

test("with its words hidden inside, a short stop just stands for a moment, and a long one is back at once", () => {
  const p = inside();
  p.go(20);
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  p.go(5);
  p.yt.rate = 40;
  p.go(8);
  assert.deepStrictEqual(p.said(), ["p"], "a short one is not covered");
  p.yt.rate = 0;
  p.yt.end = p.yt.pos + 0.2;
  assert.ok(p.until(p.covered, 12), "a long one is");
  const at = p.at();
  p.go(4);
  p.yt.rate = 40;
  assert.ok(p.until(() => !p.covered(), 2), "back within two seconds of the line's return");
  p.go(3);
  assert.strictEqual(whole(p.seen), "");
  assert.ok(p.at() > at + 2);
});

// 30 Aralık (kullanıcı, TV fotoğrafı: "yüklemeyi bekliyor, açıldı, kasıyor, sürekli bu ekranı gösteriyor").
test("with its words hidden inside, a slow line shows the trailer as soon as YouTube plays it, and its stops stand on its own picture", () => {
  const p = inside({ rate: 0.4 });
  assert.ok(p.until(() => !p.covered(), 4), "it waited for five seconds of the trailer to come");
  p.go(60);
  assert.deepStrictEqual(p.said(), ["p"], "the film's picture came over it");
});

test("YouTube's own end does not show inside: the last frame melts away, nothing black over it", () => {
  const p = playing({ length: 8 });
  p.word("lexia|in");
  p.v.now = 8;
  p.state(0);
  assert.strictEqual(p.titles.at(-1), "end");
  assert.notStrictEqual(p.box.style.opacity, 0);
});

test("LeXia writes the subtitles itself: YouTube's stay off, unless LeXia could not have them", () => {
  const p = inside();
  p.go(14);
  assert.ok(!p.yt.track || !p.yt.track.languageCode);
  p.run("tubeSubs=true;subs(pl)");
  p.go(2);
  assert.strictEqual(p.yt.track.translationLanguage.languageCode, "tr");
  p.run("go('BBBBBBBBBBB',0)");
  p.go(6);
  assert.ok(!p.yt.track || !p.yt.track.languageCode, "the next one starts without");
});

test("each of YouTube's frames is told how sharp the trailers are to be, one that comes later too", () => {
  const p = page("AAAAAAAAAAA");
  const told = [], source = { postMessage: (m, to) => told.push([m, to]) };
  vm.runInContext("sharp('hd1440')", p.ctx);
  p.word("lexia|in", source);
  assert.deepStrictEqual(told, [["lexia-q|hd1440", "https://www.youtube.com"]]);
  vm.runInContext("sharp('hd720')", p.ctx);
  assert.strictEqual(told.at(-1)[0], "lexia-q|hd720");
});

// 30 Aralık: the distributors write it in two words; YouTube's translated words came over those in the picture.
test("a trailer with Turkish words in its picture gets no others over them, however it is written", () => {
  for (const title of ["Odyssey | Türkçe Altyazılı Fragman", "ODYSSEY | TÜRKÇE ALT YAZILI FRAGMAN", "Odyssey | Türkçe Dublajlı Fragman"]) {
    const c = captions(0, title);
    c.subs(true);
    assert.strictEqual(JSON.stringify(c.set.at(-1)), "{}", title);
  }
});
