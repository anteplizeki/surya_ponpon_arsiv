package com.anteplizeki.tabu.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tabu'nun HTTP + SSE sunucusu. Saf Java: Android'de de masaüstünde de aynı sınıf çalışır.
 * API, Node sürümündeki server.js ile birebir aynı:
 *   GET  /api/stream?pid=&name=   -> text/event-stream, oyuncuya özel durum
 *   POST /api/action              -> form-encoded (pid, type, ...), JSON cevap
 *   diğer yollar                  -> AssetSource'tan statik dosya
 */
public final class TabuServer {

    private static final int MAX_BODY = 100_000;

    /** Açık bir SSE bağlantısı. */
    private static final class SseClient {
        final String pid;
        final Socket socket;
        final OutputStream out;
        SseClient(String pid, Socket socket, OutputStream out) {
            this.pid = pid;
            this.socket = socket;
            this.out = out;
        }
        /** Tek yazar olsun diye senkronize; yazamazsa istisna fırlatır. */
        synchronized void send(String text) throws IOException {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
        void close() {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private final int port;
    private final AssetSource assets;
    private final GameEngine engine;
    private final List<SseClient> clients = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService ticker =
            Executors.newSingleThreadScheduledExecutor(daemon("tabu-tick"));
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running = false;

    public TabuServer(int port, AssetSource assets, String wordsJson) {
        this(port, assets, wordsJson, null);
    }

    /**
     * @param store oyun durumunun saklanacagi yer; null ise durum saklanmaz
     *              (surec olurse oyun bastan baslar)
     */
    public TabuServer(int port, AssetSource assets, String wordsJson, StateStore store) {
        this.port = port;
        this.assets = assets;
        this.engine = new GameEngine(GameEngine.parseDeck(wordsJson), store, kelimeKur(assets));
    }

    /**
     * Kelime oyununu kurar. Sözlük veya harf dosyası yoksa null döner ve oyun
     * lobide seçenek olarak çıkmaz; Tabu her hâlükârda çalışır.
     */
    private static KelimeOyunu kelimeKur(AssetSource assets) {
        try {
            byte[] sozlukVerisi = assets.read("sozluk.txt");
            byte[] harfVerisi = assets.read("harfler.json");
            if (sozlukVerisi == null || harfVerisi == null) {
                System.out.println("[tabu] kelime oyunu yok: sozluk="
                        + (sozlukVerisi == null ? "bulunamadi" : sozlukVerisi.length + " bayt")
                        + " harfler=" + (harfVerisi == null ? "bulunamadi" : "tamam"));
                return null;
            }
            Sozluk sozluk = new Sozluk(sozlukVerisi);
            KelimeOyunu oyun = new KelimeOyunu(
                    new String(harfVerisi, StandardCharsets.UTF_8), sozluk, new java.util.Random());
            System.out.println("[tabu] kelime oyunu hazir: " + sozluk.kelimeSayisi()
                    + " kelime, " + oyun.tasSayisi() + " tas");
            return oyun;
        } catch (Throwable e) {
            // Kelime oyunu olmadan da sunucu ayakta kalmali; sebebi loga yaz.
            System.out.println("[tabu] kelime oyunu yuklenemedi: " + e);
            return null;
        }
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    public int getPort() { return port; }

    public int deckSize() { return engine.deckSize(); }

    public boolean isRunning() { return running; }

    // ----------------------------------------------------------- yaşam döngüsü

    public void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress("0.0.0.0", port));
        running = true;

        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    Thread worker = new Thread(() -> handle(socket), "tabu-conn");
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException e) {
                    if (running) continue;   // kapanırken accept hata verir, normal
                }
            }
        }, "tabu-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();

        // El suresinin dolmasini tek seferlik bir zamanlayiciya birakmiyoruz:
        // telefon bir an isi kisarsa o gorev gecikebilir ve el hic bitmeyebilir.
        // Bunun yerine sik araliklarla kontrol ediyoruz; gecikme olsa bile
        // islem isler islemez el kapanir.
        ticker.scheduleWithFixedDelay(() -> {
            try {
                if (engine.settle()) broadcast();
            } catch (RuntimeException ignored) { }
        }, 250, 250, TimeUnit.MILLISECONDS);

