// LeXia's own script inside YouTube's embedded player (TubeInside.FRAME_JS), run against a fake frame.
// No device, no network (pr-build). 24 Aralık: YouTube's words, logo and other videos are not drawn, the
// trailer's texts and its end screen are read where the player already has them, and LeXia's Turkish lines
// come up in step with the picture.
const test = require("node:test");
const assert = require("node:assert");
const vm = require("node:vm");
const { kotlin } = require("./youtube_sim.js");

const FRAME = kotlin("TubeInside.kt", "FRAME_JS");

const answer = (id, o = {}) => ({
  videoDetails: { videoId: id, title: "Dune: Part Three | Official Trailer", author: "Warner Bros." },
  captions: { playerCaptionsTracklistRenderer: { captionTracks: [
    { languageCode: "en", kind: "asr", baseUrl: "https://www.youtube.com/api/timedtext?v=" + id + "&kind=asr" },
    { languageCode: "en-US", baseUrl: "https://www.youtube.com/api/timedtext?v=" + id }] } },
  endscreen: { endscreenRenderer: { startMs: "149084" } },
  ...o,
});

function frame({ path = "/embed/AAAAAAAAAAA", top = false, decodes = /avc1|vp0?9|av01|mp4a|opus/ } = {}) {
  const heard = [], page = [], app = [], timers = [];
  let now = null;
  const video = { currentTime: 0, tracks: [], addTextTrack(kind) {
    const t = { kind, mode: "disabled", cues: [], heard: [],
      addCue(c) { this.cues.push(c); }, removeCue(c) { this.cues.splice(this.cues.indexOf(c), 1); },
      get activeCues() { return this.cues.filter((c) => c.from <= video.currentTime && video.currentTime < c.to); },
      addEventListener(n, f) { if (n === "cuechange") this.heard.push(f); } };
    this.tracks.push(t);
    return t;
  } };
  const classes = new Set();
  const asked = [], ears = [], parent = { postMessage: (m) => page.push(m) };
  let levels = [];
  const player = { className: "html5-video-player", getPlayerResponse: () => now,
    getVideoData: () => ({ video_id: now ? now.videoDetails.videoId : "" }),
    getAvailableQualityLevels: () => levels, setPlaybackQualityRange: (from, to) => asked.push([from, to]) };
  const document = {
    adoptedStyleSheets: [],
    documentElement: { classList: { add: (c) => classes.add(c), remove: (c) => classes.delete(c) } },
    getElementById: (id) => (id === "movie_player" ? player : null),
    querySelector: (q) => (q === "video" ? video : null),
    addEventListener: (n, f, capture) => { assert.strictEqual(capture, true); heard.push([n, f]); },
  };
  const ctx = {
    document, location: { pathname: path, hostname: "www.youtube.com" },
    lexia: { postMessage: (m) => app.push(m), onmessage: null },
    parent, addEventListener: (n, f) => { if (n === "message") ears.push(f); },
    CSSStyleSheet: class { replaceSync(t) { this.text = t; } },
    VTTCue: class { constructor(from, to, text) { this.from = from; this.to = to; this.text = text; } },
    setTimeout: (f, ms) => { timers.push([f, ms]); return timers.length; },
    MediaSource: class { static isTypeSupported(m) { return decodes.test(m); } },
    HTMLMediaElement: class { canPlayType(m) { return decodes.test(m) ? "probably" : ""; } },
    navigator: { mediaCapabilities: { decodingInfo: async (q) => ({ supported: decodes.test(q.video.contentType), smooth: true, powerEfficient: true }) } },
  };
  ctx.window = ctx;
  ctx.top = top ? ctx : {};
  vm.createContext(ctx);
  vm.runInContext(FRAME, ctx);
  return {
    app, page, video, player, classes, document, asked,
    /** Whether YouTube's player is told that the web engine takes [codec], the three ways it asks. */
    async takes(codec, type = "video/mp4") {
      const m = type + '; codecs="' + codec + '"', caps = await ctx.navigator.mediaCapabilities.decodingInfo({ type: "media-source", video: { contentType: m } });
      return [ctx.MediaSource.isTypeSupported(m), new ctx.HTMLMediaElement().canPlayType(m) !== "", caps.supported];
    },
    /** What the video has, and the page around it saying how sharp it is to be. */
    has(l) { levels = [...l, "auto"]; },
    wants(q, source = parent) { for (const f of ears) f({ data: "lexia-q|" + q, source }); },
    lines: () => video.tracks.flatMap((t) => t.cues),
    /** YouTube's player takes [id]. */
    plays(id, o) { now = answer(id, o); video.currentTime = 0; for (const [n, f] of heard) if (n === "loadstart") f(); },
    comes(id) { now = answer(id); },
    later() { for (const [f] of timers.splice(0)) f(); },
    say: (m) => ctx.lexia.onmessage({ data: JSON.stringify(m) }),
    at(t) { const before = video.tracks.map((x) => x.activeCues.map((c) => c.text).join()); video.currentTime = t;
      video.tracks.forEach((x, i) => { if (x.activeCues.map((c) => c.text).join() !== before[i]) x.heard.forEach((f) => f()); }); },
  };
}

