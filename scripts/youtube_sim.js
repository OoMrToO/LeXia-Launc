// YouTube's embedded player as it behaves on a real page (measured 24 Aralık with YouTube's own player
// and a video whose download was cut and let go): its words (title, "Diğer videolar", logo) and the sign in the middle
// come up whenever it waits or starts again, and go only once it has played 4.2 seconds. Paused, it
// shows nothing new, and it goes on loading but no longer tells how much; slowed down, it tells. Used by test_heroweb.js and test_trailerpage.js; no device, no network.
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

const dir = path.join(__dirname, "../app/src/main/java/tv/lexia/launcher");

/** A script kept in a Kotlin file (`const val NAME = """…"""`), with the Kotlin constants in it filled in. */
function kotlin(file, name) {
  const text = fs.readFileSync(path.join(dir, file), "utf8");
  const value = (n) => {
    const at = text.indexOf(`const val ${n} = `);
    if (at < 0) throw new Error(`${n} not found in ${file}`);
    const rest = text.slice(at + `const val ${n} = `.length);
    if (rest.startsWith('"""')) return rest.slice(3, rest.indexOf('"""', 3)).replace(/\$([A-Z]+)/g, (_, m) => value(m));
    if (rest.startsWith('"')) return rest.match(/^(?:"[^"]*"\s*\+?\s*)+/)[0].match(/"[^"]*"/g).map((q) => q.slice(1, -1)).join("");
    return rest.match(/^[\d_]+/)[0].replace(/_/g, "");
  };
  return value(name);
}

const WORDS_MS = 4200;
const STEP = 50;

/**
 * Runs a page's [script] with a player whose video comes at [rate] seconds a second. [inside]: LeXia's own
 * script runs in YouTube's frame (TubeInside), hides its words and tells where the end screen starts ([end], ms).
 * [keepsPace]: a new video goes on at the last one's speed. YouTube says it does not, the TV showed it does (26 Aralık).
 */
function simulate(script, { boxes, length = 120, rate = 40, author = "Netflix", title = "Ray Gunn | Official Trailer | Netflix", captions = true, tells = true, inside = false, end = 0, keepsPace = true }) {
  let now = 0;
  let jobs = [];
  let ids = 0;
  const add = (f, ms, every) => { jobs.push({ id: ++ids, f, at: now + Math.max(0, ms || 0), every }); return ids; };
  const drop = (id) => { jobs = jobs.filter((j) => j.id !== id); };
  const yt = { state: -1, pos: 0, end: 0, playing: false, words: false, playedMs: 0, busy: 0, seekMs: 250, old: null, late: 0, dry: false, pace: 1, toldEnd: 0, volume: 100, muted: false, rate };
  const heard = [];
  let covered = true;
  let api = null;
  const tell = (s) => { if (yt.state === s) return; yt.state = s; yt.toldEnd = yt.end; if (s === 1) { yt.playedMs = 0; yt.old = null; } if (s === 3) yt.words = true; api.events.onStateChange({ target: player, data: s }); };
  const player = {
    playVideo() { if (yt.playing) return; yt.playing = true; yt.dry = false; if (yt.state !== -1) yt.busy = 250; },
    // Paused while it waits for the line, it goes on telling "waiting" until something comes (measured).
    pauseVideo() { yt.playing = false; if (yt.state === 3 && yt.end - yt.pos <= 0.5 && yt.end < length) yt.dry = true; else tell(2); },
    stopVideo() { yt.playing = false; yt.state = -1; },
    loadVideoById() { yt.pos = 0; yt.end = 0; yt.playing = true; yt.state = -1; if (!keepsPace) yt.pace = 1; yt.toldEnd = 0; yt.old = null; },
    seekTo(t) { if (t > yt.end || t < yt.pos - 60) yt.end = t; if (yt.old === null) yt.old = yt.pos; yt.pos = t; yt.busy = yt.seekMs; yt.late = 150; },
    setVolume(v) { yt.volume = v; }, getVolume: () => yt.volume,
    mute() { yt.muted = true; }, unMute() { yt.muted = false; }, isMuted: () => yt.muted,
    getPlayerState: () => yt.state,
    getCurrentTime: () => (yt.old === null ? yt.pos : yt.old), // after a jump it tells the old place until it plays
    getDuration: () => length,
    getVideoLoadedFraction: () => (tells ? yt.toldEnd / length : 0),
    getVideoData: () => ({ author, title, video_id: "oAmCTknTA6I" }),
    getPlaybackQuality: () => "hd1080",
    setPlaybackRate(r) { yt.pace = r; }, getPlaybackRate: () => yt.pace,
    getOption: () => (captions ? [{ languageCode: "en", kind: "" }] : []),
    setOption(_, key, v) { if (key === "track") yt.track = v; }, loadModule() {}, unloadModule() { yt.track = null; },
  };
  const ears = [];
  const word = (data, origin = "https://www.youtube.com") => ears.forEach((f) => f({ data, origin }));
  const doc = { getElementById: (id) => boxes[id] || null };
  let shownTitle = "";
  Object.defineProperty(doc, "title", {
    get: () => shownTitle,
    set: (t) => {
      shownTitle = String(t);
      const m = shownTitle.replace(/#\d+$/, "");
      if (!m) return;
      heard.push([now, m]);
      if (m.startsWith("p|") || m === "c") covered = false;
      if (m === "w" || m === "end") covered = true;
    },
  });
  const ctx = {
    document: doc,
    YT: { Player: function (id, o) { api = o; return player; } },
    setTimeout: (f, ms) => add(f, ms, 0), clearTimeout: drop,
    setInterval: (f, ms) => add(f, ms, ms), clearInterval: drop,
    addEventListener: (type, f) => { if (type === "message") ears.push(f); },
  };
  ctx.window = ctx;
  vm.createContext(ctx);
  vm.runInContext(script, ctx);
  vm.runInContext("onYouTubeIframeAPIReady()", ctx);
  if (inside) word("lexia|in");
  api.events.onReady({ target: player });
  if (inside) word(`lexia|oAmCTknTA6I|${end}`);
  /** What the viewer saw: [clock, place in the trailer, YouTube's words on the screen, its sign in the middle, captions in view]. */
  const seen = [];
  const fits = () => Object.values(boxes).some((b) => b.style.height === "100vh");
  function step() {
    now += STEP;
    yt.end = Math.min(length, yt.end + (yt.rate * STEP) / 1000);
    yt.late = Math.max(0, yt.late - STEP);
    if (yt.playing && !yt.late) { // a jump is told a moment after it is asked
      yt.busy = Math.max(0, yt.busy - STEP);
      const here = yt.end - yt.pos;
      const enough = yt.end >= length || here > (yt.state === 1 ? 0.05 : 0.5);
      if (yt.pos >= length) { yt.playing = false; tell(0); }
      else if (yt.busy > 0 || !enough) tell(3);
      else {
        tell(1);
        if (yt.playing && yt.state === 1) { yt.pos += (yt.pace * STEP) / 1000; yt.toldEnd = yt.end; yt.playedMs += STEP; if (yt.playedMs >= WORDS_MS) yt.words = false; }
      }
    }
    if (yt.dry && yt.end - yt.pos > 0.5) { yt.dry = false; tell(2); }
    for (const j of jobs.filter((j) => j.at <= now)) {
      if (!jobs.includes(j)) continue;
      if (j.every) j.at = now + j.every; else drop(j.id);
      j.f();
    }
    if (!covered && (yt.state === 1 || yt.state === 3)) seen.push({ now, pos: yt.pos, state: yt.state, words: !inside && yt.words && fits(), sign: !inside && yt.words, captions: fits(), volume: yt.muted ? 0 : yt.volume });
  }
  return {
    yt, heard, seen, boxes, word,
    clock: () => now,
    covered: () => covered,
    /** Where the viewer last saw the trailer. */
    at: () => seen.at(-1).pos,
    said: () => heard.map(([, m]) => m.replace(/^p\|.*/, "p").replace(/^t:.*/, "t").replace(/^q:.*/, "q")).filter((m) => !["t", "q", "r", "h"].includes(m)),
    run: (js) => vm.runInContext(js, ctx),
    go(sec) { for (let i = 0; i < (sec * 1000) / STEP; i++) step(); },
    until(f, sec = 60) { for (let i = 0; i < (sec * 1000) / STEP; i++) { if (f()) return true; step(); } return f(); },
  };
}

/** Every second of the trailer was seen once: no jump forward, none twice. */
function whole(seen) {
  const places = seen.filter((s) => s.state === 1).map((s) => s.pos);
  for (let i = 1; i < places.length; i++) {
    const d = places[i] - places[i - 1];
    if (d > 0.3 || d < -0.3) return `from ${places[i - 1].toFixed(2)} to ${places[i].toFixed(2)}`;
  }
  return "";
}

module.exports = { simulate, whole, kotlin };
