package com.anteplizeki.tabu.core;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tabu oyun durumu. Android'den bağımsız saf Java, böylece masaüstünde de
 * aynı kodu koşturup test edebiliyoruz. Tüm genel metotlar synchronized:
 * her HTTP bağlantısı kendi iş parçacığında çalışıyor.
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
        public final String id;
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
        final String narratorId;
        final String narratorName;
        final List<LogEntry> log = new ArrayList<>();
        Turn(String team, String narratorId, String narratorName) {
            this.team = team;
            this.narratorId = narratorId;
            this.narratorName = narratorName;
        }
    }

    // --------------------------------------------------------------- durum

    private static final List<String> SIRA = Arrays.asList("dogru", "tabu", "pas");

    private final List<Card> deckSource;
    private final Runnable onChange;             // durum değişince yayın tetikler
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tabu-timer");
        t.setDaemon(true);
        return t;
    });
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
    private ScheduledFuture<?> turnTimer = null;

    public GameEngine(List<Card> deck, Runnable onChange) {
        this.deckSource = deck;
        this.onChange = onChange;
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

    /** Anlatan: takımın kaçıncı eliyse o sırada olan üye (dönüşümlü). */
    private Player activeNarrator() {
        List<Player> crew = membersOf(activeTeam());
        if (crew.isEmpty()) return null;
        return crew.get((turnNo / 2) % crew.size());
    }

    private String roleOf(Player p) {
        if (p == null || p.team == null) return "izleyici";
        if (phase.equals("lobby") || phase.equals("gameover")) return "izleyici";
        Player narrator = activeNarrator();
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

    private void cancelTimer() {
        if (turnTimer != null) {
            turnTimer.cancel(false);
            turnTimer = null;
        }
    }

    private void prepareTurn() {
        cancelTimer();
        currentCard = null;
        if (turnNo >= totalTurns()) {
            phase = "gameover";
            return;
        }
        Player narrator = activeNarrator();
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
        cancelTimer();
        System.out.println("[tabu] el basladi, sure " + turnSeconds + " sn");
        turnTimer = timer.schedule(() -> {
            System.out.println("[tabu] zamanlayici tetiklendi");
            synchronized (GameEngine.this) {
                if (!phase.equals("playing")) return;
                finishTurn();
            }
            if (onChange != null) onChange.run();
            System.out.println("[tabu] el otomatik bitti, yayin yapildi");
        }, turnSeconds * 1000L + 50, TimeUnit.MILLISECONDS);
    }

    private void finishTurn() {
        cancelTimer();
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
        if (me == null) {
            String id = (pid == null || pid.isEmpty()) ? newId() : pid;
            me = new Player(id, safeName, players.size() % 2 == 0 ? "A" : "B");
            players.add(me);
            if (hostId == null) hostId = me.id;
        }
        me.connected = true;
        me.name = safeName;
        return me;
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
    }

    // ------------------------------------------------------------- eylemler

    /** Eylemi uygular. Hata varsa mesajı döner, başarılıysa null. */
    public synchronized String handleAction(String pid, String type, Map<String, String> payload) {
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
                if (!phase.equals("lobby")) return "Oyun sırasında oyuncu çıkarılamaz.";
                Player victim = playerById(payload.get("id"));
                if (victim != null) players.remove(victim);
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
                cancelTimer();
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
        Player me = playerById(pid);
        String role = roleOf(me);
        Player narrator = activeNarrator();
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

    public void shutdown() { timer.shutdownNow(); }
}
