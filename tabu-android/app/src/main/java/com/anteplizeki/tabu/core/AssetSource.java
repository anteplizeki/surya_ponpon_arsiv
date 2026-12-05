package com.anteplizeki.tabu.core;

import java.io.IOException;

/**
 * Statik dosyaların nereden okunacağı. Android'de APK içindeki assets/,
 * masaüstü testinde diskteki public/ klasörü.
 */
public interface AssetSource {
    /** Dosyanın baytları; dosya yoksa null. */
    byte[] read(String path) throws IOException;
}
