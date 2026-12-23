# WiFi Parti Oyunları — proje devir notu

Bir telefon **sunucu** olur, herkes aynı WiFi'den bağlanıp oynar. İnternet
gerekmez, hesap gerekmez. Şu an iki oyun var: **Tabu** ve **Kelime Oyunu**
(Scrabble türü). Hedef kitle: akşam bir araya gelen 2–6 arkadaş.

Bu dosya, projeyi hiç görmemiş birinin (ya da yeni bir Claude oturumunun)
kaldığı yerden devam edebilmesi için yazıldı. Özellikle **"neden böyle
yazıldı"** bölümü önemli: oradaki kararların çoğu gerçek oyun sırasında
çıkan hatalardan öğrenildi, koda bakarak anlaşılmaz.

---

## Şu anki durum

| | |
|---|---|
| Kod | `github.com/anteplizeki/surya_ponpon_arsiv`, **dal: `claude/tabu-game-design-1gqkly`** |
| Durum | main'den 20 commit ileride, uzak dal güncel, CI yeşil |
| APK | [Releases → tabu-apk](https://github.com/anteplizeki/surya_ponpon_arsiv/releases/tag/tabu-apk) · ~900 KB |
| Paket kimliği | `com.anteplizeki.tabu` · uygulama adı ekranda "Tabu" |

> Not: kod şu an başka bir projeye (bir React arşiv uygulaması) ait deponun
> içinde bir dalda duruyor. Oyunla ilgili her şey yalnızca şu üç klasörde:
> `tabu/`, `tabu-android/`, `kelime/` — artı `.github/workflows/`.
> Taşınacaksa bu dördü yeterli, deponun kökündeki diğer dosyalar alakasız.

**Çalışan özellikler:** oda kurma, ağdan oda bulup katılma, Tabu, Kelime
Oyunu, süreç ölse bile oyunun kaldığı yerden sürmesi, kopan oyuncunun geri
dönmesi, kurucu/anlatan rolünün otomatik devri.

---

## Oyunlar

### Tabu
Takım A ve B sırayla el oynar. Her oyuncu **farklı bir ekran** görür:

| Rol | Kim | Ekranda |
|---|---|---|
| Anlatan | Sırası gelen takım üyesi | Kelime + 5 yasaklı, `Doğru` / `Pas` |
| Tahminci | Anlatanın takım arkadaşı | Kelimeyi **göremez**, sadece sayaç |
| Denetçi | Karşı takımın herkesi | Kelime + yasaklılar, `TABU!` düğmesi |

Doğru +1, tabu −1, pas 0 (el başına sınırlı). Süre dolunca el otomatik
biter; özet ekranında anlatan yanlış işaretlenen kelimeyi düzeltebilir
(Doğru → Tabu → Pas). 131 kart, `tabu/words.json`.

**Düzgün oynanması için her takımda en az 2 kişi gerekir** (yoksa tahminci
olmaz ve kelime herkeste görünür — lobide bunun uyarısı çıkar).

### Kelime Oyunu
Scrabble türü. 15×15 klasik veya 11×11 hızlı tahta, 100 taşlık standart
Türkçe harf dağılımı (`kelime/harfler.json`, düzenlenebilir).

- Yerleştirme kuralları: tek satır/sütun, boşluksuz, ilk hamle merkezden,
  sonrakiler mevcut bir taşa değmeli.
- Oluşan **bütün çapraz kelimeler** de doğrulanır ve puanlanır.
- Prim kareler yalnız yeni konan taşlarda; 7 harfin hepsini kullanmaya +50;
  joker 0 puan; oyun sonunda elde kalan harfler düşülür.
- Geçersiz hamlede taşlar tahtadan geri alınır, tahtada iz kalmaz.
- **Yatay ekran için tasarlandı**; dikeyde "telefonu yan çevir" uyarısı çıkar.
- Sözlük: 246.136 Türkçe kelime. Kurucu isterse sözlük kontrolünü kapatabilir.

Kelime oyunu **yalnızca Android tarafında** var (aşağıda sebebi).

---

## Mimari

```
   [sunucu telefon]                         [diğer oyuncular]
 ┌──────────────────────┐
 │ Android uygulaması   │   WiFi
 │  ├ TabuServer        │ ◄────── aynı uygulama: odayı UDP ile bulur,
 │  │   HTTP + SSE      │          WebView'da açar
 │  ├ Kesif (UDP)       │ ◄────── tarayıcı: http://192.168.x.x:8080
 │  ├ GameEngine        │          (iPhone'lular ve APK kurmayanlar)
 │  │   └ KelimeOyunu   │
 │  └ WebView           │ ◄────── telefon sahibi de böyle oynar
 └──────────────────────┘
```

**Temel fikir:** sunucu her oyuncuya *farklı bir görüm* gönderir. Tabu'da
kelime tahmincinin cihazına hiç gitmez; Kelime Oyunu'nda oyuncunun rafı
yalnızca kendisine gider. Gizlilik istemcide değil sunucuda uygulanır,
dolayısıyla ekranı kurcalayarak hile yapılamaz. Bu mekanizma projenin en
değerli parçası: gizli bilgi içeren her oyun bunun üstüne kurulabilir.

### Dosya haritası

**`tabu/`** — web istemcisi ve Node sunucusu
| Dosya | Satır | Ne yapar |
|---|---|---|
| `public/app.js` | 760 | Tüm ekranlar: giriş, lobi, Tabu, kelime tahtası, sonuç |
| `public/style.css` | 376 | Mobil öncelikli stiller + yatay kelime tahtası |
| `public/index.html` | 16 | Kabuk |
| `server.js` | 520 | Node sunucusu (**yalnızca Tabu**), Java ile aynı HTTP API |
| `words.json` | — | 131 Tabu kartı |
| `test/oyun.test.js` | — | 4 oyunculu tam Tabu simülasyonu |
| `test/kilitlenme.test.js` | — | Anlatan/kurucu kopması, hayalet oyuncu |

**`tabu-android/app/src/main/java/com/anteplizeki/tabu/core/`** — saf Java,
Android'e hiç bağımlı değil, masaüstünde derlenip test edilebilir
| Dosya | Satır | Ne yapar |
|---|---|---|
| `GameEngine.java` | 845 | Oda (oyuncular, kurucu, kalıcılık) + Tabu kuralları + oyun seçimi |
| `KelimeOyunu.java` | 704 | Tahta, torba, raflar, yerleştirme kuralları, puanlama |
| `TabuServer.java` | 404 | HTTP + SSE sunucusu, statik dosya servisi |
| `Json.java` | 205 | Küçük JSON yazıcı/okuyucu (dış bağımlılık yok) |
| `Kesif.java` | 192 | Odayı UDP ile duyurur / ağdaki odaları bulur |
| `Sozluk.java` | 75 | Sıralı bayt bloğunda ikili arama |
| `StateStore.java`, `AssetSource.java` | 30 | Soyutlamalar (kalıcılık, varlık okuma) |

**`tabu-android/app/src/main/java/com/anteplizeki/tabu/`** — Android katmanı
| Dosya | Satır | Ne yapar |
|---|---|---|
| `MainActivity.java` | 219 | Açılış seçimi (oda kur / odaya katıl) + WebView |
| `ServerService.java` | 192 | Ön plan servisi, wake/wifi/multicast kilitleri, bildirim |
| `FileStateStore.java` | 47 | Oyun durumunu özel klasöre atomik yazar |
| `AndroidAssets.java` | 43 | APK `assets/` → `AssetSource` |

**`kelime/`** — `sozluk.txt` (246.136 kelime, 2.9 MB) ve `harfler.json`
**`tabu-android/tools/`** — masaüstü koşumu ve testler (aşağıda)

### Web istemcisi tek kaynaktan gelir
`app/build.gradle` içindeki `prepareWebAssets` görevi derleme sırasında
`tabu/public/`, `tabu/words.json`, `kelime/sozluk.txt` ve
`kelime/harfler.json` dosyalarını APK'nın `assets/` klasörüne kopyalar.
Yani Node sürümü ile APK aynı istemciyi ve aynı veriyi paylaşır, ayrışamazlar.

### Uygulamanın hiç dış kütüphane bağımlılığı yok
AndroidX bile kullanılmıyor; `app/build.gradle` içinde `dependencies` bloğu
yok. JSON, HTTP, SSE, sözlük araması, keşif — hepsi elle yazıldı. Bu bilinçli:
APK ~900 KB ve derleme kırılganlığı en aza indi.

---

## Neden böyle yazıldı (bu bölümü atlama)

Aşağıdakilerin çoğu **gerçek oyun sırasında çıkan hatalardan** öğrenildi.
Bunları bilmeden kodu "sadeleştirmek" hataları geri getirir.

**1. El süresi tek seferlik zamanlayıcıya bağlı değil.**
Önce `schedule()` ile tek seferlik görev kullanılıyordu. Cihazda bu görev bir
kez aç kaldı ve **el hiç bitmedi**. Artık süre dolması `settle()` çağrısına
bağlı: 250 ms'lik tikte, her eylemden ve her görüm üretiminden önce kontrol
ediliyor. Gecikme olsa bile hiçbir istemci süresi dolmuş eli "oynanıyor"
göremiyor.

**2. Oyun durumu diske yazılıyor.**
Emülatörde uygulama sürecinin oyun ortasında **öldürülüp yeniden başladığı
ölçüldü** (PID 3059 → 5666), üstelik ön plan servisi doğru kurulmuş olmasına
rağmen (`isForeground=true`). Android bellek sıkışınca bunu yapabiliyor.
Durum saklanmasa skorlar sıfırlanırdı. Her değişiklikte JSON olarak yazılıyor,
`START_STICKY` ile geri gelen servis okuyor, tarayıcılar kendiliğinden
yeniden bağlanıyor. Altı saatten eski kayıt yok sayılır. **Yazma atomik
olmalı** (geçici dosya + taşıma); olmadığında süreç yazma ortasında ölünce
kayıt bozuluyordu.

**3. Anlatan ve kurucu rolleri otomatik devrediliyor.**
Gerçek oyunda yaşandı: anlatan seçilen oyuncunun bağlantısı koptu ve **hiç
kimsenin ekranında "Başla" düğmesi çıkmadı**, oyun kilitlendi. Üç boşluk
birleşiyordu: (a) anlatan bağlı olup olmadığına bakılmadan seçiliyordu,
(b) kurucu çevrimdışı olunca kimsede yetki kalmıyordu, (c) aynı isimle
yeniden giren oyuncu hayalet kayıt bırakıyordu (4 oyuncu 9'a çıkmıştı).
Hepsi kapatıldı; ayrıca arayüzde kurucuya her zaman açık çıkış yolları var
(eli başlat, kopan oyuncuyu çıkar, oyunu sıfırla).

**4. Yeniden çizimde odaklı input korunuyor.**
Kullanıcı giriş ekranında isim yazamıyordu, klavye açılıp kapanıyordu.
Sebep: kelime tahtası için eklenen `resize` dinleyicisi. Android'de klavye
açılınca görünüm kısalıyor, `resize` tetikleniyor, ekran yeniden çizilince
input yok edilip odak düşüyordu. Artık `resize` yalnızca kelime oyununda
yeniden çiziyor, ayrıca `render()` odaklı input'un değerini, odağını ve
imleç yerini koruyor.

**5. Eylem API'si form-encoded, JSON gövde değil.**
Node ve Java sunucuları birebir aynı HTTP arayüzünü konuşsun ve tek istemci
ikisiyle de çalışsın diye. Java tarafında JSON gövde ayrıştırma ihtiyacını
da ortadan kaldırdı.

**6. Sözlük HashSet değil, sıralı bayt bloğu.**
246 bin kelimeyi `HashSet<String>` olarak tutmak telefonda onlarca MB
tutardı. Dosya `LC_ALL=C sort` ile sıralı; arama işaretsiz bayt
karşılaştırmasıyla ikili arama. Yükleme 20 ms, arama 0.3 µs, bellek birkaç
MB. **Sıralama ile karşılaştırma aynı düzeni kullanmak zorunda.**
Kaynak: LibreOffice Türkçe sözlüğü, **MPL-2.0** (Harun Reşit Zafer) — atıfla
paketlenebilir.

**7. Kelime oyunu yalnızca Java tarafında.**
Node sunucusu sadece Tabu'yu biliyor. Bu karmaşıklıktaki bir oyunu iki dilde
sürdürmek sürekli ayrışma ve çift hata kaynağı olurdu. Node yolu (Termux /
bilgisayar) Tabu için duruyor.

**8. Oda bulma mDNS değil, basit UDP.**
Dış bağımlılık istemedik ve mDNS bazı telefonlarda güvenilmez çalışıyor.
İstemci ağa yayın yapar, sunucu oda adını ve portunu döner. Sunucu tarafında
`MulticastLock` alınıyor, yoksa bazı telefonlar güç tasarrufunda gelen
soruları hiç görmüyor. **Bazı yönlendiriciler (özellikle misafir ağları)
yayını engeller** — bu yüzden elle adres girme seçeneği şart, kaldırılmamalı.

---

## Test altyapısı

Oyun mantığı Android'den bağımsız olduğu için neredeyse her şey masaüstünde
koşuyor. Aynı test takımı hem Node hem Java sunucusuna karşı çalışabiliyor
(`TABU_BASE` değişkeniyle), bu da iki sürümün ayrışmadığını garanti ediyor.

| Test | Neyi doğrular |
|---|---|
| `tabu/test/oyun.test.js` | 4 oyunculu tam Tabu: roller, kelime gizliliği, puanlama, pas limiti, el özeti düzeltme, sıra dönüşümü, kopup geri dönme, süre dolunca otomatik bitiş, statik dosyalar |
| `tabu/test/kilitlenme.test.js` | Anlatan çevrimdışı kalınca oyunun kilitlenmemesi, kurucu devri, hayalet oyuncu oluşmaması |
| `KelimeOyunuTest.java` | Yerleştirme kuralları, çapraz kelimeler, prim çarpanları, joker, 7-harf bonusu, geçersiz hamlede geri alma, gizli raf, 11×11 |
| `KesifTest.java` | Odanın bulunması, oda adının güncel yayınlanması, duyuru durunca kaybolması |
| `tools/kalicilik.test.js` | Tabu: sunucuyu `SIGKILL` ile öldürüp oyunun korunması |
| `tools/kelime-kalicilik.test.js` | Kelime: tahta, raflar, torba, puanlar, sıra korunuyor mu |
| `tools/arayuz.test.js` | 4 gerçek tarayıcıyla Tabu'yu baştan sona oynar; anlatanın sekmesini kapatıp kilitlenmediğini sınar |
| `tools/kelime-arayuz.test.js` | Yatay ekranda kelime oyununu oynar, dikeyde uyarı çıktığını doğrular |
| `tools/klavye.test.js` | Yazarken klavye açılması ve sunucu yayını geldiğinde odağın düşmemesi |

**Sunucu testleri yetmiyor.** "Düğmenin hiç çıkmaması" gibi hatalar yalnızca
ekrana bakan testlerle yakalanıyor — gerçek kilitlenme hatası tam olarak
böyleydi. Yeni özellik eklerken arayüz testine de bir senaryo ekle.

**Testi değiştirirken:** bir testi geçsin diye gevşetmeden önce negatif
kontrol yap — düzeltmeyi geri alıp testin gerçekten düştüğünü gör. Bu projede
iki kez işe yaradı (tik görevi ve klavye odağı).

### CI (`.github/workflows/tabu-android.yml`)
Üç iş: **build** → **smoke** → **release**. Hepsi geçmeden APK yayınlanmaz.

- `build`: yukarıdaki testlerin tamamı + APK derleme + sözlüğün APK'ya
  girdiğinin kontrolü
- `smoke`: APK bir **API 34 emülatörüne** kurulur, uygulama açılır ve `adb`
  port yönlendirmesiyle tam oyun simülasyonu *uygulamanın kendi sunucusuna*
  karşı koşulur; sözlüğün cihazda yüklendiği ve odanın duyurulduğu doğrulanır
- `release`: APK'yı `tabu-apk` etiketine yükler

### Yerelde koşturma
```bash
# Node sürümü (yalnızca Tabu)
node tabu/server.js                    # http://<ip>:3000
node tabu/test/oyun.test.js

# Java çekirdeği masaüstünde (her iki oyun)
javac -d /tmp/out tabu-android/app/src/main/java/com/anteplizeki/tabu/core/*.java \
                  tabu-android/tools/DesktopMain.java
java -cp /tmp/out DesktopMain tabu 8080 [durum-dosyasi.json]
TABU_BASE=http://127.0.0.1:8080 node tabu/test/oyun.test.js

# Arayüz testleri (Playwright gerekir)
cd tabu-android/tools && npm install && npx playwright install chromium
node tabu-android/tools/kelime-arayuz.test.js

# APK
cd tabu-android && ./gradlew assembleDebug     # JDK 17 + Android SDK 34
```

---

## Bilinen eksikler ve açık kararlar

**Hiç fiziksel cihazda test edilmedi.** Her şey emülatörde doğrulandı. En
büyük belirsizlik: **iki gerçek telefon arasında oda bulma**. Tek emülatörle
ikinci cihaz simüle edilemedi; protokol masaüstünde gerçek ağ yayınıyla
çalışıyor ama ev yönlendiricilerinde davranış değişebilir. Liste boş çıkarsa
elle adres yolu var.

**Uygulama adı hâlâ "Tabu"** ama içinde iki oyun var. Karar verilmedi.
Seçenekler: (a) yalnızca görünen adı değiştir — güncellemeler eski APK'nın
üstüne kurulur, kimse bir şey silmez; (b) paket kimliğini de değiştir — en
temizi ama yeni APK ayrı uygulama olarak kurulur, herkesin eskisini silmesi
gerekir; (c) olduğu gibi bırak.

**Harf puanları doğrulanamadı.** `kelime/harfler.json` içindeki Türkçe
dağılım (100 taş) standart kabul edilen değerlerle yazıldı ama otoriter bir
kaynakla karşılaştırılmadı. Tek dosya; itiraz olursa düzenlenip yeniden
derlenir.

**`GameEngine.java` 845 satır** ve iki iş yapıyor: oda yönetimi (oyuncular,
kurucu, kalıcılık, bağlantı) + Tabu kuralları + oyun seçimi. Üçüncü bir oyun
eklenirken oda katmanını ayrı bir sınıfa çıkarmak gerekir. Şu an iki oyun
için ayırmanın maliyeti faydasından fazlaydı.

**Sözlük kök kelime listesi değil**, çekimli biçimler de içeriyor
("doyamadığın" gibi). Scrabble için fena değil ama bazı tuhaf girdiler var.
Kurucu sözlük kontrolünü kapatabiliyor.

---

## Olası sonraki adımlar

- **Kupa / turnuva modu** — birkaç el oynayıp toplam puanla şampiyon çıkarmak
  (kullanıcı bahsetti, ne kastettiği netleşmedi: turnuva mı, iskambildeki
  kupa/Hearts oyunu mu?)
- **Üçüncü oyun** — gizli bilgi mekanizması hazır olduğu için bunlar ucuz
  çıkar: *Kim Casus?* (en az iş, 4 kişiyle en çok tutan), *Yalancı*
  (Fibbage türü), *Kod Adları*, *İsim-Şehir*
- Oda katmanını `GameEngine`'den ayırmak (üçüncü oyundan önce)
- Uygulama adı kararı
- Fiziksel cihazlarda oda bulma denemesi

---

## Kurulum (son kullanıcı)

1. APK'yı Android telefona indir, dokun, "bilinmeyen kaynak" uyarısını onayla.
2. Oynayacak herkese kur. Uygulamayı aç:
   - **Yeni oda kur** → bu telefon sunucu olur
   - **Yakındaki odalar** → listeden dokunup katıl
3. APK kurmayanlar (iPhone dahil) oda kuran telefonun ekranında yazan adresi
   tarayıcıya yazar.
4. Herkes aynı WiFi'de olmalı — misafir ağı cihazları birbirinden yalıtır.
