package com.anteplizeki.tabu.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Türkçe kelime oyunu (Scrabble türü) çekirdeği.
 *
 * Android'den ve ağ katmanından bağımsız saf Java: masaüstünde de aynı sınıf
 * koşuyor, testler buna karşı yazılıyor. Oyuncu kimliklerini dışarıdan alır,
 * oyuncu listesini kendisi yönetmez - onu oda katmanı yapar.
 *
 * Her oyuncunun elindeki harfler gizlidir; {@link #viewJson} yalnızca istenen
 * oyuncunun kendi harflerini döndürür.
 */
public final class KelimeOyunu {

    /** Oyuncunun tahtaya koymak istediği tek bir taş. */
    public static final class Yerlesim {
        public final int satir;
        public final int sutun;
        public final char harf;     // jokerse temsil ettiği harf
        public final boolean joker;

        public Yerlesim(int satir, int sutun, char harf, boolean joker) {
            this.satir = satir;
            this.sutun = sutun;
            this.harf = harf;
            this.joker = joker;
        }
    }

    /** Oynanan bir hamlenin kaydı. */
    private static final class Kayit {
        final String oyuncuId;
        final String oyuncuAd;
        final String aciklama;
        final int puan;
        Kayit(String oyuncuId, String oyuncuAd, String aciklama, int puan) {
            this.oyuncuId = oyuncuId;
            this.oyuncuAd = oyuncuAd;
            this.aciklama = aciklama;
            this.puan = puan;
        }
    }

    public static final char JOKER = '*';
    private static final int EL_BOYU = 7;
    /** Üst üste bu kadar puansız tur olursa oyun biter (pas / harf değişimi). */
    private static final int BITIS_PAS_SAYISI = 6;

    // 15x15 klasik prim haritası. T/D kelime, t/d harf çarpanı.
    private static final String[] HARITA_15 = {
        "T..d...T...d..T",
        ".D...t...t...D.",
        "..D...d.d...D..",
        "d..D...d...D..d",
        "....D.....D....",
        ".t...t...t...t.",
        "..d...d.d...d..",
        "T..d...D...d..T",
        "..d...d.d...d..",
        ".t...t...t...t.",
        "....D.....D....",
        "d..D...d...D..d",
        "..D...d.d...D..",
        ".D...t...t...D.",
        "T..d...T...d..T",
    };

    // 11x11 hızlı mod: daha kısa oyun, telefonda daha rahat.
    private static final String[] HARITA_11 = {
        "T..d...d..T",
        ".D...t...D.",
        "..D..d..D..",
        "d..D...D..d",
        "....D.D....",
        ".t.d.D.d.t.",
        "....D.D....",
        "d..D...D..d",
        "..D..d..D..",
        ".D...t...D.",
        "T..d...d..T",
    };

    private final Sozluk sozluk;
    private final Map<Character, Integer> harfPuan = new HashMap<>();
    private final List<Character> dagilim = new ArrayList<>();
    private final Random rng;

    private int boyut;
    private String[] harita;
    private char[][] tahta;          // 0 = boş
    private boolean[][] jokerKare;   // o kareye konan taş joker mi (puan 0)
    private List<Character> torba = new ArrayList<>();
    private final Map<String, List<Character>> eller = new LinkedHashMap<>();
    private final Map<String, Integer> puanlar = new LinkedHashMap<>();
    private final List<String> sira = new ArrayList<>();
    private final List<Kayit> gecmis = new ArrayList<>();
    private int siradaki = 0;
    private int puansizTur = 0;
    private boolean bitti = false;
    private String sonHamleOzeti = "";

    public KelimeOyunu(String harflerJson, Sozluk sozluk, Random rng) {
        this.sozluk = sozluk;
        this.rng = rng;
        yukleDagilim(harflerJson);
    }

    @SuppressWarnings("unchecked")
    private void yukleDagilim(String harflerJson) {
        Map<String, Object> kok = (Map<String, Object>) Json.parse(harflerJson);
        for (Object o : (List<Object>) kok.get("harfler")) {
            Map<String, Object> m = (Map<String, Object>) o;
            String harf = (String) m.get("harf");
            int adet = (int) ((Number) m.get("adet")).longValue();
            int puan = (int) ((Number) m.get("puan")).longValue();
            char c = harf.charAt(0);
            harfPuan.put(c, puan);
            for (int i = 0; i < adet; i++) dagilim.add(c);
        }
        if (dagilim.isEmpty()) throw new IllegalArgumentException("Harf dağılımı boş");
    }

    public int tasSayisi() { return dagilim.size(); }

    // ------------------------------------------------------------- kurulum

    /** Oyunu baştan kurar: torbayı karar, herkese 7 harf dağıtır. */
    public synchronized void basla(List<String> oyuncuIdleri, int boyut) {
        this.boyut = (boyut == 11) ? 11 : 15;
        this.harita = (this.boyut == 11) ? HARITA_11 : HARITA_15;
        tahta = new char[this.boyut][this.boyut];
        jokerKare = new boolean[this.boyut][this.boyut];

        torba = new ArrayList<>(dagilim);
        Collections.shuffle(torba, rng);

        eller.clear();
        puanlar.clear();
        sira.clear();
        gecmis.clear();
        siradaki = 0;
        puansizTur = 0;
        bitti = false;
        sonHamleOzeti = "";

        for (String id : oyuncuIdleri) {
            sira.add(id);
            puanlar.put(id, 0);
            eller.put(id, new ArrayList<>());
            tamamlaEl(id);
        }
    }

    public synchronized boolean basladiMi() { return !sira.isEmpty(); }
    public synchronized boolean bittiMi() { return bitti; }

    private void tamamlaEl(String id) {
        List<Character> el = eller.get(id);
        while (el.size() < EL_BOYU && !torba.isEmpty()) {
            el.add(torba.remove(torba.size() - 1));
        }
    }

    /** Sırası gelen oyuncunun kimliği; oyun bittiyse veya kurulmadıysa null. */
    public synchronized String siradakiOyuncu() {
        if (bitti || sira.isEmpty()) return null;
        return sira.get(siradaki % sira.size());
    }

    private void siradakiniIlerlet() {
        siradaki = (siradaki + 1) % Math.max(1, sira.size());
    }

    /** Oyundan ayrılan oyuncuyu sıradan çıkarır (harfleri torbaya döner). */
    public synchronized void oyuncuyuCikar(String id) {
        int idx = sira.indexOf(id);
        if (idx < 0) return;
        List<Character> el = eller.remove(id);
        if (el != null) {
            torba.addAll(el);
            Collections.shuffle(torba, rng);
        }
        sira.remove(idx);
        puanlar.remove(id);
        if (sira.isEmpty()) {
            bitti = true;
            return;
        }
        if (idx < siradaki) siradaki--;
        siradaki = Math.floorMod(siradaki, sira.size());
    }

    // -------------------------------------------------------------- hamle

    /**
     * Hamleyi doğrular, puanlar ve uygular.
     *
     * @return hata mesajı, hamle geçerliyse null
     */
    public synchronized String hamleYap(String pid, List<Yerlesim> yerlesimler, String oyuncuAd,
                                        boolean sozlukZorunlu) {
        String hata = sirandaMi(pid);
        if (hata != null) return hata;
        if (yerlesimler == null || yerlesimler.isEmpty()) return "Tahtaya hiç harf koymadın.";
        if (yerlesimler.size() > EL_BOYU) return "En fazla " + EL_BOYU + " harf koyabilirsin.";

        // 1) Kareler tahtada ve boş mu, aynı kareye iki taş var mı?
        boolean[][] yeniKare = new boolean[boyut][boyut];
        for (Yerlesim y : yerlesimler) {
            if (y.satir < 0 || y.satir >= boyut || y.sutun < 0 || y.sutun >= boyut) {
                return "Harf tahtanın dışında.";
            }
            if (tahta[y.satir][y.sutun] != 0) return "O kare zaten dolu.";
            if (yeniKare[y.satir][y.sutun]) return "Aynı kareye iki harf koyamazsın.";
            if (harfPuan.get(y.harf) == null) return "Geçersiz harf: " + y.harf;
            yeniKare[y.satir][y.sutun] = true;
        }

        // 2) Harfler elinde var mı (joker dahil)?
        List<Character> elKopya = new ArrayList<>(eller.get(pid));
        for (Yerlesim y : yerlesimler) {
            char gereken = y.joker ? JOKER : y.harf;
            if (!elKopya.remove((Character) gereken)) {
                return y.joker ? "Elinde joker yok." : "Elinde '" + buyuk(y.harf) + "' harfi yok.";
            }
        }

        // 3) Hepsi tek satırda veya tek sütunda mı?
        boolean tekSatir = true, tekSutun = true;
        int s0 = yerlesimler.get(0).satir, k0 = yerlesimler.get(0).sutun;
        for (Yerlesim y : yerlesimler) {
            if (y.satir != s0) tekSatir = false;
            if (y.sutun != k0) tekSutun = false;
        }
        if (!tekSatir && !tekSutun) return "Harfler tek bir satırda ya da sütunda olmalı.";

        boolean ilkHamle = tahtaBos();

        // Taşları geçici olarak koy. Hamle kabul edilmezse finally bloğu geri alır:
        // reddedilen bir hamle tahtada iz bırakmamalı.
        boolean kabul = false;
        for (Yerlesim y : yerlesimler) {
            tahta[y.satir][y.sutun] = y.harf;
            jokerKare[y.satir][y.sutun] = y.joker;
        }

        try {
            // 4) Aralarında boşluk kalmamalı.
            if (tekSatir) {
                int min = boyut, max = -1;
                for (Yerlesim y : yerlesimler) { min = Math.min(min, y.sutun); max = Math.max(max, y.sutun); }
                for (int c = min; c <= max; c++) {
                    if (tahta[s0][c] == 0) return "Harfler arasında boşluk kalamaz.";
                }
            } else {
                int min = boyut, max = -1;
                for (Yerlesim y : yerlesimler) { min = Math.min(min, y.satir); max = Math.max(max, y.satir); }
                for (int r = min; r <= max; r++) {
                    if (tahta[r][k0] == 0) return "Harfler arasında boşluk kalamaz.";
                }
            }

            // 5) İlk hamle merkezden geçmeli; sonrakiler mevcut bir taşa değmeli.
            if (ilkHamle) {
                int orta = boyut / 2;
                boolean ortadan = false;
                for (Yerlesim y : yerlesimler) if (y.satir == orta && y.sutun == orta) ortadan = true;
                if (!ortadan) return "İlk kelime ortadaki kareden geçmeli.";
            } else {
                boolean degiyor = false;
                for (Yerlesim y : yerlesimler) {
                    if (komsuDolu(y.satir, y.sutun, yeniKare)) { degiyor = true; break; }
                }
                if (!degiyor) return "Yeni kelime tahtadaki bir harfe değmeli.";
            }

            // 6) Oluşan bütün kelimeleri topla. Ana kelimenin yanı sıra, konan her
            //    taşın dik yönde oluşturduğu kelimeler de sayılır ve puanlanır.
            List<int[]> araliklar = new ArrayList<>();
            if (tekSatir) {
                araliklar.add(yatayAralik(s0, k0));
                for (Yerlesim y : yerlesimler) {
                    int[] dikey = dikeyAralik(y.satir, y.sutun);
                    if (dikey[2] - dikey[0] > 0) araliklar.add(dikey);   // satır açıklığı
                }
            } else {
                araliklar.add(dikeyAralik(s0, k0));
                for (Yerlesim y : yerlesimler) {
                    int[] yatay = yatayAralik(y.satir, y.sutun);
                    if (yatay[3] - yatay[1] > 0) araliklar.add(yatay);   // sütun açıklığı
                }
            }

            List<String> kelimeler = new ArrayList<>();
            int toplam = 0;
            for (int[] a : araliklar) {
                String kelime = araliktanKelime(a);
                if (kelime.length() < 2) continue;
                if (sozlukZorunlu && !sozluk.icerir(kelime)) {
                    return "'" + buyuk(kelime) + "' sözlükte yok.";
                }
                kelimeler.add(kelime);
                toplam += araligiPuanla(a, yeniKare);
            }
            if (kelimeler.isEmpty()) return "En az iki harfli bir kelime oluşturmalısın.";

            if (yerlesimler.size() == EL_BOYU) toplam += 50;   // hepsini kullanma ödülü

            // 7) Hamle geçerli: kalıcı yap.
            List<Character> el = eller.get(pid);
            for (Yerlesim y : yerlesimler) el.remove((Character) (y.joker ? JOKER : y.harf));
            tamamlaEl(pid);
            puanlar.put(pid, puanlar.getOrDefault(pid, 0) + toplam);

            StringBuilder ozet = new StringBuilder();
            for (String k : kelimeler) {
                if (ozet.length() > 0) ozet.append(" + ");
                ozet.append(buyuk(k));
            }
            if (yerlesimler.size() == EL_BOYU) ozet.append(" (+50)");
            gecmis.add(new Kayit(pid, oyuncuAd, ozet.toString(), toplam));
            sonHamleOzeti = oyuncuAd + ": " + ozet + " · " + toplam + " puan";

            puansizTur = 0;
            if (el.isEmpty() && torba.isEmpty()) bitir(pid);
            else siradakiniIlerlet();

            kabul = true;
            return null;
        } finally {
            if (!kabul) geriAl(yerlesimler);
        }
    }

    private boolean tahtaBos() {
        for (int r = 0; r < boyut; r++) for (int c = 0; c < boyut; c++) if (tahta[r][c] != 0) return false;
        return true;
    }

    private boolean komsuDolu(int r, int c, boolean[][] gecici) {
        int[][] yon = { { -1, 0 }, { 1, 0 }, { 0, -1 }, { 0, 1 } };
        for (int[] d : yon) {
            int rr = r + d[0], cc = c + d[1];
            if (rr < 0 || rr >= boyut || cc < 0 || cc >= boyut) continue;
            if (tahta[rr][cc] != 0 && !gecici[rr][cc]) return true;
        }
        return false;
    }

    /** {satirBas, sutunBas, satirSon, sutunSon} */
    private int[] yatayAralik(int r, int c) {
        int bas = c, son = c;
        while (bas - 1 >= 0 && tahta[r][bas - 1] != 0) bas--;
        while (son + 1 < boyut && tahta[r][son + 1] != 0) son++;
        return new int[] { r, bas, r, son };
    }

    private int[] dikeyAralik(int r, int c) {
        int bas = r, son = r;
        while (bas - 1 >= 0 && tahta[bas - 1][c] != 0) bas--;
        while (son + 1 < boyut && tahta[son + 1][c] != 0) son++;
        return new int[] { bas, c, son, c };
    }

    private String araliktanKelime(int[] a) {
        StringBuilder sb = new StringBuilder();
        if (a[0] == a[2]) {
            for (int c = a[1]; c <= a[3]; c++) sb.append(tahta[a[0]][c]);
        } else {
            for (int r = a[0]; r <= a[2]; r++) sb.append(tahta[r][a[1]]);
        }
        return sb.toString();
    }

    /** Bir kelimeyi puanlar. Primler yalnızca bu hamlede konan taşlarda geçerli. */
    private int araligiPuanla(int[] a, boolean[][] yeni) {
        int toplam = 0;
        int kelimeCarpani = 1;
        boolean yatay = (a[0] == a[2]);
        int adet = yatay ? (a[3] - a[1] + 1) : (a[2] - a[0] + 1);
        for (int i = 0; i < adet; i++) {
            int r = yatay ? a[0] : a[0] + i;
            int c = yatay ? a[1] + i : a[1];
            int puan = jokerKare[r][c] ? 0 : harfPuan.getOrDefault(tahta[r][c], 0);
            if (yeni[r][c]) {
                char prim = harita[r].charAt(c);
                if (prim == 'd') puan *= 2;
                else if (prim == 't') puan *= 3;
                else if (prim == 'D') kelimeCarpani *= 2;
                else if (prim == 'T') kelimeCarpani *= 3;
            }
            toplam += puan;
        }
        return toplam * kelimeCarpani;
    }

    private void bitir(String bitirenId) {
        bitti = true;
        int ek = 0;
        for (Map.Entry<String, List<Character>> e : eller.entrySet()) {
            if (e.getKey().equals(bitirenId)) continue;
            int elDegeri = 0;
            for (char c : e.getValue()) elDegeri += harfPuan.getOrDefault(c, 0);
            puanlar.put(e.getKey(), puanlar.getOrDefault(e.getKey(), 0) - elDegeri);
            ek += elDegeri;
        }
        if (bitirenId != null) puanlar.put(bitirenId, puanlar.getOrDefault(bitirenId, 0) + ek);
    }

    public synchronized String pasGec(String pid, String oyuncuAd) {
        String hata = sirandaMi(pid);
        if (hata != null) return hata;
        gecmis.add(new Kayit(pid, oyuncuAd, "pas", 0));
        sonHamleOzeti = oyuncuAd + ": pas geçti";
        puansizTur++;
        if (puansizTur >= BITIS_PAS_SAYISI) bitir(null);
        else siradakiniIlerlet();
        return null;
    }

    public synchronized String harfDegistir(String pid, String harfler, String oyuncuAd) {
        String hata = sirandaMi(pid);
        if (hata != null) return hata;
        if (harfler == null || harfler.isEmpty()) return "Değiştirecek harf seçmedin.";
        if (torba.size() < harfler.length()) return "Torbada yeterli harf yok.";

        List<Character> el = eller.get(pid);
        List<Character> kopya = new ArrayList<>(el);
        List<Character> verilen = new ArrayList<>();
        for (char c : harfler.toCharArray()) {
            if (!kopya.remove((Character) c)) return "Elinde '" + buyuk(c) + "' yok.";
            verilen.add(c);
        }
        el.clear();
        el.addAll(kopya);
        tamamlaEl(pid);
        torba.addAll(verilen);
        Collections.shuffle(torba, rng);

        gecmis.add(new Kayit(pid, oyuncuAd, verilen.size() + " harf değiştirdi", 0));
        sonHamleOzeti = oyuncuAd + ": " + verilen.size() + " harf değiştirdi";
        puansizTur++;
        if (puansizTur >= BITIS_PAS_SAYISI) bitir(null);
        else siradakiniIlerlet();
        return null;
    }

    private String sirandaMi(String pid) {
        if (sira.isEmpty()) return "Oyun henüz kurulmadı.";
        if (bitti) return "Oyun bitti.";
        if (!pid.equals(siradakiOyuncu())) return "Sıra sende değil.";
        return null;
    }

    // -------------------------------------------------------- görüm / JSON

    /** Türkçe büyük harfe çevirir (i → İ, ı → I). */
    public static String buyuk(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) sb.append(buyuk(c));
        return sb.toString();
    }

    public static char buyuk(char c) {
        if (c == 'i') return 'İ';
        if (c == 'ı') return 'I';
        return Character.toUpperCase(c);
    }

    /** Oyuncuya özel görüm: tahta herkese açık, el yalnızca sahibine. */
    public synchronized Json.Obj durumObj(String pid, Map<String, String> adlar) {
        Json.Obj o = new Json.Obj();
        o.put("boyut", boyut);
        o.put("bitti", bitti);
        o.put("torba", torba.size());
        o.put("sonHamle", sonHamleOzeti);

        Json.Arr satirlar = new Json.Arr();
        Json.Arr jokerler = new Json.Arr();
        for (int r = 0; r < boyut; r++) {
            StringBuilder sb = new StringBuilder();
            StringBuilder jb = new StringBuilder();
            for (int c = 0; c < boyut; c++) {
                sb.append(tahta[r][c] == 0 ? '.' : buyuk(tahta[r][c]));
                jb.append(jokerKare[r][c] ? '1' : '0');
            }
            satirlar.add(sb.toString());
            jokerler.add(jb.toString());
        }
        o.put("tahta", satirlar);
        o.put("jokerKare", jokerler);

        Json.Arr primler = new Json.Arr();
        for (String satir : harita) primler.add(satir);
        o.put("primler", primler);

        StringBuilder el = new StringBuilder();
        List<Character> benim = eller.get(pid);
        if (benim != null) for (char c : benim) el.append(c == JOKER ? JOKER : buyuk(c));
        o.put("el", el.toString());

        Json.Arr skor = new Json.Arr();
        for (String id : sira) {
            skor.add(new Json.Obj()
                    .put("id", id)
                    .put("ad", adlar.getOrDefault(id, "?"))
                    .put("puan", puanlar.getOrDefault(id, 0))
                    .put("elAdedi", eller.containsKey(id) ? eller.get(id).size() : 0)
                    .put("sirada", id.equals(siradakiOyuncu())));
        }
        o.put("oyuncular", skor);
        o.put("siradaki", siradakiOyuncu());
        o.put("benimSiram", pid != null && pid.equals(siradakiOyuncu()));

        Json.Arr log = new Json.Arr();
        int bas = Math.max(0, gecmis.size() - 8);
        for (int i = bas; i < gecmis.size(); i++) {
            Kayit k = gecmis.get(i);
            log.add(new Json.Obj().put("ad", k.oyuncuAd).put("ne", k.aciklama).put("puan", k.puan));
        }
        o.put("gecmis", log);

        Json.Arr harfDegerleri = new Json.Arr();
        for (Map.Entry<Character, Integer> e : harfPuan.entrySet()) {
            harfDegerleri.add(new Json.Obj()
                    .put("harf", String.valueOf(e.getKey() == JOKER ? JOKER : buyuk(e.getKey())))
                    .put("puan", e.getValue()));
        }
        o.put("harfPuanlari", harfDegerleri);
        return o;
    }

    /** "7,7,k,0;7,8,e,0" biçimindeki hamleyi çözer. */
    public static List<Yerlesim> yerlesimleriCoz(String ham) {
        List<Yerlesim> out = new ArrayList<>();
        if (ham == null || ham.trim().isEmpty()) return out;
        for (String parca : ham.split(";")) {
            if (parca.trim().isEmpty()) continue;
            String[] p = parca.split(",");
            if (p.length < 3) throw new IllegalArgumentException("Hatalı hamle: " + parca);
            int r = Integer.parseInt(p[0].trim());
            int c = Integer.parseInt(p[1].trim());
            String h = p[2].trim().toLowerCase(java.util.Locale.forLanguageTag("tr"));
            boolean joker = p.length > 3 && p[3].trim().equals("1");
            if (h.isEmpty()) throw new IllegalArgumentException("Harf yok: " + parca);
            out.add(new Yerlesim(r, c, h.charAt(0), joker));
        }
        return out;
    }

    /** Hamle reddedilirse geçici taşları tahtadan kaldırır. */
    public synchronized void geriAl(List<Yerlesim> yerlesimler) {
        if (yerlesimler == null) return;
        for (Yerlesim y : yerlesimler) {
            if (y.satir >= 0 && y.satir < boyut && y.sutun >= 0 && y.sutun < boyut) {
                tahta[y.satir][y.sutun] = 0;
                jokerKare[y.satir][y.sutun] = false;
            }
        }
    }

    public synchronized List<String> siradakiListe() { return new ArrayList<>(sira); }

    // ------------------------------------------------------------ kalıcılık

    /** Oyunun tamamını JSON'a yazar (süreç ölürse kaldığı yerden sürsün diye). */
    public synchronized Json.Obj kaydet() {
        Json.Obj o = new Json.Obj();
        o.put("boyut", boyut);
        o.put("siradaki", siradaki);
        o.put("puansizTur", puansizTur);
        o.put("bitti", bitti);
        o.put("sonHamle", sonHamleOzeti);

        Json.Arr satirlar = new Json.Arr();
        Json.Arr jokerler = new Json.Arr();
        for (int r = 0; r < boyut; r++) {
            StringBuilder sb = new StringBuilder();
            StringBuilder jb = new StringBuilder();
            for (int c = 0; c < boyut; c++) {
                sb.append(tahta[r][c] == 0 ? '.' : tahta[r][c]);
                jb.append(jokerKare[r][c] ? '1' : '0');
            }
            satirlar.add(sb.toString());
            jokerler.add(jb.toString());
        }
        o.put("tahta", satirlar);
        o.put("joker", jokerler);

        StringBuilder torbaSb = new StringBuilder();
        for (char c : torba) torbaSb.append(c);
        o.put("torba", torbaSb.toString());

        Json.Arr oyuncular = new Json.Arr();
        for (String id : sira) {
            StringBuilder el = new StringBuilder();
            for (char c : eller.getOrDefault(id, new ArrayList<>())) el.append(c);
            oyuncular.add(new Json.Obj()
                    .put("id", id)
                    .put("el", el.toString())
                    .put("puan", puanlar.getOrDefault(id, 0)));
        }
        o.put("oyuncular", oyuncular);

        Json.Arr log = new Json.Arr();
        for (Kayit k : gecmis) {
            log.add(new Json.Obj().put("id", k.oyuncuId).put("ad", k.oyuncuAd)
                    .put("ne", k.aciklama).put("puan", k.puan));
        }
        o.put("gecmis", log);
        return o;
    }

    /** Kayıttan geri yükler. Bozuk kayıtta false döner; çağıran temiz başlamalı. */
    @SuppressWarnings("unchecked")
    public synchronized boolean yukle(Map<String, Object> o) {
        try {
            int b = (int) ((Number) o.get("boyut")).longValue();
            if (b != 11 && b != 15) return false;
            boyut = b;
            harita = (boyut == 11) ? HARITA_11 : HARITA_15;
            tahta = new char[boyut][boyut];
            jokerKare = new boolean[boyut][boyut];

            List<Object> satirlar = (List<Object>) o.get("tahta");
            List<Object> jokerler = (List<Object>) o.get("joker");
            if (satirlar == null || satirlar.size() != boyut) return false;
            for (int r = 0; r < boyut; r++) {
                String satir = (String) satirlar.get(r);
                String jsatir = (String) jokerler.get(r);
                for (int c = 0; c < boyut; c++) {
                    char ch = satir.charAt(c);
                    tahta[r][c] = (ch == '.') ? 0 : ch;
                    jokerKare[r][c] = jsatir.charAt(c) == '1';
                }
            }

            torba = new ArrayList<>();
            for (char c : ((String) o.get("torba")).toCharArray()) torba.add(c);

            eller.clear();
            puanlar.clear();
            sira.clear();
            for (Object item : (List<Object>) o.get("oyuncular")) {
                Map<String, Object> m = (Map<String, Object>) item;
                String id = (String) m.get("id");
                List<Character> el = new ArrayList<>();
                for (char c : ((String) m.get("el")).toCharArray()) el.add(c);
                sira.add(id);
                eller.put(id, el);
                puanlar.put(id, (int) ((Number) m.get("puan")).longValue());
            }
            if (sira.isEmpty()) return false;

            gecmis.clear();
            List<Object> log = (List<Object>) o.get("gecmis");
            if (log != null) {
                for (Object item : log) {
                    Map<String, Object> m = (Map<String, Object>) item;
                    gecmis.add(new Kayit((String) m.get("id"), (String) m.get("ad"),
                            (String) m.get("ne"), (int) ((Number) m.get("puan")).longValue()));
                }
            }

            siradaki = (int) ((Number) o.get("siradaki")).longValue();
            siradaki = Math.floorMod(siradaki, sira.size());
            puansizTur = (int) ((Number) o.get("puansizTur")).longValue();
            bitti = Boolean.TRUE.equals(o.get("bitti"));
            sonHamleOzeti = o.get("sonHamle") == null ? "" : (String) o.get("sonHamle");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Yalnızca testler için: oyuncunun elini belirler. Oyun akışında kullanılmaz. */
    synchronized void elAyarlaTestIcin(String pid, String harfler) {
        List<Character> el = eller.get(pid);
        if (el == null) return;
        el.clear();
        for (char c : harfler.toCharArray()) el.add(c);
    }

    /** Yalnızca testler için: sırayı belirli oyuncuya getirir. */
    synchronized void siraAyarlaTestIcin(String pid) {
        int i = sira.indexOf(pid);
        if (i >= 0) siradaki = i;
    }

    /** Yalnızca testler için: bir karedeki harf (yoksa 0). */
    synchronized char kareTestIcin(int r, int c) { return tahta[r][c]; }

    /** Yalnızca testler için: oyuncunun puanı. */
    synchronized int puanTestIcin(String pid) { return puanlar.getOrDefault(pid, 0); }
}
