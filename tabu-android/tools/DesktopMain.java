import com.anteplizeki.tabu.core.AssetSource;
import com.anteplizeki.tabu.core.TabuServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Android'siz koşum: Java sunucusunu masaüstünde başlatır, statik dosyaları
 * diskteki tabu/public klasöründen okur. Amaç, Node sürümüyle birebir aynı
 * davrandığını aynı test takımıyla doğrulayabilmek:
 *
 *   java -cp out DesktopMain ../tabu 8080
 *   TABU_BASE=http://127.0.0.1:8080 node tabu/test/oyun.test.js
 */
public final class DesktopMain {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args.length > 0 ? args[0] : "tabu").toAbsolutePath().normalize();
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
        Path publicDir = root.resolve("public");
        String words = new String(Files.readAllBytes(root.resolve("words.json")), "UTF-8");

        AssetSource assets = new AssetSource() {
            @Override public byte[] read(String path) throws IOException {
                Path file = publicDir.resolve(path).normalize();
                if (!file.startsWith(publicDir) || !Files.isRegularFile(file)) return null;
                return Files.readAllBytes(file);
            }
        };

        TabuServer server = new TabuServer(port, assets, words);
        server.start();
        System.out.println("\n  TABU (Java) sunucusu calisiyor");
        System.out.println("  Bu cihazda : http://localhost:" + port);
        for (String a : server.addresses()) System.out.println("  Arkadaslar : " + a);
        System.out.println("  " + server.deckSize() + " kart yuklendi.\n");
        Thread.currentThread().join();
    }
}
