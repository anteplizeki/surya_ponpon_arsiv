package com.anteplizeki.tabu;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.anteplizeki.tabu.core.Kesif;
import com.anteplizeki.tabu.core.TabuServer;

import java.util.List;

/**
 * Açılış ekranı: ya bu telefon oda kurar (sunucu olur) ya da ağdaki bir odaya
 * katılır. Katılan oyuncunun tarayıcı açıp adres yazmasına gerek yok; odalar
 * yerel ağda kendiliğinden bulunur.
 */
public final class MainActivity extends android.app.Activity {

    private static final int REQ_NOTIFICATIONS = 100;
    private static final int VARSAYILAN_PORT = 8080;
    /** Açılışta seçim ekranını atlayıp doğrudan oda kurmak için. */
    public static final String EKSTRA_ODA_KUR = "odaKur";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private View secimEkrani;
    private View oyunEkrani;
    private LinearLayout odaListesi;
    private TextView aramaDurum;
    private TextView status;
    private WebView web;

    private volatile boolean araniyor = false;
    private boolean sunucuyuz = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        secimEkrani = findViewById(R.id.secimEkrani);
        oyunEkrani = findViewById(R.id.oyunEkrani);
        odaListesi = findViewById(R.id.odaListesi);
        aramaDurum = findViewById(R.id.aramaDurum);
        status = findViewById(R.id.status);
        web = findViewById(R.id.web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                      // oyun localStorage kullanıyor
        s.setMediaPlaybackRequiresUserGesture(false);      // sayaç bip sesleri
        web.setWebViewClient(new WebViewClient());

        findViewById(R.id.btnSunucu).setOnClickListener(v -> odaKur());
        findViewById(R.id.btnYenile).setOnClickListener(v -> odalariAra());
        findViewById(R.id.btnElle).setOnClickListener(v -> elleBaglan());

        askNotificationPermission();

        // Uygulama zaten sunucu çalıştırıyorsa doğrudan oyuna dön.
        TabuServer mevcut = ServerService.current();
        if (mevcut != null && mevcut.isRunning()) {
            sunucuyuz = true;
            oyunaGec("http://127.0.0.1:" + mevcut.getPort() + "/",
                    "Arkadaşların bu adrese girsin:  " + mevcut.joinUrl());
        } else if (getIntent() != null && getIntent().getBooleanExtra(EKSTRA_ODA_KUR, false)) {
            // Seçim ekranını atlayıp doğrudan oda kur. Kısayollar ve otomatik
            // testler bunu kullanır.
            odaKur();
        } else {
            odalariAra();
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIFICATIONS);
        }
    }

    // ------------------------------------------------------------ oda kurma

    private void odaKur() {
        sunucuyuz = true;
        aramaDurum.setText(R.string.starting);
        startService(new Intent(this, ServerService.class));
        sunucuyuBekle(0);
    }

    /** Sunucu ayağa kalkana kadar kısa aralıklarla bakar, sonra oyunu açar. */
    private void sunucuyuBekle(final int deneme) {
        TabuServer server = ServerService.current();
        if (server != null && server.isRunning()) {
            oyunaGec("http://127.0.0.1:" + server.getPort() + "/",
                    "Arkadaşların bu adrese girsin:  " + server.joinUrl());
            return;
        }
        if (deneme > 40) {
            Toast.makeText(this, "Sunucu başlatılamadı.", Toast.LENGTH_LONG).show();
            return;
        }
        handler.postDelayed(() -> sunucuyuBekle(deneme + 1), 150);
    }

    // -------------------------------------------------------------- katılma

    private void odalariAra() {
        if (araniyor) return;
        araniyor = true;
        aramaDurum.setText(R.string.araniyor);
        odaListesi.removeAllViews();

        Thread t = new Thread(() -> {
            final List<Kesif.Oda> odalar = Kesif.ara(1500);
            handler.post(() -> {
                araniyor = false;
                odalariGoster(odalar);
            });
        }, "tabu-oda-arama");
        t.setDaemon(true);
        t.start();
    }

    private void odalariGoster(List<Kesif.Oda> odalar) {
        odaListesi.removeAllViews();
        int gosterilen = 0;
        for (final Kesif.Oda oda : odalar) {
            // Kendi telefonumuzdaki sunucu listede anlamsız durur.
            if (oda.ip.startsWith("127.")) continue;
            Button b = new Button(this);
            b.setText(oda.ad + "\n" + oda.url());
            b.setAllCaps(false);
            b.setOnClickListener(v -> odayaKatil(oda.url(), oda.ad));
            odaListesi.addView(b);
            gosterilen++;
        }
        aramaDurum.setText(gosterilen == 0 ? getString(R.string.oda_yok)
                : gosterilen + " oda bulundu. Katılmak için dokun.");
    }

    private void elleBaglan() {
        String girdi = ((EditText) findViewById(R.id.elleAdres)).getText().toString().trim();
        if (girdi.isEmpty()) {
            Toast.makeText(this, R.string.adres_hatali, Toast.LENGTH_SHORT).show();
            return;
        }
        girdi = girdi.replaceFirst("^https?://", "").replaceAll("/+$", "");
        String ip = girdi;
        int port = VARSAYILAN_PORT;
        int ikiNokta = girdi.lastIndexOf(':');
        if (ikiNokta > 0) {
            ip = girdi.substring(0, ikiNokta);
            try {
                port = Integer.parseInt(girdi.substring(ikiNokta + 1));
            } catch (NumberFormatException e) {
                Toast.makeText(this, R.string.adres_hatali, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        if (!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
            Toast.makeText(this, R.string.adres_hatali, Toast.LENGTH_SHORT).show();
            return;
        }
        odayaKatil("http://" + ip + ":" + port + "/", ip);
    }

    private void odayaKatil(String url, String ad) {
        sunucuyuz = false;
        oyunaGec(url, "Bağlı: " + ad);
    }

    // ---------------------------------------------------------------- oyun

    private void oyunaGec(String url, String durumMetni) {
        status.setText(durumMetni);
        secimEkrani.setVisibility(View.GONE);
        oyunEkrani.setVisibility(View.VISIBLE);
        web.loadUrl(url);
    }

    private void secimeDon() {
        web.loadUrl("about:blank");
        oyunEkrani.setVisibility(View.GONE);
        secimEkrani.setVisibility(View.VISIBLE);
        odalariAra();
    }

    @Override
    public void onBackPressed() {
        if (oyunEkrani.getVisibility() == View.VISIBLE) {
            if (web.canGoBack()) {
                web.goBack();
            } else if (!sunucuyuz) {
                secimeDon();            // katılan oyuncu oda listesine dönebilir
            } else {
                super.onBackPressed();  // sunucu arka planda çalışmaya devam eder
            }
            return;
        }
        super.onBackPressed();
    }
}
