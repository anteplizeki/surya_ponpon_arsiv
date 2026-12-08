package com.anteplizeki.tabu.core;

import java.nio.charset.StandardCharsets;

/**
 * Türkçe sözlük. Kelimeler bayt sırasına göre sıralı, satır satır tutulur;
 * arama ikili aramayla yapılır.
 *
 * Neden böyle: 246 bin kelimeyi HashSet olarak tutmak telefonda onlarca MB
 * yer kaplardı. Burada ham bayt dizisi (~2.9 MB) ve satır başlangıçlarından
 * oluşan bir dizin (~1 MB) dışında bellek harcanmıyor, arama yine mikrosaniye.
 *
 * Sıralama `LC_ALL=C sort` ile yapıldığı için karşılaştırma da işaretsiz bayt
 * karşılaştırmasıdır; ikisi birebir aynı sırayı kullanmak zorunda.
 */
public final class Sozluk {

    private final byte[] veri;
    private final int[] satirBasi;
    private final int sayi;

    public Sozluk(byte[] veri) {
        this.veri = veri;

        int satir = 0;
        for (int i = 0; i < veri.length; i++) if (veri[i] == '\n') satir++;
        if (veri.length > 0 && veri[veri.length - 1] != '\n') satir++;

        this.satirBasi = new int[satir + 1];
        int n = 0;
        satirBasi[n++] = 0;
        for (int i = 0; i < veri.length; i++) {
            if (veri[i] == '\n' && i + 1 < veri.length) satirBasi[n++] = i + 1;
        }
        satirBasi[n] = veri.length;     // bitiş işareti
        this.sayi = n;
    }

    public int kelimeSayisi() {
        return sayi;
    }

    /** Kelime sözlükte var mı? Küçük harfli Türkçe bekler. */
    public boolean icerir(String kelime) {
        if (kelime == null || kelime.isEmpty()) return false;
        byte[] aranan = kelime.getBytes(StandardCharsets.UTF_8);

        int alt = 0;
        int ust = sayi - 1;
        while (alt <= ust) {
            int orta = (alt + ust) >>> 1;
            int c = karsilastir(orta, aranan);
            if (c == 0) return true;
            if (c < 0) alt = orta + 1;
            else ust = orta - 1;
        }
        return false;
    }

    /** satirBasi[i] satırındaki kelimeyi aranan ile karşılaştırır. */
    private int karsilastir(int satir, byte[] aranan) {
        int bas = satirBasi[satir];
        int son = satirBasi[satir + 1];
        if (son > bas && veri[son - 1] == '\n') son--;          // satır sonunu at

        int uzunluk = son - bas;
        int ortak = Math.min(uzunluk, aranan.length);
        for (int i = 0; i < ortak; i++) {
            int a = veri[bas + i] & 0xFF;                        // işaretsiz karşılaştır
            int b = aranan[i] & 0xFF;
            if (a != b) return a - b;
        }
        return uzunluk - aranan.length;
    }
}
