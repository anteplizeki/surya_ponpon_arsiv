package com.anteplizeki.tabu.core;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Yerel ağda oda bulma. Sunucu olan telefon kendini duyurur, uygulamayı kuran
 * diğer telefonlar adres yazmadan odayı bulur.
 *
 * Basit UDP: istemci ağa "oda var mı?" diye yayın yapar, sunucu kendi adını ve
 * HTTP portunu geri yollar. mDNS yerine bunu seçtik çünkü dış bağımlılık
 * istemiyoruz ve bazı telefonlarda mDNS güvenilmez çalışıyor.
 *
 * Bazı yönlendiriciler (özellikle misafir ağları) yayın paketlerini engeller;
 * o yüzden uygulamada elle adres girme seçeneği de bulunmalı.
 */
public final class Kesif {

    /** Keşif için ayrı bir UDP portu; oyunun HTTP portundan bağımsız. */
    public static final int PORT = 8099;

    private static final String SORU = "TABU-KESIF-1";
    private static final String CEVAP = "TABU-ODA-1";
    private static final int PAKET = 512;

    private Kesif() {}

    /** Ağda bulunan bir oda. */
    public static final class Oda {
        public final String ad;
        public final String ip;
        public final int port;

        public Oda(String ad, String ip, int port) {
            this.ad = ad;
            this.ip = ip;
            this.port = port;
        }

        public String url() {
            return "http://" + ip + ":" + port;
        }

        @Override public String toString() {
            return ad + " (" + url() + ")";
        }
    }

    // ------------------------------------------------------------- sunucu

    /** Sunucu tarafı: gelen soruları yanıtlar. */
    public static final class Yayinci {
        private final Supplier<String> adSaglayici;
        private final int httpPort;
        private DatagramSocket soket;
        private Thread thread;
        private volatile boolean calisiyor = false;

        public Yayinci(Supplier<String> adSaglayici, int httpPort) {
            this.adSaglayici = adSaglayici;
            this.httpPort = httpPort;
        }

        public void basla() throws IOException {
            if (calisiyor) return;
            soket = new DatagramSocket(null);
            soket.setReuseAddress(true);
            soket.bind(new java.net.InetSocketAddress(PORT));
            calisiyor = true;

            thread = new Thread(() -> {
                byte[] tampon = new byte[PAKET];
                while (calisiyor) {
                    try {
                        DatagramPacket gelen = new DatagramPacket(tampon, tampon.length);
                        soket.receive(gelen);
                        String metin = new String(gelen.getData(), gelen.getOffset(),
                                gelen.getLength(), StandardCharsets.UTF_8).trim();
                        if (!metin.startsWith(SORU)) continue;

                        String ad = adSaglayici == null ? "Tabu odası" : adSaglayici.get();
                        if (ad == null || ad.isEmpty()) ad = "Tabu odası";
                        ad = ad.replace('|', ' ');
                        byte[] cevap = (CEVAP + "|" + ad + "|" + httpPort).getBytes(StandardCharsets.UTF_8);
                        soket.send(new DatagramPacket(cevap, cevap.length,
                                gelen.getAddress(), gelen.getPort()));
                    } catch (IOException e) {
                        if (!calisiyor) return;      // kapanırken normal
                    }
                }
            }, "tabu-kesif");
            thread.setDaemon(true);
            thread.start();
        }

        public void dur() {
            calisiyor = false;
            if (soket != null) soket.close();
        }

        public boolean calisiyorMu() { return calisiyor; }
    }

    // ------------------------------------------------------------ istemci

    /**
     * Ağa sorar ve gelen cevapları toplar.
     *
     * @param msBekle cevaplar için beklenecek süre
     * @return bulunan odalar (aynı adres bir kez)
     */
    public static List<Oda> ara(int msBekle) {
        Map<String, Oda> bulunan = new LinkedHashMap<>();
        DatagramSocket soket = null;
        try {
            soket = new DatagramSocket();
            soket.setBroadcast(true);
            soket.setSoTimeout(200);

            byte[] soru = SORU.getBytes(StandardCharsets.UTF_8);
            for (InetAddress hedef : yayinAdresleri()) {
                try {
                    soket.send(new DatagramPacket(soru, soru.length, hedef, PORT));
                } catch (IOException ignored) {
                    // bir arayüz kapalı olabilir, diğerleri denenmeye devam
                }
            }

            long bitis = System.currentTimeMillis() + msBekle;
            byte[] tampon = new byte[PAKET];
            while (System.currentTimeMillis() < bitis) {
                try {
                    DatagramPacket cevap = new DatagramPacket(tampon, tampon.length);
                    soket.receive(cevap);
                    String metin = new String(cevap.getData(), cevap.getOffset(),
                            cevap.getLength(), StandardCharsets.UTF_8).trim();
                    if (!metin.startsWith(CEVAP)) continue;
                    String[] p = metin.split("\\|", 3);
                    if (p.length < 3) continue;
                    int port;
                    try {
                        port = Integer.parseInt(p[2].trim());
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    String ip = cevap.getAddress().getHostAddress();
                    bulunan.put(ip + ":" + port, new Oda(p[1], ip, port));
                } catch (SocketTimeoutException e) {
                    // süre dolana kadar dinlemeye devam
                } catch (IOException e) {
                    break;
                }
            }
        } catch (IOException ignored) {
            // ağ yoksa boş liste döner
        } finally {
            if (soket != null) soket.close();
        }
        return new ArrayList<>(bulunan.values());
    }

    /** Soru gönderilecek yayın adresleri: her arayüzün kendi yayını + genel yayın. */
    private static List<InetAddress> yayinAdresleri() {
        List<InetAddress> out = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp()) continue;
                for (InterfaceAddress ia : nic.getInterfaceAddresses()) {
                    InetAddress yayin = ia.getBroadcast();
                    if (yayin != null) out.add(yayin);
                }
            }
            out.add(InetAddress.getByName("255.255.255.255"));
            out.add(InetAddress.getByName("127.0.0.1"));   // aynı cihazdaki sunucu (test)
        } catch (IOException ignored) {
            // en azından genel yayını deneyelim
        }
        return out;
    }
}
