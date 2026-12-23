# 🎮 Oyun Odası — Android uygulaması

Aynı WiFi'ye bağlı telefonlarla oynanan Tabu. Bir telefon uygulamayı açar ve
**sunucu olur**; diğerleri (iPhone dahil) hiçbir şey kurmadan tarayıcıdan girer.
İnternet gerekmez.

## APK'yı indir

En güncel APK her zaman burada:
**[Releases → tabu-apk](../../releases/tag/tabu-apk)**

Kurulum: APK'yı telefona indir, dokun, "bilinmeyen kaynaklara izin ver" çıkarsa onayla.

## Katılmak için tarayıcı gerekmiyor

Uygulama hem **sunucu** hem **istemci** olabiliyor. Açılışta seçiyorsunuz:

- **Yeni oda kur** → bu telefon sunucu olur, oyunu kendi içinde açar.
- **Yakındaki odalar** → ağdaki odalar kendiliğinden listelenir, dokunup
  katılırsınız. Adres yazmak, tarayıcı açmak yok.

APK'yı kurmak istemeyenler (iPhone'lular dahil) eskisi gibi tarayıcıdan da
girebilir; iki yol birlikte çalışır.

Odalar basit bir UDP yayınıyla bulunuyor: istemci ağa "oda var mı?" diye
sorar, sunucu adını ve portunu yollar. mDNS yerine bunu seçtik çünkü dış
bağımlılık istemiyoruz ve bazı telefonlarda mDNS güvenilmez çalışıyor.
Bazı yönlendiriciler (özellikle misafir ağları) yayın paketlerini engeller;
bu yüzden **elle adres girme** seçeneği de duruyor — oda kuran telefonun
ekranında yazan adresi yazmanız yeterli.

## Nasıl çalışır

```
  [Android telefon]                    [diğer telefonlar]
  ┌────────────────────┐
  │ Tabu uygulaması    │   WiFi        [aynı uygulama, diğer telefon]
  │  ├ TabuServer      │ ◄──────────── odayı UDP ile bulur, WebView'da açar
  │  │  (HTTP + SSE)   │ ◄──────────── [tarayıcı] Safari / Chrome
  │  ├ Kesif (UDP)     │                http://192.168.1.34:8080
  │  └ WebView         │ ◄── kendisi de aynı sunucuya bağlanır
  └────────────────────┘
```

Uygulama açılınca ön planda bir servis başlar, telefonun yerel IP'sinde HTTP
sunucusu dinler ve ekranın üstünde adresi gösterir. Ekran kapansa bile
(wake lock + wifi lock) oyun kopmaz; bildirimdeki **Durdur** ile kapatılır.

## Mimari

| Dosya | Ne yapar |
|---|---|
| `core/GameEngine.java` | Oyun durumu, roller, puanlama, el sırası. **Android'den bağımsız saf Java.** |
| `core/TabuServer.java` | HTTP + SSE sunucusu, statik dosya servisi. Yine saf Java. |
| `core/Json.java` | Küçük JSON yazıcı/okuyucu (dış bağımlılık yok). |
| `core/AssetSource.java` | Statik dosyaların nereden okunacağı soyutlaması. |
| `AndroidAssets.java` | APK içindeki `assets/` klasörünü `AssetSource`'a bağlar. |
| `core/StateStore.java` | Oyun durumunun saklanacağı yer soyutlaması. |
| `core/Kesif.java` | Odayı yerel ağa duyurur ve ağdaki odaları bulur (UDP). |
| `ServerService.java` | Ön plan servisi: sunucu + wake/wifi lock + bildirim. |
| `FileStateStore.java` | Oyun durumunu uygulamanın özel klasörüne yazar. |
| `MainActivity.java` | Açılış seçimi (oda kur / odaya katıl) ve WebView. |
| `tools/DesktopMain.java` | Aynı çekirdeği masaüstünde koşturur (test için). |
| `tools/arayuz.test.js` | Dört tarayıcı açıp oyunu arayüzden baştan sona oynar. |
| `tools/kalicilik.test.js` | Sunucuyu `SIGKILL` ile öldürüp oyunun korunduğunu sınar. |

Uygulamanın **hiç dış kütüphane bağımlılığı yok** — AndroidX bile kullanmıyor.
`app/build.gradle` içinde `dependencies` bloğu bulunmamasının sebebi bu.

### Web istemcisi tek kaynaktan gelir

`app/build.gradle` içindeki `prepareWebAssets` görevi, derleme sırasında
`../tabu/public/` ve `../tabu/words.json` dosyalarını APK'nın `assets/`
klasörüne kopyalar. Yani **Node sürümü ile APK aynı istemciyi ve aynı kart
destesini paylaşır**, birbirinden ayrışamazlar.

## Kendin derlemek

Android Studio ile açıp çalıştırabilirsin, ya da komut satırından:

```bash
cd tabu-android
./gradlew assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk
```

Gerekenler: JDK 17 ve Android SDK (compileSdk 34). Başka bir şey yok.

## Test

