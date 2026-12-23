# 🎮 Oyun Odası — yerel WiFi parti oyunları

4 (veya daha fazla) kişiyle, aynı WiFi'ye bağlı telefonlardan oynanan Tabu.
Bir cihaz **sunucu** olur, diğerleri (iPhone dahil) tarayıcıdan girer.
İnternet gerekmez, hesap açmak gerekmez.

Oynamanın iki yolu var:

| | Nasıl | Kime uygun |
|---|---|---|
| **APK** (önerilen) | Android telefona kur, aç, "oda kur" ya da listeden odaya katıl | Tarayıcıyla uğraşmak istemeyen |
| **Tarayıcı** | Oda kuran telefonun ekranındaki adrese gir | iPhone'lular ve kurmak istemeyenler |
| **Node** | Termux veya bilgisayarda `node server.js` | Kodu kurcalamak isteyen |

**APK:** [Releases → tabu-apk](../../releases/tag/tabu-apk) · ayrıntılar için
[`tabu-android/README.md`](../tabu-android/README.md)

---

## Node sürümü

```bash
cd tabu
node server.js
```

Çıktıdaki `http://192.168.x.x:3000` adresini herkes tarayıcısına yazar.
`npm install` **gerekmiyor** — hiçbir dış pakete bağlı değil.

Android'de Termux ile çalıştırmak için: [F-Droid'den Termux](https://f-droid.org/packages/com.termux/)
kur, sonra `pkg install nodejs-lts -y` ve yukarıdaki komut.

Port değiştirmek için: `PORT=8080 node server.js`

---

## Nasıl oynanır

Takım A ve Takım B sırayla el oynar. Her elde herkes **farklı bir ekran** görür:

| Rol | Kim | Ekranda ne var |
|---|---|---|
| **Anlatan** | Sırası gelen takımın bir üyesi | Kelime + 5 yasaklı kelime, `Doğru` / `Pas` |
| **Tahminci** | Anlatanın takım arkadaş(lar)ı | Kelimeyi **göremez** — sadece sayaç |
| **Denetçi** | Karşı takımın herkesi | Kelime + yasaklılar, kırmızı `TABU!` butonu |

- **Doğru: +1 puan.** Anlatan basar.
- **Tabu: −1 puan.** Anlatan yasaklı bir kelimeyi söylerse karşı takım basar.
- **Pas: 0 puan.** El başına sınırlı (varsayılan 3).
- Süre dolunca el otomatik biter.

### El özeti
El bitince oynanan kelimeler listelenir. Yanlış işaretlenen olduysa **anlatan**
kelimenin üstüne dokunarak sonucu değiştirir: Doğru → Tabu → Pas → Doğru.
Skor anında güncellenir. Kavga çıkmasın diye. 🙂

### Ayarlar (lobide, kurucu değiştirir)
- **Süre:** 30–180 sn (varsayılan 60)
- **Pas hakkı:** 0–10 (varsayılan 3)
- **Her takım kaç el oynasın:** 1–10 (varsayılan 3)

Odaya ilk giren **kurucu** olur: ayarları yapar, oyunu başlatır, oyuncu
çıkarabilir, oyun sonunda yeni oyun kurar.

---

## Detaylar

- **Takımlar** girişte A, B, A, B diye dağıtılır; lobide değiştirilebilir.
- **Anlatan sırası** takım içinde dönüşümlüdür — herkes eşit sayıda anlatır.
- **Bağlantı koparsa** sayfa kendini yeniden bağlar; aynı isimle geri dönersin,
  takımın ve skorlar korunur.
- **Kelime gizliliği sunucuda uygulanır:** tahmincinin cihazına kelime hiç
  gönderilmez. Geliştirici araçlarını açıp bakma gibi bir hile yok.
- **131 kart** var (`words.json`). Kendi kelimeni eklemek için:
  ```json
  { "kelime": "KELİME", "yasakli": ["bir", "iki", "üç", "dört", "beş"] }
  ```
  Node sürümünde sunucuyu yeniden başlat; APK'da yeniden derle (deste
  derleme sırasında APK'ya kopyalanır, iki sürüm asla ayrışmaz).

## Sorun giderme

| Sorun | Çözüm |
|---|---|
| Arkadaşlar adrese giremiyor | Hepsi aynı WiFi'de mi? Misafir ağı cihazları yalıtır, ana ağa geçin. |
| Adres değişti | Telefonun IP'si her bağlanışta değişebilir; ekranda yazan güncel adresi kullan. |
| Hotspot açtım, olmuyor | Bazı Android sürümleri hotspot istemcilerini birbirinden yalıtır. Normal WiFi kullanın. |
| Sayfa takıldı | Yenile — aynı kimlikle oyuna geri dönersin. |

## Test

```bash
node test/oyun.test.js        # Node sunucusunu kendi başlatır, 46 kontrol
```

Aynı takımı Java/Android çekirdeğine karşı koşturmak için
[`tabu-android/README.md`](../tabu-android/README.md).
