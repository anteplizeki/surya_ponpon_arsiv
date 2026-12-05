package com.anteplizeki.tabu;

import android.content.res.AssetManager;

import com.anteplizeki.tabu.core.AssetSource;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

/** Statik dosyaları APK içindeki assets/ klasöründen okur. */
final class AndroidAssets implements AssetSource {

    private final AssetManager manager;

    AndroidAssets(AssetManager manager) {
        this.manager = manager;
    }

    @Override
    public byte[] read(String path) throws IOException {
        try (InputStream in = manager.open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    static String readText(AssetManager manager, String path) throws IOException {
        try (InputStream in = manager.open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
