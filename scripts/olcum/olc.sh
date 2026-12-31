#!/usr/bin/env bash
# Geçici ölçüm: uygulama kumandayla gezilir; geciken kareler, uzun süren işler ve ana iş parçacığının örnekleri toplanır.
P=tv.lexia.launcher
mkdir -p out
adb root; sleep 3; adb wait-for-device
adb shell getprop ro.product.cpu.abilist; adb shell getprop ro.debuggable
adb shell wm size; adb shell wm density
adb shell wm size 1920x1080; adb shell wm density 320
adb shell settings put global window_animation_scale 1
adb install -r -g app.apk || exit 1
U=$(adb shell dumpsys package $P | grep -m1 -o 'userId=[0-9]*' | cut -d= -f2)
adb shell setprop log.looper.$U.main.slow 8
adb shell dumpsys package dexopt | grep -A4 "\[$P\]" | tee out/dexopt.txt
adb logcat -G 16M
adb shell cmd package compile -m speed -f $P

key() { adb shell input keyevent "$1"; sleep "${2:-0.25}"; }
keys() { n=$1; k=$2; w=${3:-0.25}; for _ in $(seq "$n"); do key "$k" "$w"; done; }
UP=19 DOWN=20 LEFT=21 RIGHT=22 OK=23 BACK=4
shot() { adb exec-out screencap -p > "out/$1.png"; }
iz() { # ad, komutlar: yalnız örnekleme + günlük
  name=$1; shift
  adb logcat -c
  pid=$(adb shell pidof $P)
  adb shell am profile start --sampling 1000 "$pid" /data/local/tmp/$name.trace
  "$@"
  adb shell am profile stop "$pid"; sleep 1.5
  adb pull /data/local/tmp/$name.trace out/ > /dev/null; adb shell rm -f /data/local/tmp/$name.trace
  adb logcat -d -v threadtime | grep -E "Looper|QueuedWork|Choreographer|art  |ANR" > "out/$name.log"
}
kare() { # ad, komutlar: yalnız kare ölçüsü
  name=$1; shift
  adb shell dumpsys gfxinfo $P reset > /dev/null
  "$@"
  adb shell dumpsys gfxinfo $P framestats > "out/$name.gfx"
}
kat() { # ad: üst üste boyama resmi ve görünüm ağacı
  shot "$1"
  adb shell dumpsys activity top > "out/$1.agac"
  adb shell setprop debug.hwui.overdraw show; adb shell service call activity 1599295570 > /dev/null; sleep 1.2
  shot "$1_kat"
  adb shell setprop debug.hwui.overdraw false; adb shell service call activity 1599295570 > /dev/null; sleep 0.6
}
python3 scripts/olcum/tohum.py
adb shell am force-stop $P
D=/data/data/$P/shared_prefs
adb shell mkdir -p $D
for f in tohum/*.xml; do adb push "$f" $D/ > /dev/null; done
adb shell "chown -R $U:$U /data/data/$P/shared_prefs; chmod 771 $D; chmod 660 $D/*; restorecon -R $D"
page() { adb shell am start -n "$P/.$1" > /dev/null; sleep "${2:-4}"; }

asagi() { keys 7 $DOWN 0.45; keys 7 $UP 0.45; }
saga() { keys 10 $RIGHT 0.3; keys 10 $LEFT 0.3; }
film() { for _ in 1 2 3; do key $OK 3; key $BACK 2.5; key $RIGHT 0.6; done; }
kes() { keys 6 $DOWN 0.45; keys 6 $RIGHT 0.35; keys 6 $UP 0.45; }
bos() { sleep 5; }

[ "$KIP" = kur ] && exit 0
web() { echo "$1 $(adb shell dumpsys activity top | grep -o 'WebView{[^}]*}' | tr '\n' ' ') çözücü: $(adb shell dumpsys media.resource_manager | grep -c 'video-codec')" >> out/web.txt; shot "$1"; }
if [ "$KIP" = resim ]; then
  # Fragman gerçekten oynuyor mu (dinlenip kalkan oynatıcıda da), arama klavyesi açılıyor mu.
  adb shell dumpsys package com.google.android.webview | grep -m1 versionName > out/web.txt
  adb shell am start -W -n $P/.MainActivity | tee out/start.txt
  sleep 12; key $DOWN 0.4; keys 2 $DOWN 1
  adb logcat -c
  for t in 1 2 3 4; do sleep 9; web "w${t}a"; sleep 4; web "w${t}b"; key $RIGHT 3; web "w${t}c"; done
  adb logcat -d | grep -i "chromium\|cr_\|MediaCodec\|ACodec\|YouTube" | cut -c1-260 | tail -150 > out/webgunluk.txt
  page SearchActivity 5; shot arama1; key $BACK 1; key $BACK 1.5
  page SearchActivity 5; shot arama2
  adb logcat -d -b crash > out/cokme.txt
  exit 0
fi
if [ "$KIP" = islemci ]; then
  # Küçük ekran: ekran kartının yükü az, ana iş parçacığının kendi işi görünür.
  adb shell wm size 640x360; adb shell wm density 107
  adb shell am start -W --start-profiler /data/local/tmp/acilis.trace --sampling 1000 -n $P/.MainActivity | tee out/start.txt
  sleep 15; adb shell am profile stop "$(adb shell pidof $P)"; sleep 2; adb pull /data/local/tmp/acilis.trace out/ > /dev/null
  adb logcat -d -v threadtime | grep -E "Looper|QueuedWork|Choreographer|art  |ANR" > out/acilis.log
  sleep 5
  iz ev_asagi asagi
  keys 3 $DOWN 0.6
  iz ev_saga saga
  page ExploreActivity 6
  iz kesfet kes; shot kesfet
  key $BACK 2
else
  adb shell am start -W -n $P/.MainActivity | tee out/start.txt
  sleep 16
  kare ev_bos bos; kat ev_bos
  keys 2 $RIGHT 0.5; key $OK 5; kat film; key $DOWN 1.5; kare film_gez kes; key $BACK 1.5; key $BACK 2.5; keys 3 $UP 0.3
  keys 3 $DOWN 0.6; sleep 2
  kare ev_saga saga; sleep 2; kat ev_satir
  page ExploreActivity 6; kat kesfet; kare kesfet_gez kes
  keys 2 $DOWN 0.6; sleep 1.5; kat kesfet_satir
  key $BACK 2; key $BACK 2
  page SettingsActivity 4; kat ayar; kare ayar_gez kes
  adb shell dumpsys SurfaceFlinger | grep -A60 "Visible layers\|Display 0 HWC" | head -80 > out/yuzey.txt
fi
adb logcat -d -b crash > out/cokme.txt
