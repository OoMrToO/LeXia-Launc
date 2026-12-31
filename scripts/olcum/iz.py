#!/usr/bin/env python3
"""Geçici: ART örnekleme izini (am profile) ve günlükleri okur; ana iş parçacığını en çok ne tutuyor, adlarıyla yazar."""
import collections, re, struct, sys, glob, os

CLS, MET = {}, collections.defaultdict(list)
def mapping(path):
    if not os.path.isfile(path): return
    cur = None
    for line in open(path, encoding="utf-8", errors="replace"):
        if line.startswith("#") or line.lstrip().startswith("#"): continue
        if not line.startswith(" "):
            m = re.match(r"(\S+) -> (\S+):", line)
            if m: cur = m.group(2); CLS[cur] = m.group(1)
        else:
            m = re.match(r"\s+(?:(\d+):(\d+):)?\S+ ([^\s(]+)\(.*\)(?::\d+(?::\d+)?)? -> (\S+)", line)
            if m and cur:
                l = MET[(cur, m.group(4))]
                if m.group(3) not in l and len(l) < 40: l.append(m.group(3))

def name(c, m):
    c = c.replace("/", ".")
    if c not in CLS: return f"{c}.{m}"
    l = MET.get((c, m), [])
    # Aynı ada düşenler: kendi sınıfının yöntemleri önce, en çok üçü.
    own = [x for x in l if "." not in x] or l
    return CLS[c] + "." + ("|".join(own[:3]) if own else m)

def read(path):
    raw = open(path, "rb").read()
    end = raw.index(b"*end\n") + 5
    threads, methods, sec = {}, {}, ""
    for line in raw[:end].decode("utf-8", "replace").split("\n"):
        if line.startswith("*"): sec = line; continue
        p = line.split("\t")
        if sec == "*threads" and len(p) >= 2: threads[int(p[0])] = p[1]
        elif sec == "*methods" and len(p) >= 3: methods[int(p[0], 16)] = name(p[1], p[2])
    d = raw[end:]
    ver, off = struct.unpack_from("<HH", d, 4)
    size = struct.unpack_from("<H", d, 16)[0] if ver >= 3 else 10
    return threads, methods, d, off, size

def skip(n):  # çerçeve katmanı: yolu kısaltmak için
    return n.startswith(("java.", "kotlin.", "com.android.internal.os.", "dalvik."))

