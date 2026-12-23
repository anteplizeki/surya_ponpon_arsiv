package com.anteplizeki.tabu.core;

import java.util.List;

/** Yerel agda oda bulma testi. */
public final class KesifTest {

    private static int fails = 0;

    private static void check(boolean c, String m) {
        System.out.println((c ? "  \u001b[32m✓\u001b[0m " : "  \u001b[31m✗ FAIL\u001b[0m ") + m);
        if (!c) fails++;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("\n\u001b[1m[Oda duyurulmuyorken]\u001b[0m");
        List<Kesif.Oda> bos = Kesif.ara(600);
        check(bos.isEmpty(), "hic oda bulunmadi (gelen: " + bos + ")");

        System.out.println("\n\u001b[1m[Oda duyuruluyorken]\u001b[0m");
        final String[] ad = { "Tugrul'un odasi" };
        Kesif.Yayinci y = new Kesif.Yayinci(() -> ad[0], 8080);
        y.basla();
        check(y.calisiyorMu(), "duyuru basladi");

        List<Kesif.Oda> odalar = Kesif.ara(1200);
        check(!odalar.isEmpty(), "oda bulundu: " + odalar);
        if (!odalar.isEmpty()) {
            Kesif.Oda o = odalar.get(0);
            check(o.ad.equals("Tugrul'un odasi"), "oda adi dogru: " + o.ad);
            check(o.port == 8080, "HTTP portu dogru: " + o.port);
            check(o.url().startsWith("http://"), "baglanti adresi uretildi: " + o.url());
        }

        System.out.println("\n\u001b[1m[Oda adi degisince]\u001b[0m");
        ad[0] = "Betul'un odasi";
        List<Kesif.Oda> yeni = Kesif.ara(1200);
        check(!yeni.isEmpty() && yeni.get(0).ad.equals("Betul'un odasi"),
                "guncel ad duyuruluyor: " + (yeni.isEmpty() ? "yok" : yeni.get(0).ad));

        System.out.println("\n\u001b[1m[Duyuru durunca]\u001b[0m");
        y.dur();
        Thread.sleep(300);
        List<Kesif.Oda> sonra = Kesif.ara(600);
        check(sonra.isEmpty(), "oda artik gorunmuyor (gelen: " + sonra + ")");

        System.out.println(fails == 0
                ? "\n\u001b[32m✅ KESIF TAMAM\u001b[0m\n"
                : "\n\u001b[31m❌ " + fails + " hata\u001b[0m\n");
        System.exit(fails == 0 ? 0 : 1);
    }
}
