#!/usr/bin/env python3
"""Geçici: Keşfet vitrininde fragman oynuyor mu, satıra inip dönünce yeniden oynuyor mu (eski ve yeni sürüm)."""
import io, os, re, subprocess, time
from PIL import Image, ImageChops, ImageStat
P = "tv.lexia.launcher"
os.makedirs("out", exist_ok=True)
log = open("out/fragman.txt", "w", encoding="utf-8")
def adb(*a, t=25, raw=False):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout
        return r if raw else r.decode("utf-8", "replace")
    except Exception as e: return b"" if raw else str(e)
def sh(*a, **k): return adb("shell", *a, **k)
T0 = time.time()
def say(*a):
    s = f"{time.time()-T0:6.1f} " + " ".join(str(x) for x in a); print(s, flush=True); log.write(s + "\n"); log.flush()
frames = []
def shot():
    try: return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", raw=True))).convert("RGB").resize((480, 270))
    except Exception: return None
def watch(name, sec):
    end = time.time() + sec; was = None
    while time.time() < end:
        im = shot()
        # Resmin sağ yarısı, yazısız yer: değişiyorsa görüntü oynuyor.
        move = round(sum(ImageStat.Stat(ImageChops.difference(im.crop((250, 40, 470, 150)), was.crop((250, 40, 470, 150)))).mean) / 3, 1) if im and was else "-"
        top = sh("dumpsys", "activity", "top")
        v = " ".join(re.findall(r"(?:WebView|TextureView)\{\S+ (?:\S+)", top))
        codec = sh("dumpsys", "media.resource_manager").count("video-codec")
        say(name, "hareket", move, "|", v, "| çözücü", codec)
        if im: frames.append(im); was = im
        time.sleep(0.8)
def key(k, w=1.0): sh("input", "keyevent", str(k)); time.sleep(w)
say("webview", re.findall(r"versionName=\S+", sh("dumpsys", "package", "com.google.android.webview"))[:1], os.environ.get("KIP"))
adb("logcat", "-c")
sh("am", "start", "-n", f"{P}/.MainActivity"); time.sleep(9)
sh("am", "start", "-n", f"{P}/.ExploreActivity")
watch("ilk", 42)
for _ in range(3): key(20, 0.8)
watch("satir", 6)
for _ in range(3): key(19, 0.6)
watch("vitrin", 36)
open("out/cokme.txt", "w").write(sh("logcat", "-d", "-b", "crash"))
g = adb("logcat", "-d", "-v", "time")
pid = sh("pidof", P).strip()
open("out/gunluk.txt", "w").write("\n".join(l[:240] for l in g.splitlines() if f"({pid:>5})" in l and re.search(r"Exo|Codec|codec|chromium|cr_|Texture|Renderer|Buffer|Error|rror", l))[-24000:])
n = 6
sheet = Image.new("RGB", (480 * n, 270 * ((len(frames) + n - 1) // n)))
for i, f in enumerate(frames): sheet.paste(f, ((i % n) * 480, (i // n) * 270))
sheet.save("out/hepsi.png")
