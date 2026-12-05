package com.anteplizeki.tabu;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import com.anteplizeki.tabu.core.TabuServer;

/**
 * Tek ekran: sunucuyu başlatır ve kendi tarayıcısında oyunu açar.
 * Telefonun sahibi de oyuna normal bir oyuncu olarak katılır.
 */
public final class MainActivity extends android.app.Activity {

    private static final int REQ_NOTIFICATIONS = 100;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private TextView status;
    private boolean loaded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        status = findViewById(R.id.status);
        web = findViewById(R.id.web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                      // oyun localStorage kullanıyor
        s.setMediaPlaybackRequiresUserGesture(false);      // sayaç bip sesleri
        web.setWebViewClient(new WebViewClient());

        askNotificationPermission();
        startService(new Intent(this, ServerService.class));
        waitForServer(0);
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIFICATIONS);
        }
    }

    /** Sunucu ayağa kalkana kadar kısa aralıklarla bakar, sonra sayfayı yükler. */
    private void waitForServer(final int tries) {
        if (loaded) return;
        TabuServer server = ServerService.current();
        if (server != null && server.isRunning()) {
            loaded = true;
            status.setText("Arkadaşların bu adrese girsin:  " + server.joinUrl());
            web.loadUrl("http://127.0.0.1:" + server.getPort() + "/");
            return;
        }
        if (tries > 40) {
            status.setText("Sunucu başlatılamadı. Uygulamayı kapatıp tekrar aç.");
            return;
        }
        handler.postDelayed(() -> waitForServer(tries + 1), 150);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
        // Sunucu arka planda çalışmaya devam eder; bildirimden durdurulur.
    }
}
