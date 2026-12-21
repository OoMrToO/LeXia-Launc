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

/** A page as HeroWeb loads it with [first], and a fake YouTube that becomes ready when told. */
function page(first, start = 0) {
  const calls = [];
  const titles = [];
  let player = null;
  const doc = {};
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
    getVideoData() { return { author: "UIP Türkiye", title: "Fragman" }; }
    getDuration() { return 120; }
    getCurrentTime() { return 0; }
    getPlaybackQuality() { return ""; }
    getOption() { return []; }
    setOption() {}
    loadModule() {}
    unloadModule() {}
  }
  const ctx = {
    document: doc,
    YT: { Player },
    setInterval: () => 0,
    clearInterval: () => {},
    setTimeout: () => 0,
  };
  vm.createContext(ctx);
  vm.runInContext(`var subsOn=false,want={v:'${first}',s:${start}};\n${SUBS}\n${PAGE}`, ctx);
  return {
    ctx,
    calls,
    titles,
    run: (js) => vm.runInContext(js, ctx),
    apiReady: () => vm.runInContext("onYouTubeIframeAPIReady()", ctx),
    playerReady: () => player.opts.events.onReady({ target: player }),
    state: (n) => player.opts.events.onStateChange({ target: player, data: n }),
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
