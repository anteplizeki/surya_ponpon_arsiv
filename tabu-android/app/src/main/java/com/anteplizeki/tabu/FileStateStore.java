package com.anteplizeki.tabu;

import android.util.Log;

import com.anteplizeki.tabu.core.StateStore;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Oyun durumunu uygulamanın özel klasöründeki bir dosyada tutar. */
final class FileStateStore implements StateStore {

    private static final String TAG = "TabuServer";

    private final File file;

    FileStateStore(File file) {
        this.file = file;
    }

    @Override
    public void save(String json) {
        try {
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8));
            // Yarim yazilmis dosya kalmasin diye once gecici dosyaya yazip tasiyoruz.
            if (!tmp.renameTo(file)) {
                Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Durum kaydedilemedi", e);
        }
    }

    @Override
    public String load() {
        try {
            if (!file.isFile()) return null;
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Durum okunamadi", e);
            return null;
        }
    }
}
