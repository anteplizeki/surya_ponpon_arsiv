package com.anteplizeki.tabu;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import com.anteplizeki.tabu.core.Kesif;
import com.anteplizeki.tabu.core.TabuServer;

import java.io.IOException;

/**
 * Oyun sunucusunu ön planda çalıştırır: ekran kapansa da, uygulama arkaya
 * atılsa da arkadaşların bağlantısı kopmaz.
 */
public final class ServerService extends Service {

    private static final String TAG = "TabuServer";
    private static final String CHANNEL_ID = "tabu_server";
    private static final int NOTIFICATION_ID = 1;
    private static final int[] PORTS = { 8080, 8081, 8082, 3000 };

    public static final String ACTION_STOP = "com.anteplizeki.tabu.STOP";

    private static volatile TabuServer server;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private WifiManager.MulticastLock multicastLock;
    private Kesif.Yayinci duyuru;

    /** Çalışan sunucu, yoksa null. */
    public static TabuServer current() {
        return server;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (server == null) {
            try {
                server = startServer();
            } catch (Exception e) {
                Log.e(TAG, "Sunucu başlatılamadı", e);
                stopSelf();
                return START_NOT_STICKY;
            }
            acquireLocks();
            duyuruyuBaslat();
        }

        try {
            startForeground(NOTIFICATION_ID, buildNotification(server.joinUrl()));
            Log.i(TAG, "On plan servisi calisiyor");
        } catch (Exception e) {
            Log.e(TAG, "startForeground basarisiz", e);
        }
        return START_STICKY;
    }

    private TabuServer startServer() throws IOException {
        String words = AndroidAssets.readText(getAssets(), "words.json");
        AndroidAssets assets = new AndroidAssets(getAssets());
        // Android bellek sikistiginda on plandaki servisi bile oldurebiliyor;
        // durum diske yazildigi icin servis geri geldiginde oyun kaldigi yerden surer.
        FileStateStore store = new FileStateStore(new java.io.File(getFilesDir(), "oyun-durumu.json"));
        IOException last = null;
        for (int port : PORTS) {
            TabuServer candidate = new TabuServer(port, assets, words, store);
            try {
                candidate.start();
                Log.i(TAG, "Sunucu " + candidate.joinUrl() + " adresinde açıldı");
                return candidate;
            } catch (IOException e) {
                last = e;   // port dolu, sıradakini dene
            }
        }
        throw last != null ? last : new IOException("Uygun port bulunamadı");
    }

    /**
     * Odayı yerel ağa duyurur: uygulamayı kuran diğer telefonlar adres
     * yazmadan bulabilsin diye.
     */
    private void duyuruyuBaslat() {
        try {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            // Yayın paketlerini alabilmek için gerekli; olmadan bazı telefonlar
            // güç tasarrufunda gelen soruları hiç görmez.
            multicastLock = wifi.createMulticastLock("tabu:kesif");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();

            final TabuServer s = server;
            duyuru = new Kesif.Yayinci(s::odaAdi, s.getPort());
            duyuru.basla();
            Log.i(TAG, "Oda ağa duyuruluyor");
        } catch (Exception e) {
            Log.w(TAG, "Oda duyurulamadi (elle adres girilerek baglanilabilir)", e);
        }
    }

    private void acquireLocks() {
        try {
            PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tabu:server");
            wakeLock.acquire();

            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tabu:wifi");
            wifiLock.acquire();
        } catch (Exception e) {
            Log.w(TAG, "Kilitler alınamadı", e);
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
            if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        } catch (Exception ignored) { }
        wakeLock = null;
        wifiLock = null;
        multicastLock = null;
    }

    private Notification buildNotification(String url) {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Tabu sunucusu", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Oyun sunucusu çalışırken görünür");
            manager.createNotificationChannel(channel);
        }

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);

        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ServerService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return b.setContentTitle("Tabu sunucusu çalışıyor")
                .setContentText("Arkadaşların: " + url)
                .setStyle(new Notification.BigTextStyle()
                        .bigText("Arkadaşların aynı WiFi'den şu adrese girsin:\n" + url))
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        null, "Durdur", stop).build())
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        if (duyuru != null) {
            duyuru.dur();
            duyuru = null;
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        releaseLocks();
        super.onDestroy();
    }
}
