package com.anteplizeki.tabu.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Kelime oyunu motorunun kural ve puanlama testleri.
 * Bagimsiz calisir: java -cp ... KelimeOyunuTest <depo-koku>
 */
public final class KelimeOyunuTest {

    private static int fails = 0;

    private static void check(boolean c, String m) {
        System.out.println((c ? "  \u001b[32m✓\u001b[0m " : "  \u001b[31m✗ FAIL\u001b[0m ") + m);
        if (!c) fails++;
    }

    private static List<KelimeOyunu.Yerlesim> yerlesim(String ham) {
        return KelimeOyunu.yerlesimleriCoz(ham);
    }

    public static void main(String[] args) throws Exception {
        String kok = args.length > 0 ? args[0] : ".";
        Sozluk sozluk = new Sozluk(Files.readAllBytes(Paths.get(kok, "kelime/sozluk.txt")));
        String harfler = new String(Files.readAllBytes(Paths.get(kok, "kelime/harfler.json")), "UTF-8");

        Map<String, String> adlar = new LinkedHashMap<>();
        adlar.put("p1", "Ali");
        adlar.put("p2", "Betul");

        System.out.println("\n\u001b[1m[Kurulum]\u001b[0m");
        KelimeOyunu o = new KelimeOyunu(harfler, sozluk, new Random(42));
        check(o.tasSayisi() == 100, "torbada 100 tas var");
        o.basla(Arrays.asList("p1", "p2"), 15);
        check(o.basladiMi(), "oyun kuruldu");
        check("p1".equals(o.siradakiOyuncu()), "sira ilk oyuncuda");
        String d = o.durumObj("p1", adlar).toString();
        check(d.contains("\"torba\":86"), "7+7 dagitildi, torbada 86 kaldi");

        System.out.println("\n\u001b[1m[Ilk hamle kurallari]\u001b[0m");
        o.elAyarlaTestIcin("p1", "kedimm");
        String e = o.hamleYap("p1", yerlesim("0,0,k,0;0,1,e,0;0,2,d,0;0,3,i,0"), "Ali", true);
        check(e != null && e.contains("ortadaki"), "merkezden gecmeyen ilk hamle reddedildi: " + e);
        check(o.kareTestIcin(0, 0) == 0, "reddedilen hamle tahtada iz birakmadi");

        e = o.hamleYap("p2", yerlesim("7,7,k,0"), "Betul", true);
        check(e != null && e.contains("S\u0131ra"), "sirasi olmayan oynayamadi: " + e);

        System.out.println("\n\u001b[1m[Gecerli ilk hamle ve puanlama]\u001b[0m");
        e = o.hamleYap("p1", yerlesim("7,7,k,0;7,8,e,0;7,9,d,0;7,10,i,0"), "Ali", true);
        check(e == null, "KEDİ oynandi" + (e != null ? " — " + e : ""));
        // k1+e1+d3+i1 = 6, merkez kare kelimeyi ikiye katlar -> 12
        check(o.puanTestIcin("p1") == 12, "puan 12 (6 x2 merkez), gelen: " + o.puanTestIcin("p1"));
        check("p2".equals(o.siradakiOyuncu()), "sira digerine gecti");

        System.out.println("\n\u001b[1m[Sozluk kontrolu ve geri alma]\u001b[0m");
        o.elAyarlaTestIcin("p2", "zzxqqwj");
        e = o.hamleYap("p2", yerlesim("8,7,z,0;8,8,z,0"), "Betul", true);
        check(e != null && e.contains("sözlükte yok"), "uydurma kelime reddedildi: " + e);
        check(o.kareTestIcin(8, 7) == 0 && o.kareTestIcin(8, 8) == 0,
                "reddedilen kelimenin taslari tahtadan kalkti");

        System.out.println("\n\u001b[1m[Baglanti, bosluk, el kontrolu]\u001b[0m");
        o.elAyarlaTestIcin("p2", "atelmok");
        e = o.hamleYap("p2", yerlesim("0,0,a,0;0,1,t,0"), "Betul", true);
        check(e != null && e.contains("değmeli"), "tahtaya degmeyen hamle reddedildi: " + e);
        e = o.hamleYap("p2", yerlesim("9,7,a,0;9,9,t,0"), "Betul", true);
        check(e != null, "arada bosluk olan hamle reddedildi: " + e);
        e = o.hamleYap("p2", yerlesim("9,5,a,0;10,6,t,0"), "Betul", true);
        check(e != null && e.contains("tek bir sat\u0131r"), "capraz hamle reddedildi: " + e);
        e = o.hamleYap("p2", yerlesim("6,7,z,0"), "Betul", true);
        check(e != null && e.contains("Elinde"), "elinde olmayan harf reddedildi: " + e);
        e = o.hamleYap("p2", yerlesim("7,7,a,0"), "Betul", true);
        check(e != null && e.contains("dolu"), "dolu kareye konamadi: " + e);

        System.out.println("\n\u001b[1m[Capraz kelime]\u001b[0m");
        // (6,7)'ye 'a' koyunca dikeyde a+k = AK olusur. Prim yok: 1+1 = 2
        int once = o.puanTestIcin("p2");
        e = o.hamleYap("p2", yerlesim("6,7,a,0"), "Betul", true);
        check(e == null, "tek harfle dikey AK olusturuldu" + (e != null ? " — " + e : ""));
        check(o.puanTestIcin("p2") - once == 2,
                "capraz kelime puanlandi: " + (o.puanTestIcin("p2") - once));

        System.out.println("\n\u001b[1m[Joker ve 7 harf bonusu]\u001b[0m");
        KelimeOyunu o2 = new KelimeOyunu(harfler, sozluk, new Random(7));
        o2.basla(Arrays.asList("p1", "p2"), 15);
        o2.elAyarlaTestIcin("p1", "şemsiye");
        e = o2.hamleYap("p1", yerlesim("7,4,ş,0;7,5,e,0;7,6,m,0;7,7,s,0;7,8,i,0;7,9,y,0;7,10,e,0"), "Ali", true);
        check(e == null, "ŞEMSİYE oynandi" + (e != null ? " — " + e : ""));
        // s4+e1+m2+s2+i1+y3+e1 = 14, merkez x2 = 28, +50 bonus = 78
        check(o2.puanTestIcin("p1") == 78, "7 harf bonusu dahil 78 puan, gelen: " + o2.puanTestIcin("p1"));

        KelimeOyunu o3 = new KelimeOyunu(harfler, sozluk, new Random(9));
        o3.basla(Arrays.asList("p1", "p2"), 15);
        o3.elAyarlaTestIcin("p1", "k*dixyz");
        e = o3.hamleYap("p1", yerlesim("7,7,k,0;7,8,e,1;7,9,d,0;7,10,i,0"), "Ali", true);
        check(e == null, "joker ile KEDİ oynandi" + (e != null ? " — " + e : ""));
        // joker 0 puan: k1 + 0 + d3 + i1 = 5, x2 = 10
        check(o3.puanTestIcin("p1") == 10, "joker 0 puan sayildi (10), gelen: " + o3.puanTestIcin("p1"));

        System.out.println("\n\u001b[1m[Pas, harf degisimi, gizlilik]\u001b[0m");
        KelimeOyunu o4 = new KelimeOyunu(harfler, sozluk, new Random(11));
        o4.basla(Arrays.asList("p1", "p2"), 15);
        check(o4.pasGec("p1", "Ali") == null, "pas gecildi");
        check("p2".equals(o4.siradakiOyuncu()), "pas sonrasi sira gecti");
        o4.elAyarlaTestIcin("p2", "abcdefg");
        check(o4.harfDegistir("p2", "abc", "Betul") == null, "harf degistirildi");
        check("p1".equals(o4.siradakiOyuncu()), "degisim sonrasi sira gecti");
        check(o4.harfDegistir("p1", "zzzzz", "Ali") != null, "elde olmayan harf degistirilemedi");

        o4.elAyarlaTestIcin("p1", "gizlice");
        String p1gorum = o4.durumObj("p1", adlar).toString();
        String p2gorum = o4.durumObj("p2", adlar).toString();
        check(p1gorum.contains("GİZLİCE"), "oyuncu kendi harflerini goruyor");
        check(!p2gorum.contains("GİZLİCE"), "RAKIP harfleri GOREMIYOR");

        System.out.println("\n\u001b[1m[11x11 hizli mod]\u001b[0m");
        KelimeOyunu o5 = new KelimeOyunu(harfler, sozluk, new Random(3));
        o5.basla(Arrays.asList("p1", "p2"), 11);
        o5.elAyarlaTestIcin("p1", "kedixyz");
        e = o5.hamleYap("p1", yerlesim("5,5,k,0;5,6,e,0;5,7,d,0;5,8,i,0"), "Ali", true);
        check(e == null, "11x11 tahtada merkezden oynandi" + (e != null ? " — " + e : ""));
        check(o5.durumObj("p1", adlar).toString().contains("\"boyut\":11"), "boyut 11 bildiriliyor");

        System.out.println(fails == 0
                ? "\n\u001b[32m✅ KELIME OYUNU MOTORU TAMAM\u001b[0m\n"
                : "\n\u001b[31m❌ " + fails + " hata\u001b[0m\n");
        System.exit(fails == 0 ? 0 : 1);
    }
}
