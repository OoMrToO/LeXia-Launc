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

/** The page as the TV loads it with [first] at [start], and a fake YouTube that is ready when told. */
function open(first, start = 0) {
  const script = cut(page, '<script src="https://www.youtube.com/iframe_api"></script>', "</script></body>")
    .replace("<script>", "")
    .replace("${jsId(id)}", () => first)
    .replace("$start", () => String(start))
    .replace("${currentTrailerDubbed()}", () => "false")
    .replace("${HeroWeb.SUBS_JS}", () => SUBS);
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
    pauseVideo() {}
    stopVideo() { calls.push(["stop", this.id]); }
    loadVideoById(v) { calls.push(["load", this.id, v]); }
    cueVideoById(v) { calls.push(["cue", this.id, v]); }
    getPlayerState() { return -1; }
    getVideoData() { return { author: "Netflix", title: "Fragman" }; }
    getDuration() { return 120; }
    getCurrentTime() { return 0; }
    getPlaybackQuality() { return ""; }
    getOption() { return []; }
    setOption() {}
    loadModule() {}
    unloadModule() {}
  }
  const ctx = {
    document: { title: "", getElementById: (id) => boxes[id] },
    YT: { Player },
    setInterval: () => 0, clearInterval: () => {}, setTimeout: () => 0,
  };
  vm.createContext(ctx);
  vm.runInContext(script, ctx);
  return {
    calls,
    run: (js) => vm.runInContext(js, ctx),
    apiReady: () => vm.runInContext("onYouTubeIframeAPIReady()", ctx),
    ready: (id = "p0") => players[id].opts.events.onReady({ target: players[id] }),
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
