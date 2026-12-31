#!/usr/bin/env bash
# Geçici: eski ve yeni sürüm aynı makinede art arda ölçülür (resimde yeni önce).
S="ana yeni"; [ "$KIP" = resim ] && S="yeni ana"
for D in $S; do
  cp apk/apk-$D/app.apk app.apk
  adb uninstall tv.lexia.launcher > /dev/null 2>&1
  rm -rf out
  bash scripts/olcum/olc.sh
  mv out out-$D
done
