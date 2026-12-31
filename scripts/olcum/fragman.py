#!/usr/bin/env python3
"""Geçici: (1) vitrin takılınca iş parçacıkları nerede; (2) dinlenip uyanan web oynatıcısında video yürüyor mu."""
import base64, json, os, re, subprocess, time, urllib.request
import websocket
P = "tv.lexia.launcher"
os.makedirs("out", exist_ok=True)
log = open("out/fragman.txt", "w", encoding="utf-8")
def adb(*a, t=25):
    try: return subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout.decode("utf-8", "replace")
    except Exception as e: return str(e)
def sh(*a, **k): return adb("shell", *a, **k)
T0 = time.time()
def say(*a):
    s = f"{time.time()-T0:6.1f} " + " ".join(str(x) for x in a); print(s, flush=True); log.write(s + "\n"); log.flush()
V = base64.b64encode(open("scripts/olcum/v.webm", "rb").read()).decode()
# Sayfa kendi günlüğünü tutar: yarım saniyede bir gizli mi, videonun yeri. Görünür olunca (YouTube'un da yaptığı gibi) oynat denir.
PUT = """(function(){if(window.__g)return 'var';window.__g=[];var v=document.createElement('video');v.muted=true;v.loop=true;v.style='position:fixed;left:0;top:0;width:160px;height:90px;z-index:9';
v.src='data:video/webm;base64,%s';document.body.appendChild(v);v.play().catch(function(e){__g.push('hata '+e.name)});
document.addEventListener('visibilitychange',function(){__g.push(document.hidden?'GİZLİ':'GÖRÜNÜR');if(document.hidden)v.pause();else v.play().catch(function(e){__g.push('hata '+e.name)})});
setInterval(function(){var q=v.getVideoPlaybackQuality();__g.push((document.hidden?'g':'G')+' '+v.currentTime.toFixed(1)+' kare '+q.totalVideoFrames+(v.paused?' durdu':''))},500);return 'kondu'})()""" % V
def ev(js):
    pid = sh("pidof", P).strip()
    if not pid: return "uygulama yok"
    subprocess.run(["adb", "forward", "tcp:9222", f"localabstract:webview_devtools_remote_{pid}"], capture_output=True)
    try:
        g = [x for x in json.load(urllib.request.urlopen("http://127.0.0.1:9222/json", timeout=4)) if x.get("type") == "page"]
        if not g: return "sayfa yok"
        w = websocket.create_connection(g[0]["webSocketDebuggerUrl"], timeout=5, suppress_origin=True)
        w.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": js}}))
        while True:
            m = json.loads(w.recv())
            if m.get("id") == 1: break
        w.close(); return m.get("result", {}).get("result", {}).get("value")
    except Exception as e: return f"soru: {type(e).__name__}"
def dump(n):
    pid = sh("pidof", P).strip(); sh("kill", "-3", pid); time.sleep(2.5)
    f = sh("ls", "-t", "/data/anr").split()
    if not f: return say("döküm yok")
    t = adb("exec-out", "cat", "/data/anr/" + f[0]); keep = []
    for b in re.split(r"\n(?=\")", t):
        if "tv.lexia" in b or b.startswith('"main"'): keep.append("\n".join(b.splitlines()[:45]))
    open(f"out/iplik{n}.txt", "w").write("\n\n".join(keep))
    say("döküm", n, len(keep))
def view(): return " ".join(re.findall(r"(?:WebView|TextureView)\{\S+ (\S+)", sh("dumpsys", "activity", "top")))
adb("logcat", "-c")
sh("am", "start", "-n", f"{P}/.MainActivity"); time.sleep(9)
sh("am", "start", "-n", f"{P}/.ExploreActivity")
put = False; none = 0; dumps = 0; got = 0
while time.time() - T0 < 105:
    v = view(); r = ev(PUT) if v and not put else ""
    if r in ("kondu", "var"): put = True
    say("görünüm", v or "yok", r)
    none = 0 if v else none + 1
    if none in (12, 24) and dumps < 2: dumps += 1; dump(dumps)
    time.sleep(1.5)
g = ev("JSON.stringify(window.__g||[])")
try: open("out/video.txt", "w").write("\n".join(json.loads(g)))
except Exception: say("günlük", str(g)[:200])
if dumps == 0: dump(9)
adb("exec-out", "true")
with open("out/son.png", "wb") as f: subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=25)
open("out/cokme.txt", "w").write(sh("logcat", "-d", "-b", "crash"))
