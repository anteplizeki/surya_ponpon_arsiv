import com.anteplizeki.tabu.core.AssetSource;
import com.anteplizeki.tabu.core.StateStore;
import com.anteplizeki.tabu.core.TabuServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Android'siz koşum: Java sunucusunu masaüstünde başlatır, statik dosyaları
 * diskteki tabu/public klasöründen okur. Amaç, Node sürümüyle birebir aynı
 * davrandığını aynı test takımıyla doğrulayabilmek:
 *
 *   java -cp out DesktopMain ../tabu 8080 [durum-dosyasi.json]
 *   TABU_BASE=http://127.0.0.1:8080 node tabu/test/oyun.test.js
 */
public final class DesktopMain {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args.length > 0 ? args[0] : "tabu").toAbsolutePath().normalize();
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
        Path statePath = args.length > 2 ? Paths.get(args[2]).toAbsolutePath() : null;

        Path publicDir = root.resolve("public");
        String words = new String(Files.readAllBytes(root.resolve("words.json")), StandardCharsets.UTF_8);

        // APK'da hepsi assets/ kokunde duruyor; burada iki klasorden okuyoruz.
        Path kelimeDir = root.resolveSibling("kelime");
        AssetSource assets = new AssetSource() {
            @Override public byte[] read(String path) throws IOException {
                Path file = publicDir.resolve(path).normalize();
                if (file.startsWith(publicDir) && Files.isRegularFile(file)) {
                    return Files.readAllBytes(file);
                }
                Path alt = kelimeDir.resolve(path).normalize();
                if (alt.startsWith(kelimeDir) && Files.isRegularFile(alt)) {
                    return Files.readAllBytes(alt);
                }
                return null;
            }
        };

        StateStore store = statePath == null ? null : new StateStore() {
            @Override public void save(String json) {
                // Android tarafindaki gibi atomik yaz: surec yazmanin ortasinda
                // oldurulurse yarim dosya kalmasin, eski kayit saglam kalsin.
                try {
                    Path tmp = statePath.resolveSibling(statePath.getFileName() + ".tmp");
                    Files.write(tmp, json.getBytes(StandardCharsets.UTF_8));
                    try {
                        Files.move(tmp, statePath, StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(tmp, statePath, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException ignored) { }
            }
            @Override public String load() {
                try {
                    return Files.isRegularFile(statePath)
                            ? new String(Files.readAllBytes(statePath), StandardCharsets.UTF_8)
                            : null;
                } catch (IOException e) {
                    return null;
                }
            }
        };

        TabuServer server = new TabuServer(port, assets, words, store);
        server.start();
        System.out.println("\n  TABU (Java) sunucusu calisiyor");
        System.out.println("  Bu cihazda : http://localhost:" + port);
        for (String a : server.addresses()) System.out.println("  Arkadaslar : " + a);
        System.out.println("  " + server.deckSize() + " kart yuklendi."
                + (statePath != null ? " Durum: " + statePath : ""));
        System.out.println();
        Thread.currentThread().join();
    }
}
