#!/usr/bin/env python3
"""Geçici: gizlenince dinlenen web oynatıcısı yeniden oynuyor mu? Sayfanın kendisine sorulur (geliştirici kapısı)."""
import json, os, re, subprocess, time, urllib.request
import websocket
P = "tv.lexia.launcher"
os.makedirs("out", exist_ok=True)
log = open("out/fragman.txt", "w", encoding="utf-8")
def sh(*a, t=25): 
    try: return subprocess.run(["adb", "shell", *a], capture_output=True, text=True, timeout=t).stdout
    except Exception as e: return str(e)
def say(*a):
    s = f"{time.time()-T0:6.1f} " + " ".join(str(x) for x in a); print(s, flush=True); log.write(s + "\n"); log.flush()
T0 = time.time()
JS = """JSON.stringify({gizli:document.hidden,durum:(window.pl&&pl.getPlayerState)?pl.getPlayerState():null,sn:(window.pl&&pl.getCurrentTime)?Math.round(pl.getCurrentTime()*10)/10:null,kalite:(window.pl&&pl.getPlaybackQuality)?pl.getPlaybackQuality():null,ad:document.title,v:(window.pl&&pl.getVideoData)?pl.getVideoData().video_id:null})"""
def ask():
    pid = sh("pidof", P).strip()
    if not pid: return "uygulama yok"
    subprocess.run(["adb", "forward", "tcp:9222", f"localabstract:webview_devtools_remote_{pid}"], capture_output=True)
    try:
        l = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json", timeout=4))
        g = [x for x in l if x.get("type") == "page"]
        if not g: return "sayfa yok"
        r = []
        for x in g:
            w = websocket.create_connection(x["webSocketDebuggerUrl"], timeout=4, suppress_origin=True)
            w.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": JS}}))
            while True:
                m = json.loads(w.recv())
                if m.get("id") == 1: break
            w.close(); r.append(m.get("result", {}).get("result", {}).get("value"))
        return " | ".join(map(str, r))
    except Exception as e: return f"soru: {type(e).__name__} {str(e)[:80]}"
def view(): return " ".join(re.findall(r"WebView\{\S+ (\S+)", sh("dumpsys", "activity", "top")))
def shot(n):
    with open(f"out/{n}.png", "wb") as f: subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=25)
def watch(name, sec):
    end = time.time() + sec; i = 0
    while time.time() < end:
        say(name, view(), ask())
        if i % 4 == 3: shot(f"{name}{i}")
        i += 1; time.sleep(1.2)
def key(k, w=1.0): sh("input", "keyevent", str(k)); time.sleep(w)
say("webview", re.findall(r"versionName=\S+", sh("dumpsys", "package", "com.google.android.webview"))[:1])
sh("am", "start", "-n", f"{P}/.MainActivity"); time.sleep(14)
sh("am", "start", "-n", f"{P}/.ExploreActivity")
watch("ilk", 45)
key(20, 1.5); key(20, 1.0); say("satıra inildi")
watch("satir", 8)
key(19, 0.7); key(19, 0.7); key(19, 0.7); say("vitrine dönüldü")
watch("vitrin", 40)
open("out/cokme.txt", "w").write(sh("logcat", "-d", "-b", "crash"))
