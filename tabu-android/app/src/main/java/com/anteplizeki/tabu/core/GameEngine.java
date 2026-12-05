package com.anteplizeki.tabu.core;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Tabu oyun durumu. Android'den bağımsız saf Java, böylece masaüstünde de
 * aynı kodu koşturup test edebiliyoruz. Tüm genel metotlar synchronized:
 * her HTTP bağlantısı kendi iş parçacığında çalışıyor.
 *
 * Sınıfın kendi iş parçacığı yoktur. El süresinin dolması bir zamanlayıcı
 * görevine değil, {@link #expireIfDue()} çağrısına bağlıdır: sunucu bunu hem
 * düzenli olarak tikler hem de her eylem ve her görüm üretiminde kontrol eder.
 * Böylece telefon bir an için işi kıssa bile el, süresi dolmuş halde asla
 * "oynanıyor" görünmez.
 */
public final class GameEngine {

    // ------------------------------------------------------------- modeller

    public static final class Card {
        public final String kelime;
        public final List<String> yasakli;
        public Card(String kelime, List<String> yasakli) {
            this.kelime = kelime;
            this.yasakli = yasakli;
        }
    }

    public static final class Player {
        // Oyuncu tarayici hafizasini kaybedip yeni kimlikle donunce, hayalet
        // birakmamak icin eski kaydin kimligi guncellenir.
        public String id;
        public String name;
        public String team;          // "A" | "B"
        public boolean connected;
        Player(String id, String name, String team) {
            this.id = id;
            this.name = name;
            this.team = team;
            this.connected = true;
        }
    }

    private static final class LogEntry {
        final String kelime;
        final List<String> yasakli;
        String sonuc;                // "dogru" | "tabu" | "pas"
        LogEntry(String kelime, List<String> yasakli, String sonuc) {
            this.kelime = kelime;
            this.yasakli = yasakli;
            this.sonuc = sonuc;
        }
    }

    private static final class Turn {
        final String team;
        // Anlatan cevrimdisi kalirsa hazirlik asamasinda bagli birine devredilir.
        String narratorId;
        String narratorName;
        final List<LogEntry> log = new ArrayList<>();
        Turn(String team, String narratorId, String narratorName) {
            this.team = team;
            this.narratorId = narratorId;
            this.narratorName = narratorName;
        }
    }

    // --------------------------------------------------------------- durum

    private static final List<String> SIRA = Arrays.asList("dogru", "tabu", "pas");

    /** Yeniden baslatmada bu sureden eski bir oyun geri yuklenmez. */
    private static final long RESTORE_WINDOW_MS = 6 * 60 * 60 * 1000L;

    private final List<Card> deckSource;
    private final StateStore store;
    private final SecureRandom ids = new SecureRandom();
    private final Random rng = new Random();

    private String phase = "lobby";              // lobby | ready | playing | summary | gameover
    private final List<Player> players = new ArrayList<>();
    private String hostId = null;

    private int turnSeconds = 60;
    private int passLimit = 3;
    private int targetRounds = 3;

    private List<Card> deck = new ArrayList<>();
    private int deckPos = 0;
    private final List<Turn> turns = new ArrayList<>();
    private int turnNo = 0;

    private Card currentCard = null;
    private int passesUsed = 0;
    private long endsAt = 0;

    public GameEngine(List<Card> deck) {
        this(deck, null);
    }

    public GameEngine(List<Card> deck, StateStore store) {
        this.deckSource = deck;
        this.store = store;
        restore();
    }

    /** words.json içeriğini Card listesine çevirir. */
    @SuppressWarnings("unchecked")
    public static List<Card> parseDeck(String wordsJson) {
        List<Object> raw = (List<Object>) Json.parse(wordsJson);
        List<Card> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            Map<String, Object> m = (Map<String, Object>) item;
            List<Object> banned = (List<Object>) m.get("yasakli");
            List<String> yasakli = new ArrayList<>(banned.size());
            for (Object b : banned) yasakli.add((String) b);
            out.add(new Card((String) m.get("kelime"), Collections.unmodifiableList(yasakli)));
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Kart destesi boş");
        return out;
    }

    public int deckSize() { return deckSource.size(); }

    // ------------------------------------------------------------ yardımcı

    private String newId() {
        byte[] b = new byte[8];
        ids.nextBytes(b);
        StringBuilder sb = new StringBuilder(16);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private int totalTurns() { return targetRounds * 2; }

    private String activeTeam() { return turnNo % 2 == 0 ? "A" : "B"; }

    private List<Player> membersOf(String team) {
        List<Player> out = new ArrayList<>();
        for (Player p : players) if (team.equals(p.team)) out.add(p);
        return out;
    }

    private Player playerById(String id) {
        if (id == null) return null;
        for (Player p : players) if (p.id.equals(id)) return p;
        return null;
    }

    /**
     * Takımın sırası gelen üyesini seçer (dönüşümlü). Mümkünse bağlı olanlardan
     * seçer: çevrimdışı birine anlatan rolü verilirse kimse eli başlatamaz ve
     * oyun kilitlenir.
     */
    private Player pickNarrator(String team, int nth) {
        List<Player> crew = membersOf(team);
        if (crew.isEmpty()) return null;
        List<Player> online = new ArrayList<>();
        for (Player p : crew) if (p.connected) online.add(p);
        List<Player> pool = online.isEmpty() ? crew : online;
        return pool.get(Math.floorMod(nth, pool.size()));
    }

    /**
     * Bu elin anlatanı. El başlarken belirlenir ve el boyunca sabit kalır:
     * oyunun ortasında birinin bağlantısı titrerse kelime el değiştirmesin.
     */
    private Player currentNarrator() {
        Turn t = (turnNo >= 0 && turnNo < turns.size()) ? turns.get(turnNo) : null;
        if (t == null) return pickNarrator(activeTeam(), turnNo / 2);
        Player p = playerById(t.narratorId);
        if (p != null) return p;
        Player alt = pickNarrator(t.team, turnNo / 2);   // anlatan listeden dusmus
        if (alt != null) {
            t.narratorId = alt.id;
            t.narratorName = alt.name;
        }
        return alt;
    }

    /** Hazırlık aşamasında anlatan çevrimdışıysa bağlı bir takım arkadaşına devreder. */
    private boolean reassignNarratorIfAbsent() {
        if (!phase.equals("ready")) return false;
        Turn t = (turnNo < turns.size()) ? turns.get(turnNo) : null;
        if (t == null) return false;
        Player cur = playerById(t.narratorId);
        if (cur != null && cur.connected) return false;
        Player alt = pickNarrator(t.team, turnNo / 2);
        if (alt == null || !alt.connected || alt.id.equals(t.narratorId)) return false;
        t.narratorId = alt.id;
        t.narratorName = alt.name;
        return true;
    }

    private String roleOf(Player p) {
        if (p == null || p.team == null) return "izleyici";
        if (phase.equals("lobby") || phase.equals("gameover")) return "izleyici";
        Player narrator = currentNarrator();
        if (narrator != null && narrator.id.equals(p.id)) return "anlatan";
        if (p.team.equals(activeTeam())) return "tahminci";
        return "denetci";
    }

    private int[] scores() {
        int a = 0, b = 0;
        for (Turn t : turns) {
            for (LogEntry e : t.log) {
                int d = e.sonuc.equals("dogru") ? 1 : e.sonuc.equals("tabu") ? -1 : 0;
                if (t.team.equals("A")) a += d; else b += d;
            }
        }
        return new int[] { a, b };
    }

    private Card drawCard() {
        if (deckPos >= deck.size()) {
            deck = new ArrayList<>(deckSource);
            Collections.shuffle(deck, rng);
            deckPos = 0;
        }
        return deck.get(deckPos++);
    }

    // ---------------------------------------------------------- el yönetimi

    /**
     * Zamana ve bağlantılara göre kendiliğinden olması gerekenleri yapar:
     * süresi dolmuş eli kapatır, çevrimdışı kalmış anlatanı devreder.
     * Sunucunun tik görevi ile her eylemden ve her görüm üretiminden önce
     * çağrılır, böylece hiçbir istemci takılmış bir durum görmez.
     *
     * @return durum değiştiyse true (çağıran yayın yapmalı)
     */
    public synchronized boolean settle() {
        boolean changed = false;
        if (phase.equals("playing") && currentCard != null && System.currentTimeMillis() >= endsAt) {
            finishTurn();
            changed = true;
        }
        if (reassignNarratorIfAbsent()) changed = true;
        if (reassignHostIfAbsent()) changed = true;
        if (changed) persist();
        return changed;
    }

    /**
     * Kurucu çevrimdışı kalırsa yetkiyi bağlı bir oyuncuya devreder. Yoksa
     * oyunu başlatacak, sıfırlayacak veya ayar değiştirecek kimse kalmaz.
     */
    private boolean reassignHostIfAbsent() {
        Player host = playerById(hostId);
        if (host != null && host.connected) return false;
        for (Player p : players) {
            if (p.connected) {
                if (p.id.equals(hostId)) return false;
                hostId = p.id;
                return true;
            }
        }
        return false;
    }

    private void prepareTurn() {
        currentCard = null;
        if (turnNo >= totalTurns()) {
            phase = "gameover";
            return;
        }
        Player narrator = pickNarrator(activeTeam(), turnNo / 2);
        if (narrator == null) {              // takım boş kaldıysa eli atla
            turnNo++;
            prepareTurn();
            return;
        }
        while (turns.size() <= turnNo) turns.add(null);
        turns.set(turnNo, new Turn(activeTeam(), narrator.id, narrator.name));
        phase = "ready";
    }

    private void beginTurn() {
        if (turnNo >= turns.size() || turns.get(turnNo) == null) return;
        currentCard = drawCard();
        passesUsed = 0;
        endsAt = System.currentTimeMillis() + turnSeconds * 1000L;
        phase = "playing";
    }

    private void finishTurn() {
        currentCard = null;
        phase = "summary";
    }

    private void resolveCard(String sonuc) {
        Turn turn = turns.get(turnNo);
        if (turn == null || currentCard == null) return;
        turn.log.add(new LogEntry(currentCard.kelime, currentCard.yasakli, sonuc));
        if (sonuc.equals("pas")) passesUsed++;
        currentCard = drawCard();
    }

    // ------------------------------------------------------------ bağlantı

    /** Oyuncuyu bulur ya da oluşturur (yeniden bağlanmada kimlik korunur). */
    public synchronized Player ensurePlayer(String pid, String name) {
        String safeName = name == null ? "" : name.trim();
        if (safeName.length() > 20) safeName = safeName.substring(0, 20);
        if (safeName.isEmpty()) safeName = "Oyuncu";

        Player me = playerById(pid);
        if (me == null) me = adoptStaleSlot(pid, safeName);
        if (me == null) {
            String id = (pid == null || pid.isEmpty()) ? newId() : pid;
            me = new Player(id, safeName, players.size() % 2 == 0 ? "A" : "B");
            players.add(me);
            if (hostId == null) hostId = me.id;
        }
        me.connected = true;
        me.name = safeName;
        persist();
        return me;
    }

    /**
     * Tarayıcı hafızasını kaybeden oyuncu (gizli sekme, veri temizleme, yeni
     * cihaz) yeni bir kimlikle döner. Aynı isimde çevrimdışı tek bir kayıt
     * varsa onu devralırız; yoksa listede hayalet bir oyuncu birikir ve en
     * kötüsü anlatan rolü o hayalete takılıp oyunu kilitler.
     *
     * @return devralınan kayıt, uygun kayıt yoksa null
     */
    private Player adoptStaleSlot(String pid, String name) {
        Player stale = null;
        int matches = 0;
        for (Player p : players) {
            if (!p.connected && p.name.equalsIgnoreCase(name)) {
                stale = p;
                matches++;
            }
        }
        if (matches != 1) return null;          // birden fazla aday varsa karistirma

        String oldId = stale.id;
        String newId = (pid == null || pid.isEmpty()) ? newId() : pid;
        stale.id = newId;
        if (oldId.equals(hostId)) hostId = newId;
        for (Turn t : turns) {
            if (t != null && oldId.equals(t.narratorId)) t.narratorId = newId;
        }
        return stale;
    }

    /** Bağlantı kopunca çağrılır. Lobideyse oyuncu listeden düşer. */
    public synchronized void disconnect(String pid) {
        Player p = playerById(pid);
        if (p == null) return;
        p.connected = false;
        if (phase.equals("lobby")) {
            players.remove(p);
            if (pid.equals(hostId)) hostId = players.isEmpty() ? null : players.get(0).id;
        }
        // Giden kisi anlatansa rolu hemen bagli birine devret; yayin bunun
        // ardindan yapiliyor, kimse kilitli ekranda kalmiyor.
        reassignNarratorIfAbsent();
        persist();
    }

    // ------------------------------------------------------------- eylemler

    /** Eylemi uygular. Hata varsa mesajı döner, başarılıysa null. */
    public synchronized String handleAction(String pid, String type, Map<String, String> payload) {
        settle();
        Player me = playerById(pid);
        if (me == null) return "Oyuncu bulunamadı. Sayfayı yenile.";
        boolean isHost = me.id.equals(hostId);
        String role = roleOf(me);
        if (type == null) return "Bilinmeyen işlem: null";

        switch (type) {
            case "setTeam": {
                if (!phase.equals("lobby")) return "Oyun başladıktan sonra takım değiştirilemez.";
                String team = payload.get("team");
                if ("A".equals(team) || "B".equals(team)) me.team = team;
                break;
            }
            case "setSettings": {
                if (!isHost) return "Bunu sadece kurucu yapabilir.";
                if (!phase.equals("lobby")) return "Ayarlar sadece lobide değiştirilebilir.";
                turnSeconds = clamp(payload.get("turnSeconds"), 30, 180, turnSeconds);
                passLimit = clamp(payload.get("passLimit"), 0, 10, passLimit);
                targetRounds = clamp(payload.get("targetRounds"), 1, 10, targetRounds);
                break;
            }
            case "kick": {
                if (!isHost) return "Bunu sadece kurucu yapabilir.";
                Player victim = playerById(payload.get("id"));
                if (victim == null) break;
                if (!phase.equals("lobby") && victim.connected) {
                    return "Oyun sırasında sadece çevrimdışı oyuncu çıkarılabilir.";
                }
                players.remove(victim);
                if (victim.id.equals(hostId)) hostId = players.isEmpty() ? null : players.get(0).id;
                break;
            }
            case "start": {
                if (!isHost) return "Oyunu sadece kurucu başlatabilir.";
                if (membersOf("A").isEmpty() || membersOf("B").isEmpty()) {
                    return "Her iki takımda da en az bir oyuncu olmalı.";
                }
                deck = new ArrayList<>(deckSource);
                Collections.shuffle(deck, rng);
                deckPos = 0;
                turns.clear();
                turnNo = 0;
                prepareTurn();
                break;
            }
            case "begin": {
                if (!phase.equals("ready")) return "Şu an el başlatılamaz.";
                if (!role.equals("anlatan") && !isHost) return "Eli anlatan kişi başlatır.";
                beginTurn();
                break;
            }
            case "dogru":
            case "pas": {
                if (!phase.equals("playing")) return "El oynanmıyor.";
                if (!role.equals("anlatan")) return "Bu butonu sadece anlatan kullanır.";
                if (type.equals("pas") && passesUsed >= passLimit) return "Pas hakkın bitti.";
                resolveCard(type);
                break;
            }
            case "tabu": {
                if (!phase.equals("playing")) return "El oynanmıyor.";
                if (!role.equals("denetci")) return "Tabu düdüğünü karşı takım çalar.";
                resolveCard("tabu");
                break;
            }
            case "bitir": {
                if (!phase.equals("playing")) return "El oynanmıyor.";
                if (!role.equals("anlatan") && !isHost) return "Eli anlatan veya kurucu bitirebilir.";
                finishTurn();
                break;
            }
            case "duzelt": {
                if (!phase.equals("summary")) return "Düzeltme sadece el özetinde yapılabilir.";
                Turn turn = turns.get(turnNo);
                int index = clamp(payload.get("index"), -1, Integer.MAX_VALUE, -1);
                if (turn == null || index < 0 || index >= turn.log.size()) return "Kelime bulunamadı.";
                if (!me.id.equals(turn.narratorId) && !isHost) return "Düzeltmeyi anlatan veya kurucu yapabilir.";
                LogEntry entry = turn.log.get(index);
                entry.sonuc = SIRA.get((SIRA.indexOf(entry.sonuc) + 1) % SIRA.size());
                break;
            }
            case "sonraki": {
                if (!phase.equals("summary")) return "Şu an sıradaki ele geçilemez.";
                Turn turn = turns.get(turnNo);
                if (turn != null && !me.id.equals(turn.narratorId) && !isHost) {
                    return "Anlatan veya kurucu devam ettirir.";
                }
                turnNo++;
                prepareTurn();
                break;
            }
            case "yeniOyun": {
                if (!isHost) return "Bunu sadece kurucu yapabilir.";
                phase = "lobby";
                deck = new ArrayList<>();
                deckPos = 0;
                turns.clear();
                turnNo = 0;
                currentCard = null;
                break;
            }
            default:
                return "Bilinmeyen işlem: " + type;
        }
        persist();
        return null;
    }

    private static int clamp(String raw, int min, int max, int fallback) {
        if (raw == null) return fallback;
        try {
            long v = Math.round(Double.parseDouble(raw.trim()));
            return (int) Math.min(max, Math.max(min, v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ------------------------------------------------------------- kalıcılık

    /** Durumu diske yazar. Her değişiklikten sonra çağrılır. */
    private void persist() {
        if (store == null) return;
        try {
            Json.Obj o = new Json.Obj();
            o.put("savedAt", System.currentTimeMillis());
            o.put("phase", phase);
            o.put("hostId", hostId);
            o.put("turnSeconds", turnSeconds);
            o.put("passLimit", passLimit);
            o.put("targetRounds", targetRounds);
            o.put("turnNo", turnNo);
            o.put("passesUsed", passesUsed);
            o.put("endsAt", endsAt);

            Json.Arr ps = new Json.Arr();
            for (Player p : players) {
                // Yeniden baslamada kimse bagli degil; herkes yeniden baglanir.
                ps.add(new Json.Obj().put("id", p.id).put("name", p.name).put("team", p.team));
            }
            o.put("players", ps);

            Json.Arr ts = new Json.Arr();
            for (Turn t : turns) {
                if (t == null) { ts.raw("null"); continue; }
                ts.add(new Json.Obj()
                        .put("team", t.team)
                        .put("narratorId", t.narratorId)
                        .put("narratorName", t.narratorName)
                        .put("log", logArr(t.log)));
            }
            o.put("turns", ts);
            o.put("card", currentCard == null ? null : cardObj(currentCard));

            store.save(o.toString());
        } catch (RuntimeException ignored) {
            // Kalicilik oyunu bozmamali.
        }
    }

    /** Varsa saklanan durumu geri yükler. Bozuk veya eski kayıt yok sayılır. */
    @SuppressWarnings("unchecked")
    private void restore() {
        if (store == null) return;
        String raw = null;
        try {
            raw = store.load();
        } catch (RuntimeException ignored) { }
        if (raw == null || raw.isEmpty()) return;

        try {
            Map<String, Object> o = (Map<String, Object>) Json.parse(raw);
            long savedAt = num(o.get("savedAt"), 0);
            if (System.currentTimeMillis() - savedAt > RESTORE_WINDOW_MS) return;

            String savedPhase = (String) o.get("phase");
            if (savedPhase == null || savedPhase.equals("lobby")) return;   // geri yuklenecek oyun yok

            phase = savedPhase;
            hostId = (String) o.get("hostId");
            turnSeconds = (int) num(o.get("turnSeconds"), turnSeconds);
            passLimit = (int) num(o.get("passLimit"), passLimit);
            targetRounds = (int) num(o.get("targetRounds"), targetRounds);
            turnNo = (int) num(o.get("turnNo"), 0);
            passesUsed = (int) num(o.get("passesUsed"), 0);
            endsAt = num(o.get("endsAt"), 0);

            players.clear();
            for (Object item : (List<Object>) o.get("players")) {
                Map<String, Object> m = (Map<String, Object>) item;
                Player p = new Player((String) m.get("id"), (String) m.get("name"), (String) m.get("team"));
                p.connected = false;
                players.add(p);
            }

            turns.clear();
            for (Object item : (List<Object>) o.get("turns")) {
                if (item == null) { turns.add(null); continue; }
                Map<String, Object> m = (Map<String, Object>) item;
                Turn t = new Turn((String) m.get("team"), (String) m.get("narratorId"),
                                  (String) m.get("narratorName"));
                for (Object e : (List<Object>) m.get("log")) {
                    Map<String, Object> em = (Map<String, Object>) e;
                    t.log.add(new LogEntry((String) em.get("kelime"),
                            strings((List<Object>) em.get("yasakli")),
                            (String) em.get("sonuc")));
                }
                turns.add(t);
            }

            Map<String, Object> card = (Map<String, Object>) o.get("card");
            currentCard = card == null ? null
                    : new Card((String) card.get("kelime"), strings((List<Object>) card.get("yasakli")));

            // Deste sirasi saklanmiyor; yeniden karistiriyoruz.
            deck = new ArrayList<>(deckSource);
            Collections.shuffle(deck, rng);
            deckPos = 0;
        } catch (RuntimeException e) {
            // Bozuk kayit: temiz baslamak, coken bir uygulamadan iyidir.
            resetToLobby();
        }
    }

    private void resetToLobby() {
        phase = "lobby";
        players.clear();
        hostId = null;
        turns.clear();
        turnNo = 0;
        currentCard = null;
    }

    private static long num(Object v, long fallback) {
        return v instanceof Number ? ((Number) v).longValue() : fallback;
    }

    private static List<String> strings(List<Object> raw) {
        List<String> out = new ArrayList<>();
        if (raw != null) for (Object o : raw) out.add((String) o);
        return out;
    }

    // --------------------------------------------------- oyuncuya özel görüm

    private static Json.Arr logArr(List<LogEntry> log) {
        Json.Arr arr = new Json.Arr();
        for (LogEntry e : log) {
            Json.Arr banned = new Json.Arr();
            for (String w : e.yasakli) banned.add(w);
            arr.add(new Json.Obj().put("kelime", e.kelime).put("yasakli", banned).put("sonuc", e.sonuc));
        }
        return arr;
    }

    private static Json.Obj cardObj(Card c) {
        Json.Arr banned = new Json.Arr();
        for (String w : c.yasakli) banned.add(w);
        return new Json.Obj().put("kelime", c.kelime).put("yasakli", banned);
    }

    /** Oyuncunun görmesi gerekeni -ve sadece onu- JSON olarak üretir. */
    public synchronized String viewJson(String pid, String joinUrl) {
        settle();
        Player me = playerById(pid);
        String role = roleOf(me);
        Player narrator = currentNarrator();
        Turn turn = (turnNo < turns.size()) ? turns.get(turnNo) : null;
        int[] sc = scores();
        boolean lobbyOrOver = phase.equals("lobby") || phase.equals("gameover");

        // Kelime sadece anlatan ve karşı takım (denetçi) tarafından görülebilir.
        boolean kelimeGorebilir = role.equals("anlatan") || role.equals("denetci");

        Json.Obj v = new Json.Obj();
        v.put("phase", phase);
        v.put("serverNow", System.currentTimeMillis());
        v.put("settings", new Json.Obj()
                .put("turnSeconds", turnSeconds)
                .put("passLimit", passLimit)
                .put("targetRounds", targetRounds));
        v.put("teamNames", new Json.Obj().put("A", "Takım A").put("B", "Takım B"));
        v.put("scores", new Json.Obj().put("A", sc[0]).put("B", sc[1]));
        v.put("turnNo", turnNo);
        v.put("totalTurns", totalTurns());
        v.put("roundNo", turnNo / 2 + 1);
        v.put("activeTeam", lobbyOrOver ? null : activeTeam());
        v.put("narrator", narrator == null ? null
                : new Json.Obj().put("id", narrator.id).put("name", narrator.name));

        Json.Arr plist = new Json.Arr();
        for (Player p : players) {
            plist.add(new Json.Obj()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("team", p.team)
                    .put("connected", p.connected)
                    .put("isHost", p.id.equals(hostId)));
        }
        v.put("players", plist);

        v.put("you", me == null ? null : new Json.Obj()
                .put("id", me.id)
                .put("name", me.name)
                .put("team", me.team)
                .put("role", role)
                .put("isHost", me.id.equals(hostId)));
        v.put("joinUrl", joinUrl);

        boolean playing = phase.equals("playing") && currentCard != null;
        v.put("card", playing && kelimeGorebilir ? cardObj(currentCard) : null);
        v.raw("endsAt", playing ? Long.toString(endsAt) : "null");
        v.put("passesUsed", currentCard != null ? passesUsed : 0);

        int turnScore = 0;
        if (turn != null) {
            for (LogEntry e : turn.log) {
                turnScore += e.sonuc.equals("dogru") ? 1 : e.sonuc.equals("tabu") ? -1 : 0;
            }
        }
        v.put("turnScore", turnScore);
        v.put("log", playing && kelimeGorebilir && turn != null ? logArr(turn.log) : null);

        v.put("lastTurn", phase.equals("summary") && turn != null
                ? new Json.Obj()
                    .put("team", turn.team)
                    .put("narratorName", turn.narratorName)
                    .put("log", logArr(turn.log))
                : null);

        if (phase.equals("gameover")) {
            Json.Arr all = new Json.Arr();
            for (Turn t : turns) {
                if (t == null) continue;
                all.add(new Json.Obj()
                        .put("team", t.team)
                        .put("narratorName", t.narratorName)
                        .put("log", logArr(t.log)));
            }
            v.put("allTurns", all);
        }
        return v.toString();
    }
}