        // Araya giren vekillerin baglantiyi kesmemesi icin canlilik sinyali.
        ticker.scheduleWithFixedDelay(() -> {
            for (SseClient c : clients) {
                try {
                    c.send(": ping\n\n");
                } catch (IOException e) {
                    drop(c);
                }
            }
        }, 20, 20, TimeUnit.SECONDS);
    }

    public void stop() {
        running = false;
        for (SseClient c : clients) c.close();
        clients.clear();
        ticker.shutdownNow();
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) { }
    }

    // -------------------------------------------------------------- yayın

    private void drop(SseClient c) {
        clients.remove(c);
        c.close();
    }

    /** Her bağlı oyuncuya kendi görümünü gönderir. */
    public void broadcast() {
        String joinUrl = joinUrl();
        for (SseClient c : clients) {
            try {
                c.send("data: " + engine.viewJson(c.pid, joinUrl) + "\n\n");
            } catch (IOException e) {
                drop(c);
            }
        }
    }

    /** Yerel ağ adresi; arkadaşların tarayıcıya yazacağı adres. */
    /** Ağda duyurulacak oda adı: kurucunun adı, yoksa genel bir ad. */
    public String odaAdi() {
        String ad = engine.hostAdi();
        return (ad == null || ad.isEmpty()) ? "Tabu odası" : ad + "'in odası";
    }

    public String joinUrl() {
        String ip = localAddress();
        return "http://" + (ip != null ? ip : "localhost") + ":" + port;
    }

    public static String localAddress() {
        try {
            List<NetworkInterface> nics = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface nic : nics) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nic.getInetAddresses())) {
                    if (addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    if (ip != null && ip.indexOf(':') < 0) return ip;   // sadece IPv4
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    // ------------------------------------------------------------- istekler

    private void handle(Socket socket) {
        String pid = null;
        SseClient sse = null;
        try {
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(),
                                line.substring(colon + 1).trim());
                }
            }

            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }

            if (path.equals("/api/stream")) {
                Map<String, String> params = parseForm(query);
                GameEngine.Player me = engine.ensurePlayer(params.get("pid"), params.get("name"));
                pid = me.id;

                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/event-stream; charset=utf-8\r\n"
                        + "Cache-Control: no-cache, no-transform\r\n"
                        + "Connection: keep-alive\r\n"
                        + "X-Accel-Buffering: no\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();

                sse = new SseClient(pid, socket, out);
                // Aynı oyuncunun eski sekmesi varsa kapat.
                for (SseClient old : clients) if (old.pid.equals(pid)) drop(old);
                clients.add(sse);

                sse.send("event: hello\ndata: {\"id\":" + Json.str(pid) + "}\n\n");
                broadcast();

                // İstemci kapanana kadar burada bekle (okuma -1 dönünce kopmuştur).
                while (in.read() != -1) { /* istemci veri göndermiyor */ }
                return;
            }

            if (path.equals("/api/action") && method.equals("POST")) {
                int length = 0;
                try {
                    length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
                } catch (NumberFormatException ignored) { }
                if (length < 0 || length > MAX_BODY) { respond(out, 413, "text/plain; charset=utf-8", "Çok büyük".getBytes(StandardCharsets.UTF_8)); return; }
                byte[] body = new byte[length];
                int read = 0;
                while (read < length) {
                    int n = in.read(body, read, length - read);
                    if (n < 0) break;
                    read += n;
                }
                Map<String, String> form = parseForm(new String(body, 0, read, StandardCharsets.UTF_8));
                String actionPid = form.remove("pid");
                String type = form.remove("type");
                String error = engine.handleAction(actionPid, type, form);
                if (error == null) broadcast();
                String json = error == null ? "{\"ok\":true}" : "{\"error\":" + Json.str(error) + "}";
                respond(out, error == null ? 200 : 400, "application/json; charset=utf-8",
                        json.getBytes(StandardCharsets.UTF_8));
                return;
            }

            serveStatic(out, path);

        } catch (IOException ignored) {
            // bağlantı koptu
        } finally {
            if (sse != null) {
                clients.remove(sse);
                engine.disconnect(pid);
                broadcast();
            }
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private void serveStatic(OutputStream out, String path) throws IOException {
        String rel = path.equals("/") ? "index.html" : path;
        while (rel.startsWith("/")) rel = rel.substring(1);
        rel = URLDecoder.decode(rel, "UTF-8");
        if (rel.isEmpty()) rel = "index.html";
        if (rel.contains("..")) {
            respond(out, 403, "text/plain; charset=utf-8", "Yasak".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] data = assets.read(rel);
        if (data == null) {
            respond(out, 404, "text/plain; charset=utf-8", "Bulunamadı".getBytes(StandardCharsets.UTF_8));
            return;
        }
        respond(out, 200, mimeOf(rel), data);
    }

    private static String mimeOf(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".css"))  return "text/css; charset=utf-8";
        if (name.endsWith(".js"))   return "text/javascript; charset=utf-8";
        if (name.endsWith(".json")) return "application/json; charset=utf-8";
        if (name.endsWith(".svg"))  return "image/svg+xml";
        if (name.endsWith(".png"))  return "image/png";
        return "application/octet-stream";
    }

    private static void respond(OutputStream out, int status, String contentType, byte[] body) throws IOException {
        String reason = status == 200 ? "OK" : status == 400 ? "Bad Request"
                : status == 403 ? "Forbidden" : status == 404 ? "Not Found" : "Error";
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    /** HTTP başlık satırı okur (CRLF ya da LF). */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
        }
        if (c == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    /** "a=1&b=2" -> map. Hem sorgu dizesi hem form gövdesi için. */
    static Map<String, String> parseForm(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), "UTF-8");
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                map.put(key, value);
            } catch (Exception ignored) { }
        }
        return map;
    }

    /** Sunucunun duyurduğu adresler (ekranda göstermek için). */
    public List<String> addresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nic.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!a.isLoopbackAddress() && a.getHostAddress().indexOf(':') < 0) {
                        out.add("http://" + a.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (Exception ignored) { }
        return out;
    }
}