test("nothing is done outside YouTube's embedded player", () => {
  for (const f of [frame({ top: true }), frame({ path: "/watch" })]) {
    assert.deepStrictEqual([f.app, f.page, f.document.adoptedStyleSheets], [[], [], []]);
  }
});

test("only the picture is drawn, and the page around it is told so at once", () => {
  const f = frame();
  assert.deepStrictEqual(f.page, ["lexia|in"]);
  const css = f.document.adoptedStyleSheets.map((s) => s.text).join("");
  assert.match(css, /\*\{visibility:hidden!important\}/);
  assert.match(css, /video\{visibility:visible!important\}/);
});

test("YouTube's page putting its own styles instead does not bring its words back", () => {
  const f = frame();
  f.document.adoptedStyleSheets = [];
  f.plays("AAAAAAAAAAA");
  assert.strictEqual(f.document.adoptedStyleSheets.length, 1);
});

test("each trailer is told once: its name and texts to LeXia, its end screen to the page", () => {
  const f = frame();
  f.later();
  assert.deepStrictEqual(f.app, [], "nothing known yet");
  f.comes("AAAAAAAAAAA");
  f.later();
  f.plays("AAAAAAAAAAA");
  assert.deepStrictEqual(f.page.slice(1), ["lexia|AAAAAAAAAAA|149084"]);
  const told = f.app.filter((m) => m.startsWith("v|"));
  assert.strictEqual(told.length, 1);
  assert.ok(told[0].startsWith("v|AAAAAAAAAAA|"));
  assert.deepStrictEqual(JSON.parse(told[0].slice("v|AAAAAAAAAAA|".length)), ["Dune: Part Three | Official Trailer", "Warner Bros.", [
    ["en", "asr", "https://www.youtube.com/api/timedtext?v=AAAAAAAAAAA&kind=asr"],
    ["en-US", "", "https://www.youtube.com/api/timedtext?v=AAAAAAAAAAA"]]]);
  f.plays("BBBBBBBBBBB", { endscreen: undefined, captions: undefined });
  assert.strictEqual(f.page.at(-1), "lexia|BBBBBBBBBBB|0");
  assert.deepStrictEqual(JSON.parse(f.app.filter((m) => m.startsWith("v|")).at(-1).slice("v|BBBBBBBBBBB|".length))[2], []);
});

test("the line that is due is told as the picture comes to it, and its end too", () => {
  const f = frame();
  f.plays("AAAAAAAAAAA");
  f.at(1.5);
  f.say({ v: "AAAAAAAAAAA", l: [[1000, 2500], [2500, 4000], [6000, 7000]] });
  const due = () => f.app.filter((m) => m.startsWith("c|")).at(-1);
  assert.strictEqual(due(), "c|AAAAAAAAAAA|0", "one already due at once");
  f.at(2.6);
  assert.strictEqual(due(), "c|AAAAAAAAAAA|1");
  f.at(5);
  assert.strictEqual(due(), "c|AAAAAAAAAAA|-1");
  f.at(6.5);
  assert.strictEqual(due(), "c|AAAAAAAAAAA|2");
  assert.strictEqual(f.video.tracks[0].kind, "metadata", "nothing the web engine would draw itself");
  assert.strictEqual(f.video.tracks[0].mode, "hidden");
});

test("the next trailer starts with none of the last one's lines, and lines come late are not put on it", () => {
  const f = frame();
  f.plays("AAAAAAAAAAA");
  f.say({ v: "AAAAAAAAAAA", l: [[0, 2500]] });
  assert.strictEqual(f.lines().length, 1);
  f.plays("BBBBBBBBBBB");
  assert.strictEqual(f.lines().length, 0);
  f.say({ v: "AAAAAAAAAAA", l: [[0, 2500]] });
  assert.strictEqual(f.lines().length, 0);
  f.say({ v: "BBBBBBBBBBB", l: [[0, 2500], [3000, 4000]] });
  assert.strictEqual(f.lines().length, 2);
  assert.strictEqual(f.video.tracks.length, 1, "one list, used again");
});

