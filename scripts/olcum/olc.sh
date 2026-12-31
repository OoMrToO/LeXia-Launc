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
adb shell setprop log.looper.$U.main.slow 24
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

adb logcat -c
adb shell am start -W -n $P/.MainActivity | tee out/start.txt
for i in 1 2 3 4 6 8 12 20; do sleep 2; shot "open_$i"; done
adb logcat -d -v threadtime | grep -E "Looper|Choreographer|OpenGLRenderer|Davey|ActivityTaskManager|art  |AndroidRuntime|ANR|$P" > out/open.log
adb shell uiautomator dump /sdcard/w.xml; adb pull /sdcard/w.xml out/open.xml
adb shell dumpsys meminfo $P > out/open.mem
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumed" | tee out/top.txt
