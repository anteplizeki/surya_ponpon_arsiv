#!/usr/bin/env bash
#
# APK'yi acik bir emulatore kurar ve uygulamanin kendi HTTP sunucusuna
# karsi tam oyun simulasyonunu kosar. CI'da emulator icinden cagrilir.
#
# Not: emulator-runner eylemi "script" icerigini satir satir ayri kabuklarda
# kosturdugu icin cok satirli mantik buraya, ayri bir dosyaya alindi.
set -eo pipefail

APK=${1:-tabu.apk}
PKG=com.anteplizeki.tabu
HOST_PORT=9099
APP_PORT=8080

echo "--- APK kuruluyor ---"
adb install -r "$APK"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "--- uygulama aciliyor ---"
# Uygulama artik acilista "oda kur / odaya katil" diye soruyor; test icin
# dogrudan oda kurduruyoruz.
adb shell am start -n "$PKG/.MainActivity" --ez odaKur true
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

PID_BEFORE=$(adb shell pidof "$PKG" | tr -d '\r')
echo "--- surec kimligi (test oncesi): $PID_BEFORE ---"
echo "--- servis durumu ---"
adb shell dumpsys activity services "$PKG" 2>/dev/null \
    | grep -iE "isForeground|foregroundServiceType|ServiceRecord|app=|startRequested" | head -12 || true
adb shell dumpsys activity processes 2>/dev/null \
    | grep -i "$PKG" | head -6 || true

# Sozluk (2.9 MB) APK icine girdi mi ve cihazda ayristirilabiliyor mu?
echo "--- kelime oyunu APK icinde yuklu mu ---"
# Not: betikte pipefail acik. SSE akisini --max-time ile kestigimiz icin curl
# sifirdan farkli donuyor; dogrudan boru hattini kosullamak grep basarili olsa
# bile hata sayilmasina yol aciyordu. Once ciktiyi aliyoruz.
kelimeCevap=$(curl -sS --max-time 6 -N "http://127.0.0.1:$HOST_PORT/api/stream?pid=&name=Kontrol" 2>/dev/null | head -c 4000 || true)
if printf '%s' "$kelimeCevap" | grep -q '"kelimeVar":true'; then
    echo "evet: sozluk ve harf dosyasi yuklendi"
else
    echo "HATA: kelime oyunu yuklenemedi (sozluk APK icinde yok ya da okunamadi)."
    echo "--- uygulamanin kendi loglari ---"
    adb logcat -d -s System.out:I TabuServer:V | tail -30
    echo "--- APK icindeki varliklar ---"
    adb shell pm path "$PKG" || true
    exit 1
fi

# Odanin aga duyuruldugunu dogrula: APK'yi kuran diger telefon odayi
# boylece adres yazmadan buluyor.
echo "--- oda aga duyuruluyor mu ---"
if adb logcat -d -s TabuServer:I | grep -q "Oda a"; then
    echo "evet: duyuru acildi"
else
    echo "HATA: oda duyurulamadi."
    adb logcat -d -s TabuServer:V System.out:I | tail -30
    exit 1
fi

echo "--- 4 oyunculu tam oyun, APK icindeki sunucuya karsi ---"
set +e
TABU_BASE="http://127.0.0.1:$HOST_PORT" node tabu/test/oyun.test.js
TEST_RC=$?
set -e

PID_AFTER=$(adb shell pidof "$PKG" | tr -d '\r')
echo "--- surec kimligi (test sonrasi): $PID_AFTER ---"
if [ "$PID_BEFORE" != "$PID_AFTER" ]; then
    echo "TESHIS: uygulama sureci test sirasinda OLDU ve yeniden basladi"
    echo "        ($PID_BEFORE -> $PID_AFTER). Oyun durumu bu yuzden sifirlandi."
fi

if [ "$PID_BEFORE" != "$PID_AFTER" ]; then
    echo "--- surec neden olduruldu ---"
    adb logcat -d | grep -iE "lmkd|lowmemorykiller|am_kill|kill ${PID_BEFORE}|Killing ${PID_BEFORE}|died|anteplizeki.*(die|kill)" \
        | tail -25 || true
    echo "--- cihaz bellegi ---"
    adb shell cat /proc/meminfo 2>/dev/null | head -5 || true
fi

echo "--- uygulamayla ilgili sistem kayitlari ---"
adb logcat -d | grep -iE "anteplizeki" \
    | grep -viE "AppsFilter|ConnectivityService|NetworkFactory|CarrierSvc|ImsResolver|ActivityThread" \
    | tail -25 || true

if adb logcat -d | grep -q "FATAL EXCEPTION"; then
    echo "HATA: uygulama cokmus."
    adb logcat -d | grep -A 30 "FATAL EXCEPTION" | head -60
    exit 1
fi

if [ "$TEST_RC" -ne 0 ]; then
    echo "HATA: cihaz testi basarisiz (cikis kodu $TEST_RC)."
    exit "$TEST_RC"
fi

echo "Cihaz testi gecti."