def main(path, out):
    threads, methods, d, off, size = read(path)
    mt = next((t for t, n in threads.items() if n == "main"), None)
    stack, segs, cur = [], [], None
    incl, selfs = collections.Counter(), collections.Counter()
    cputhreads = collections.defaultdict(lambda: [None, None])
    first = last = None
    for o in range(off, len(d) - size + 1, size):
        if size >= 14: tid, mv, cpu, wall = struct.unpack_from("<HIII", d, o)
        else: tid, mv, wall = struct.unpack_from("<HII", d, o); cpu = wall
        c = cputhreads[tid]
        if c[0] is None: c[0] = cpu
        c[1] = cpu
        first = wall if first is None else first; last = wall
        if tid != mt: continue
        act, mid = mv & 3, mv & ~3
        n = methods.get(mid, hex(mid))
        if act == 0:
            stack.append([n, wall, 0, cpu, {}])
        elif stack:
            while stack:
                f = stack.pop()
                dur = wall - f[1]
                selfs[f[0]] += dur - f[2]
                if all(g[0] != f[0] for g in stack): incl[f[0]] += dur
                node = (f[0], dur, cpu - f[3], f[4])
                if stack:
                    stack[-1][2] += dur
                    ch = stack[-1][4]
                    if f[0] in ch:
                        e = ch[f[0]]
                        ch[f[0]] = [e[0] + dur, merge(e[1], f[4])]
                    else: ch[f[0]] = [dur, f[4]]
                if f[0] == "android.os.Handler.dispatchMessage" and all(g[0] != f[0] for g in stack):
                    segs.append((dur, cpu - f[3], f[1] - first, f[4]))
                if f[0] == n: break
    w = out.write
    total = (last - first) / 1000 if first is not None else 0
    busy = sum(s[0] for s in segs) / 1000
    w(f"## {os.path.basename(path)}: süre {total:.0f} ms, ana iş parçacığı meşgul {busy:.0f} ms ({100*busy/max(total,1):.0f}%)\n")
    w("İş parçacıklarının işlemci süresi (ms): " + ", ".join(f"{threads.get(t,t)}={(c[1]-c[0])/1000:.0f}" for t, c in sorted(cputhreads.items(), key=lambda x: x[1][0]-x[1][1])[:22]) + "\n")
    w("En uzun işler:\n")
    def gpu(tree): return sum(v[0] if k.endswith((".nSyncAndDrawFrame", ".nSetStopped", ".nPause")) else gpu(v[1]) for k, v in tree.items())
    net = sorted(((dur - gpu(tree), dur, at, tree) for dur, cpu, at, tree in segs), key=lambda s: -s[0])
    w(f"Ekran kartını beklemeden: toplam {sum(n[0] for n in net)/1000:.0f} ms; 8 ms üstü {sum(n[0]>8000 for n in net)}, 30 ms üstü {sum(n[0]>30000 for n in net)}\n")
    for own, dur, at, tree in net[:16]:
        w(f"- {own/1000:.0f} ms (bekleyişle {dur/1000:.0f}) @ {at/1000:.0f}\n")
        dump(tree, dur, w, 1, dur)
    def web(tree): return sum(v[0] if k.startswith(("J.N.", "KR.")) else web(v[1]) for k, v in tree.items())
    sec = collections.Counter()
    for dur, cpu, at, tree in segs: sec[int(at // 1e6)] += web(tree)
    w("Web motoru (saniye: ms): " + " ".join(f"{k}:{v/1000:.0f}" for k, v in sorted(sec.items()) if v > 2000) + "\n")
    WATCH = ("android.app.QueuedWork.waitToFinish", "android.view.ViewRootImpl.performMeasure", "android.view.ViewRootImpl.performLayout",
        "android.view.ViewRootImpl.performDraw", "android.view.ThreadedRenderer.updateRootDisplayList", "android.graphics.HardwareRenderer.nSyncAndDrawFrame",
        "android.view.Choreographer.doFrame", "android.view.Choreographer.doCallbacks", "android.view.LayoutInflater.inflate", "android.media.SoundPool.play",
        "android.view.ViewRootImpl.relayoutWindow", "android.view.ViewRootImpl.dispatchApplyInsets", "android.app.SharedPreferencesImpl.awaitLoadedLocked",
        "android.app.SharedPreferencesImpl$EditorImpl.commit", "android.app.ActivityThread.handleStopActivity", "android.app.ActivityThread.performStopActivityInner", "android.os.BinderProxy.transact",
        "android.app.ActivityThread.handleLaunchActivity", "android.app.ActivityThread.handleResumeActivity", "android.widget.TextView.onMeasure", "org.json.JSONTokener.nextValue",
        "java.util.regex.Pattern.compile", "android.graphics.BitmapFactory.nativeDecodeStream", "android.view.ViewGroup.addView", "android.content.res.Resources.loadDrawable")
    w("Bakılan işler (toplam ms): " + ", ".join(f"{n.split('.')[-2]}.{n.split('.')[-1]}={incl[n]/1000:.0f}" for n in WATCH if incl[n]) + "\n")
    def app(n): return n.startswith(("tv.lexia", "com.nuvio"))
    w("Uygulamanın kendi yöntemleri (toplam ms):\n")
    for n, v in [x for x in incl.most_common(4000) if app(x[0])][:45]: w(f"  {v/1000:7.0f}  {n}\n")
    w("Yalnız kendisi (ms):\n")
    for n, v in selfs.most_common(40): w(f"  {v/1000:7.0f}  {n}\n")
    w("\n")

def merge(a, b):
    r = dict(a)
    for k, v in b.items():
        r[k] = [r[k][0] + v[0], merge(r[k][1], v[1])] if k in r else v
    return r

def dump(tree, whole, w, depth, seg, lim=0.12):
    # Tek çocuklu uzun zincirler atlanır; dallanan yerler ve uygulamanın kendi yöntemleri yazılır.
    kids = sorted(((k, v) for k, v in tree.items() if v[0] >= seg * lim and v[0] > 3000), key=lambda x: -x[1][0])
    for k, (dur, sub) in kids:
        big = [v for v in sub.values() if v[0] >= seg * lim and v[0] > 3000]
        own = k.startswith(("tv.lexia", "com.nuvio"))
        passthru = len(big) == 1 and big[0][0] > dur * 0.85 and not own
        if not passthru and depth < 26:
            w("  " * min(depth, 18) + f"{dur/1000:.0f} {k}\n")
        dump(sub, whole, w, depth + (0 if passthru else 1), seg, lim)

def looper(path, out):
    slow = collections.Counter(); worst = {}
    lines = open(path, encoding="utf-8", errors="replace").read().split("\n")
    for l in lines:
        m = re.search(r"Slow dispatch took (\d+)ms main h=(\S+) c=(\S+)(?: m=(\S+))?|Slow (?:Looper )?main.*?took (\d+)ms", l)
        if m and m.group(1):
            c = m.group(3); c = re.sub(r"@[0-9a-f]+$", "", c)
            what = name(c, "run") if c != "null" else m.group(2) + " m=" + str(m.group(4))
            slow[what] += int(m.group(1)); worst[what] = max(worst.get(what, 0), int(m.group(1)))
    out.write(f"## {os.path.basename(path)}\n")
    for k, v in slow.most_common(25): out.write(f"  toplam {v} ms, en uzun {worst[k]} ms: {k}\n")
    for l in lines:
        if re.search(r"QueuedWork|Skipped \d+ frames|Davey|ANR|FATAL|AndroidRuntime|Background.*GC freed|Explicit|Alloc.*GC|Displayed", l): out.write("  " + l[:230] + "\n")
    out.write("\n")

def gfx(path, out):
    t = open(path, encoding="utf-8", errors="replace").read()
    keep = [l for l in t.split("\n") if re.match(r"(Total frames|Janky frames|\d+th percentile|Number )", l.strip())]
    # Ana iş parçacığının payı: HandleInputStart..SyncStart
    late, all_ = [], 0
    head = None
    for l in t.split("\n"):
        p = l.strip().split(",")
        if l.startswith("Flags,"): head = p
        elif head and p[0].isdigit() and len(p) >= 13:
            r = dict(zip(head, p))
            try:
                a, b, c = int(r["Vsync"] if "Vsync" in r else r["IntendedVsync"]), int(r["SyncStart"]), int(r["IntendedVsync"])
                ui = (b - int(r["HandleInputStart"])) / 1e6; wait = (int(r["HandleInputStart"]) - c) / 1e6
            except Exception: continue
            all_ += 1; late.append((ui, wait))
    out.write(f"## {os.path.basename(path)}\n  " + "\n  ".join(x.strip() for x in keep[:9]) + "\n")
    if late:
        u = sorted(x[0] for x in late)
        out.write(f"  son {all_} karede ana iş parçacığı: ortanca {u[len(u)//2]:.0f}, %90 {u[int(len(u)*.9)]:.0f}, en çok {u[-1]:.0f} ms; 16 ms üstü {sum(x>16 for x in u)}\n")
    out.write("\n")

if __name__ == "__main__":
    mapping("mapping.txt")
    with open("out/rapor.txt", "w", encoding="utf-8") as o:
        for f in sorted(glob.glob("out/*.gfx")): gfx(f, o)
        for f in sorted(glob.glob("out/*.log")): looper(f, o)
    for f in sorted(glob.glob("out/*.trace")):
        with open(f.replace(".trace", ".iz.txt"), "w", encoding="utf-8") as o:
            try: main(f, o)
            except Exception as e: o.write(f"{f}: {e!r}\n")