test("no line over an advertisement", () => {
  const f = frame();
  f.plays("AAAAAAAAAAA");
  f.player.className += " ad-showing";
  f.say({ v: "AAAAAAAAAAA", l: [[0, 2500], [2500, 4000]] });
  f.at(3);
  assert.ok(f.app.filter((m) => m.startsWith("c|")).every((m) => m.endsWith("|-1")));
});

test("LeXia could not have the lines: YouTube's own may show, for that trailer only", () => {
  const f = frame();
  f.plays("AAAAAAAAAAA");
  assert.strictEqual(f.classes.size, 0);
  f.say({ v: "AAAAAAAAAAA", y: 1 });
  assert.strictEqual(f.classes.size, 1);
  assert.match(f.document.adoptedStyleSheets[0].text, new RegExp(`html\\.${[...f.classes][0]} \\.ytp-caption-window-container \\*`));
  f.plays("BBBBBBBBBBB");
  assert.strictEqual(f.classes.size, 0);
  // LeXia's came after all (26 Aralık): not both at once.
  f.say({ v: "BBBBBBBBBBB", y: 1 });
  f.say({ v: "BBBBBBBBBBB", l: [[0, 2500]] });
  assert.strictEqual(f.classes.size, 0);
  assert.strictEqual(f.lines().length, 1);
});

// Kullanıcı, 28 Aralık: "kalite ayarım yüksekken bazı filmlerde düşük açıyor", "2K istiyorduk". YouTube's player was
// never told: it said "auto". (The names are the real player's; tried in its own embedded page.)
test("the picture is as sharp as Ayarlar says, else the best the trailer has below it", () => {
  const f = frame();
  f.wants("hd1440");
  assert.deepStrictEqual(f.asked, [], "nothing to choose from yet");
  f.has(["hd2160", "hd1440", "hd1080", "hd720", "large"]);
  f.plays("AAAAAAAAAAA");
  f.plays("AAAAAAAAAAA");
  assert.deepStrictEqual(f.asked, [["hd1440", "hd1440"]], "once for a trailer");
  f.has(["hd1080", "hd720", "large"]);
  f.plays("BBBBBBBBBBB");
  assert.deepStrictEqual(f.asked.at(-1), ["hd1080", "hd1080"]);
  f.has(["hd2160", "hd1440", "hd1080", "hd720"]);
  f.plays("CCCCCCCCCCC");
  assert.deepStrictEqual(f.asked.at(-1), ["hd1440", "hd1440"], "a small one leaves nothing behind");
  f.wants("hd720");
  assert.deepStrictEqual(f.asked.at(-1), ["hd720", "hd720"], "a smaller place, the same trailer");
  f.wants("hd2160", {});
  assert.strictEqual(f.asked.length, 4, "only the page around it is listened to");
});

test("behind a page the picture is let go again after the screensaver held it at 2K", () => {
  const f = frame();
  f.has(["hd1440", "hd1080", "hd720"]);
  f.wants("auto");
  f.plays("AAAAAAAAAAA");
  assert.deepStrictEqual(f.asked, [], "never held: nothing to let go");
  f.wants("hd1440");
  f.wants("auto");
  f.plays("BBBBBBBBBBB");
  assert.deepStrictEqual(f.asked.at(-1), ["auto", "auto"]);
  assert.strictEqual(f.asked.length, 2, "said once");
  f.wants("hd1440");
  assert.deepStrictEqual(f.asked.at(-1), ["hd1440", "hd1440"]);
});

// 31 Aralık (kullanıcı: "Fragmanlar hala kasıyor açmıyor hızlıca"): held at 1080p, YouTube sent AV1 or VP9, which a web
// engine may work out on the processor. H.264 is what every TV's picture chip takes, and it has the same 1080p.
test("YouTube sends the picture the TV's chip takes, not the one the processor works out", async () => {
  const f = frame();
  assert.deepStrictEqual(await f.takes("av01.0.08M.08"), [false, false, false]);
  assert.deepStrictEqual(await f.takes("vp9", "video/webm"), [false, false, false]);
  assert.deepStrictEqual(await f.takes("vp09.00.50.08", "video/webm"), [false, false, false]);
  assert.deepStrictEqual(await f.takes("avc1.640028"), [true, true, true]);
  assert.strictEqual((await f.takes("opus", "audio/webm"))[0], true, "the sound is left as it was");
});

test("a web engine without H.264 keeps what it has", async () => {
  assert.deepStrictEqual(await frame({ decodes: /vp0?9|opus/ }).takes("vp9", "video/webm"), [true, true, true]);
});
