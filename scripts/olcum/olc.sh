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

key() { adb shell input keyevent "$1"; sleep "${2:-0.25}"; }
keys() { n=$1; k=$2; w=${3:-0.25}; for _ in $(seq "$n"); do key "$k" "$w"; done; }
UP=19 DOWN=20 LEFT=21 RIGHT=22 OK=23 BACK=4
shot() { adb exec-out screencap -p > "out/$1.png"; }
go() { # ad, komutlar: önce ölçü, sonra örnekleme
  name=$1; shift
  adb logcat -c; adb shell dumpsys gfxinfo $P reset > /dev/null
  "$@"
  shot "$name"
  adb shell dumpsys gfxinfo $P framestats > "out/$name.gfx"
  adb logcat -d -v threadtime | grep -E "Looper|Choreographer|OpenGLRenderer|Davey|ActivityTaskManager|art  |AndroidRuntime|ANR|$P" > "out/$name.log"
  pid=$(adb shell pidof $P)
  adb shell am profile start --sampling 1000 "$pid" /data/local/tmp/$name.trace
  "$@"
  adb shell am profile stop "$pid"; sleep 2
  adb pull /data/local/tmp/$name.trace out/ > /dev/null
  adb shell rm -f /data/local/tmp/$name.trace
}

python3 scripts/olcum/tohum.py
adb shell am force-stop $P
D=/data/data/$P/shared_prefs
adb shell mkdir -p $D
for f in tohum/*.xml; do adb push "$f" $D/ > /dev/null; done
adb shell "chown -R $U:$U /data/data/$P/shared_prefs; chmod 771 $D; chmod 660 $D/*; restorecon -R $D"
page() { adb shell am start -n "$P/.$1" > /dev/null; sleep "${2:-4}"; }

# İlk açılış (soğuk), önce ölçü sonra örnekleme
adb logcat -c
adb shell am start -W -n $P/.MainActivity | tee out/start.txt
sleep 25; shot acilis
adb logcat -d -v threadtime | grep -E "Looper|Choreographer|OpenGLRenderer|Davey|ActivityTaskManager|art  |AndroidRuntime|ANR" > out/acilis.log
adb shell am force-stop $P; sleep 2
adb logcat -c
adb shell am start -W -S --start-profiler /data/local/tmp/acilis2.trace --sampling 1000 -n $P/.MainActivity | tee -a out/start.txt
sleep 12; adb shell am profile stop "$(adb shell pidof $P)"; sleep 2; adb pull /data/local/tmp/acilis2.trace out/ > /dev/null
sleep 10

bos() { sleep 10; }
asagi() { keys 7 $DOWN 0.45; keys 7 $UP 0.45; }
saga() { keys 12 $RIGHT 0.3; keys 12 $LEFT 0.3; }
hizli() { adb shell input keyevent $DOWN $DOWN $DOWN $DOWN $DOWN $UP $UP $UP $UP $UP; sleep 1; }
film() { for _ in 1 2 3; do key $OK 3.5; key $BACK 2.5; key $RIGHT 0.6; done; }
go ev_bos bos
go ev_asagi asagi
keys 3 $DOWN 0.6; shot ev_satir
go ev_saga saga
go ev_hizli hizli
shot ev_once
go ev_film film
adb shell uiautomator dump /sdcard/w.xml > /dev/null; adb pull /sdcard/w.xml out/ev.xml > /dev/null

page ExploreActivity 6; shot kesfet_acik
kes() { keys 8 $DOWN 0.45; keys 8 $RIGHT 0.35; keys 8 $UP 0.45; }
go kesfet kes
sek() { keys 10 $UP 0.2; keys 4 $RIGHT 1.2; keys 4 $LEFT 1.2; }
go kesfet_sekme sek
key $BACK 2
ac() { for a in ExploreActivity WatchHistoryActivity CalendarActivity SettingsActivity WeekendActivity; do page $a 3; key $BACK 2; done; }
go sayfalar ac
adb shell dumpsys meminfo $P > out/son.mem
adb shell "ls -la $D; ls -la /data/data/$P/files /data/data/$P/cache" > out/dosyalar.txt
adb logcat -d -b crash > out/cokme.txt
