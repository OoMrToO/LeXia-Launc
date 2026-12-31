#!/usr/bin/env bash
KIP2=$KIP
KIP=kur bash scripts/olcum/olc.sh
if [[ "$KIP2" == *gomulu* ]]; then
  # YouTube akış vermiyormuş gibi: gömülü oynatıcı.
  D=/data/data/tv.lexia.launcher/shared_prefs
  U=$(adb shell dumpsys package tv.lexia.launcher | grep -m1 -o 'userId=[0-9]*' | cut -d= -f2)
  printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <long name=\"blocked_until\" value=\"%s\" />\n</map>\n" "$(( ($(date +%s) + 3600) * 1000 ))" > youtube.xml
  adb push youtube.xml $D/ > /dev/null
  adb shell "chown $U:$U $D/youtube.xml; chmod 660 $D/youtube.xml; restorecon $D/youtube.xml"
fi
KIP=$KIP2 python3 scripts/olcum/fragman.py
