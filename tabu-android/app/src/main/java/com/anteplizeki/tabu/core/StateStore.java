package com.anteplizeki.tabu.core;

/**
 * Oyun durumunun saklandığı yer. Android'de uygulamanın özel klasöründeki bir
 * dosya, masaüstü testinde geçici bir dosya.
 *
 * Buna ihtiyacımız var çünkü Android, bellek sıkıştığında ön planda çalışan bir
 * servisi bile öldürebiliyor (bazı üreticilerin pil yöneticileri daha da
 * saldırgan). Servis START_STICKY ile geri geliyor; durum saklanmazsa oyun
 * ortasında skorlar sıfırlanırdı.
 */
public interface StateStore {
    /** Durumu kalıcı hale getirir. Hata olursa sessizce yutulmalı: oyun sürmeli. */
    void save(String json);

    /** Saklanan durum; yoksa null. */
    String load();
}
