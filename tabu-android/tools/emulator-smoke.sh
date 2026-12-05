#!/usr/bin/env bash
#
# APK'yi acik bir emulatore kurar ve uygulamanin kendi HTTP sunucusuna
# karsi tam oyun simulasyonunu kosar. CI'da emulator icinden cagrilir.
#
# Not: emulator-runner eylemi "script" icerigini satir satir ayri kabuklarda
# kosturdugu icin cok satirli mantik buraya, ayri bir dosyaya alindi.
set -eo pipefail

APK=${1:-tabu.apk}

# Test dusse de cihazin ne yaptigini gorebilmek icin loglar her halukarda dokulur.
dump_logs() {
    echo "--- logcat (System.out / TabuServer / hatalar) ---"
    adb logcat -d -s System.out:I TabuServer:V AndroidRuntime:E ActivityManager:W 2>/dev/null | tail -60 || true
}
trap dump_logs EXIT
PKG=com.anteplizeki.tabu
HOST_PORT=9099
APP_PORT=8080

echo "--- APK kuruluyor ---"
adb install -r "$APK"

# Android 13+ : on plan servisi bildirimi icin
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "--- uygulama aciliyor ---"
adb shell am start -n "$PKG/.MainActivity"
adb forward "tcp:$HOST_PORT" "tcp:$APP_PORT"

echo "--- uygulama icindeki sunucu bekleniyor ---"
up=0
for _ in $(seq 1 40); do
    if curl -fsS "http://127.0.0.1:$HOST_PORT/" > /dev/null 2>&1; then
        up=1
        break
    fi
    sleep 2
done

if [ "$up" -ne 1 ]; then
    echo "HATA: uygulama icindeki sunucu ayaga kalkmadi."
    adb logcat -d | tail -120
    exit 1
fi

echo "--- cihazdaki sunucu ana sayfayi veriyor ---"
curl -fsS "http://127.0.0.1:$HOST_PORT/" | head -3

echo "--- 4 oyunculu tam oyun, APK icindeki sunucuya karsi ---"
TABU_BASE="http://127.0.0.1:$HOST_PORT" node tabu/test/oyun.test.js

echo "--- cokme kontrolu ---"
if adb logcat -d | grep -q "FATAL EXCEPTION"; then
    echo "HATA: uygulama cokmus."
    adb logcat -d | grep -A 30 "FATAL EXCEPTION" | head -60
    exit 1
fi

echo "Cihaz testi gecti."
