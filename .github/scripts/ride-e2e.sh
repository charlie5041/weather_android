#!/usr/bin/env bash
# 在已開好的模擬器上安裝 App 與測試，逐一跑導航情境（app/src/androidTest/.../RideE2ETest.kt），
# 每個情境錄影、拉出截圖與每秒狀態到 e2e-out/<情境>/。
set -u
PKG=com.charlie.weather
OUT=e2e-out
mkdir -p "$OUT"
TESTS="${TESTS:-}"
[ -n "$TESTS" ] || TESTS="cityRoute,offRoute,swipeAway,speedCamera"

adb shell cmd alarm set-timezone Asia/Taipei || true
adb shell setprop persist.sys.timezone Asia/Taipei || true
echo "模擬器時間：$(adb shell date)"
adb shell settings put secure location_mode 3
adb shell svc power stayon true
adb shell input keyevent 82
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set $PKG android:mock_location allow
# App 用繁體中文（地名、日期和手機上一樣）；模擬器系統語言維持英文
adb shell cmd locale set-app-locales $PKG --locales zh-TW || true

for t in ${TESTS//,/ }; do
  echo "::group::情境 $t"
  mkdir -p "$OUT/$t"
  adb logcat -c
  # screenrecord 一次最多 3 分鐘，接著錄下一段
  ( i=1; while true; do adb shell screenrecord --time-limit 170 --bit-rate 2000000 "/sdcard/rec-$t-$i.mp4"; i=$((i+1)); done ) &
  rec=$!
  timeout 1200 adb shell am instrument -w -r -e class "com.charlie.weather.e2e.RideE2ETest#$t" \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$OUT/$t/instrument.txt"
  kill "$rec" 2>/dev/null
  adb shell pkill -INT screenrecord || true
  sleep 3
  adb pull "/sdcard/Android/data/$PKG/files/e2e/$t/." "$OUT/$t/" || echo "::warning::拉不到 $t 的截圖"
  for f in $(adb shell ls "/sdcard/rec-$t-*.mp4" 2>/dev/null | tr -d '\r'); do adb pull "$f" "$OUT/$t/"; done
  adb logcat -d > "$OUT/$t/logcat.txt"
  grep -E "FATAL EXCEPTION" -A25 "$OUT/$t/logcat.txt" | head -80 || true
  echo "::endgroup::"
done
exit 0