Oyun mantığı Android'den bağımsız olduğu için masaüstünde koşuyor:

```bash
# Java çekirdeğini derle ve başlat
javac -d /tmp/jc app/src/main/java/com/anteplizeki/tabu/core/*.java tools/DesktopMain.java
java -cp /tmp/jc DesktopMain ../tabu 8099 &

# Node sürümüyle birebir aynı test takımını Java sunucusuna karşı koştur
TABU_BASE=http://127.0.0.1:8099 node ../tabu/test/oyun.test.js
```

Aynı 46 kontrol hem `node ../tabu/server.js` hem Java sunucusu için geçer —
iki sürümün davranışının ayrışmadığını böyle garanti ediyoruz.

CI altı aşama koşar ve **ancak altısı da geçerse** APK yayınlanır:

1. Node sunucusuna karşı test takımı
2. Java çekirdeğine karşı aynı test takımı
3. Kilitlenme senaryoları (anlatan/kurucu kopması, hayalet oyuncu)
4. Süreç öldürülürse oyunun korunduğu testi
5. **Arayüz testi:** dört gerçek tarayıcı açılır, oyun baştan sona
   *ekrana bakarak* oynanır. Sunucu testleri mantığı doğrular ama "butonun
   hiç çıkmaması" gibi bir hatayı yakalayamaz; bunun için.
6. **Gerçek cihaz testi:** APK bir API 34 emülatörüne kurulur, uygulama
   açılır ve `adb` port yönlendirmesiyle aynı 46 kontrol *uygulamanın kendi
   sunucusuna* koşturulur. Yani yayınlanan her APK'nın gerçekten bir
   Android'de çalıştığı doğrulanmıştır — sadece derlendiği değil.

### Oyun neden kilitlenmiyor

Gerçek oyunda yaşandı: anlatan seçilen oyuncunun bağlantısı koptu ve
**hiç kimsenin ekranında "Başla" butonu çıkmadı**, oyun ilerleyemedi.
Üç ayrı boşluk birleşince oluyordu, üçü de kapatıldı:

| Boşluk | Çözüm |
|---|---|
| Anlatan çevrimdışı olabiliyordu | Anlatan mümkünse bağlı oyunculardan seçilir; hazırlık aşamasında çevrimdışı kalırsa bağlı bir takım arkadaşına devredilir. El başladıktan sonra sabit kalır, bağlantı titremesiyle kelime el değiştirmez. |
| Kurucu çevrimdışı olabiliyordu | Kurucu yetkisi otomatik olarak bağlı bir oyuncuya geçer. |
| Aynı isimle yeniden girince hayalet oyuncu birikiyordu | Aynı isimde çevrimdışı tek kayıt varsa yeni oturum onu devralır. |

Ayrıca arayüzde kurucuya her zaman açık çıkış yolları var: anlatan
başlatamıyorsa **eli kurucu başlatabilir**, kopan oyuncuyu listeden
çıkarabilir ve **oyunu sıfırlayıp lobiye dönebilir**.

`tabu/test/kilitlenme.test.js` bu senaryoları zorluyor ve her iki sunucuya
karşı da koşuyor.

### Android uygulamayı öldürürse oyun kaybolmaz

Emülatör testinde uygulama sürecinin oyun ortasında **öldürülüp yeniden
başladığını** ölçtük (ön plan servisi doğru kurulmuş olmasına rağmen —
`isForeground=true`). Bellek sıkıştığında Android bunu yapabiliyor, bazı
üreticilerin pil yöneticileri daha da saldırgan.

Bu yüzden oyun durumu her değişiklikte uygulamanın özel klasörüne yazılıyor.
Servis `START_STICKY` ile geri geldiğinde durum okunuyor, tarayıcılardaki
`EventSource` kendiliğinden yeniden bağlanıyor ve oyun kaldığı yerden sürüyor —
skorlar, el sırası, anlatan ve takımlar korunarak. Altı saatten eski bir kayıt
yok sayılır, böylece ertesi gün uygulamayı açınca eski oyunun ortasına
düşmezsiniz.

`tabu-android/tools/kalicilik.test.js` bunu gerçekten sınıyor: sunucuyu oyun
ortasında `SIGKILL` ile öldürüp geri başlatıyor ve skorun, elin, anlatanın,
takımların korunduğunu doğruluyor. CI her değişiklikte koşturuyor.

### El süresi neden zamanlayıcıya bağlı değil

İlk sürümde el süresi tek seferlik bir `schedule()` görevine bağlıydı.
Emülatör testinde bu görev bir kez aç kaldı ve **el hiç bitmedi**. Oyunun
ortasında bunun olması kabul edilemez olduğu için mekanizma değişti:
`GameEngine` artık hiç iş parçacığı tutmuyor, sürenin dolması
`expireIfDue()` çağrısına bağlı. Bu çağrı hem 250 ms'lik tikte hem de her
eylem ve her görüm üretiminden önce yapılıyor; telefon bir an işi kıssa
bile hiçbir istemci süresi dolmuş bir eli "oynanıyor" göremiyor.
