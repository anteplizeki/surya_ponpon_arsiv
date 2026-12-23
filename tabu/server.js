/**
 * Tabu - yerel ağ (WiFi) sunucusu, Node.js sürümü.
 * Sıfır bağımlılık: sadece Node'un kendi modülleri.
 *   node server.js            -> http://<ip>:3000
 *   PORT=8080 node server.js  -> farklı port
 *
 * Android uygulamasındaki Java sunucusu bu dosyayla aynı HTTP API'yi konuşur,
 * public/ altındaki istemci ikisinde de değişmeden çalışır.
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');

const PORT = Number(process.env.PORT) || 3000;
const PUBLIC_DIR = path.join(__dirname, 'public');
const DECK = JSON.parse(fs.readFileSync(path.join(__dirname, 'words.json'), 'utf8'));

// ---------------------------------------------------------------- oyun durumu
const state = {
    phase: 'lobby',            // lobby | ready | playing | summary | gameover
    players: [],               // {id, name, team, connected}
    hostId: null,
    settings: { turnSeconds: 60, passLimit: 3, targetRounds: 3 },
    teamNames: { A: 'Takım A', B: 'Takım B' },
    deck: [],
    deckPos: 0,
    turns: [],                 // [{team, narratorId, narratorName, log:[{kelime, yasakli, sonuc}]}]
    turnNo: 0,
    current: null,             // {card, passesUsed, endsAt}
};

const uid = () => crypto.randomBytes(8).toString('hex');
const teamOf = (i) => (i % 2 === 0 ? 'A' : 'B');
const membersOf = (team) => state.players.filter((p) => p.team === team);
const playerById = (id) => state.players.find((p) => p.id === id) || null;
const totalTurns = () => state.settings.targetRounds * 2;
const activeTeam = () => (state.turnNo % 2 === 0 ? 'A' : 'B');

function shuffle(arr) {
    const a = arr.slice();
    for (let i = a.length - 1; i > 0; i--) {
        const j = crypto.randomInt(i + 1);
        [a[i], a[j]] = [a[j], a[i]];
    }
    return a;
}

function drawCard() {
    if (state.deckPos >= state.deck.length) {
        state.deck = shuffle(DECK);
        state.deckPos = 0;
    }
    return state.deck[state.deckPos++];
}

/**
 * Takımın sırası gelen üyesini seçer (dönüşümlü). Mümkünse bağlı olanlardan
 * seçer: çevrimdışı birine anlatan rolü verilirse kimse eli başlatamaz ve
 * oyun kilitlenir.
 */
function pickNarrator(team, nth) {
    const crew = membersOf(team);
    if (crew.length === 0) return null;
    const online = crew.filter((p) => p.connected);
    const pool = online.length ? online : crew;
    return pool[nth % pool.length];
}

/**
 * Bu elin anlatanı. El başlarken belirlenir ve el boyunca sabit kalır:
 * oyunun ortasında birinin bağlantısı titrerse kelime el değiştirmesin.
 */
function currentNarrator() {
    const turn = state.turns[state.turnNo];
    if (!turn) return pickNarrator(activeTeam(), Math.floor(state.turnNo / 2));
    const p = playerById(turn.narratorId);
    if (p) return p;
    const alt = pickNarrator(turn.team, Math.floor(state.turnNo / 2));
    if (alt) {
        turn.narratorId = alt.id;
        turn.narratorName = alt.name;
    }
    return alt;
}

/** Hazırlık aşamasında anlatan çevrimdışıysa bağlı bir takım arkadaşına devreder. */
function reassignNarratorIfAbsent() {
    if (state.phase !== 'ready') return false;
    const turn = state.turns[state.turnNo];
    if (!turn) return false;
    const cur = playerById(turn.narratorId);
    if (cur && cur.connected) return false;
    const alt = pickNarrator(turn.team, Math.floor(state.turnNo / 2));
    if (!alt || !alt.connected || alt.id === turn.narratorId) return false;
    turn.narratorId = alt.id;
    turn.narratorName = alt.name;
    return true;
}

/**
 * Tarayıcı hafızasını kaybeden oyuncu yeni kimlikle döner. Aynı isimde
 * çevrimdışı tek bir kayıt varsa onu devralırız; yoksa listede hayalet bir
 * oyuncu birikir ve anlatan rolü o hayalete takılıp oyunu kilitler.
 */
function adoptStaleSlot(pid, name) {
    const adaylar = state.players.filter(
        (p) => !p.connected && p.name.toLocaleLowerCase('tr') === name.toLocaleLowerCase('tr'));
    if (adaylar.length !== 1) return null;    // birden fazla aday varsa karıştırma
    const stale = adaylar[0];
    const oldId = stale.id;
    stale.id = pid || uid();
    if (state.hostId === oldId) state.hostId = stale.id;
    for (const t of state.turns) {
        if (t && t.narratorId === oldId) t.narratorId = stale.id;
    }
    return stale;
}

function scores() {
    const s = { A: 0, B: 0 };
    for (const t of state.turns) {
        for (const e of t.log) {
            if (e.sonuc === 'dogru') s[t.team] += 1;
            else if (e.sonuc === 'tabu') s[t.team] -= 1;
        }
    }
    return s;
}

function roleOf(player) {
    if (!player || !player.team) return 'izleyici';
    if (state.phase === 'lobby' || state.phase === 'gameover') return 'izleyici';
    const narrator = currentNarrator();
    if (narrator && narrator.id === player.id) return 'anlatan';
    if (player.team === activeTeam()) return 'tahminci';
    return 'denetci';
}

// --------------------------------------------------------------- el yönetimi
/**
 * Süresi dolmuş eli kapatır. Tek seferlik bir zamanlayıcıya güvenmiyoruz:
 * telefon işi kısarsa o görev gecikebilir ve el hiç bitmeyebilir. Bunun
 * yerine sık aralıklarla ve her eylem/görüm öncesi kontrol ediyoruz.
 * (Java sunucusu da birebir aynı şekilde çalışır.)
 */
function settle() {
    let changed = false;
    if (state.phase === 'playing' && state.current && Date.now() >= state.current.endsAt) {
        finishTurn();
        changed = true;
    }
    if (reassignNarratorIfAbsent()) changed = true;
    if (reassignHostIfAbsent()) changed = true;
    return changed;
}

/**
 * Kurucu çevrimdışı kalırsa yetkiyi bağlı bir oyuncuya devreder. Yoksa oyunu
 * başlatacak, sıfırlayacak veya ayar değiştirecek kimse kalmaz.
 */
function reassignHostIfAbsent() {
    const host = playerById(state.hostId);
    if (host && host.connected) return false;
    const alive = state.players.find((p) => p.connected);
    if (!alive || alive.id === state.hostId) return false;
    state.hostId = alive.id;
    return true;
}

function prepareTurn() {
    state.current = null;
    if (state.turnNo >= totalTurns()) {
        state.phase = 'gameover';
        return;
    }
    const narrator = pickNarrator(activeTeam(), Math.floor(state.turnNo / 2));
    if (!narrator) {                    // takım boş kaldıysa eli atla
        state.turnNo += 1;
        return prepareTurn();
    }
    state.turns[state.turnNo] = {
        team: activeTeam(),
        narratorId: narrator.id,
        narratorName: narrator.name,
        log: [],
    };
    state.phase = 'ready';
}

function beginTurn() {
    if (!state.turns[state.turnNo]) return;
    state.current = {
        card: drawCard(),
        passesUsed: 0,
        endsAt: Date.now() + state.settings.turnSeconds * 1000,
    };
    state.phase = 'playing';
}

function finishTurn() {
    state.current = null;
    state.phase = 'summary';
}

function resolveCard(sonuc) {
    const turn = state.turns[state.turnNo];
    if (!turn || !state.current) return;
    turn.log.push({
        kelime: state.current.card.kelime,
        yasakli: state.current.card.yasakli,
        sonuc,
    });
    if (sonuc === 'pas') state.current.passesUsed += 1;
    state.current.card = drawCard();
}

// ------------------------------------------------------ her oyuncuya özel gör
function viewFor(playerId) {
    settle();
    const me = playerById(playerId);
    const role = roleOf(me);
    const narrator = currentNarrator();
    const turn = state.turns[state.turnNo] || null;

    // Kelime sadece anlatan ve karşı takım (denetçi) tarafından görülebilir.
    const kelimeGorebilir = role === 'anlatan' || role === 'denetci';
    const view = {
        phase: state.phase,
        serverNow: Date.now(),
        settings: state.settings,
        teamNames: state.teamNames,
        scores: scores(),
        turnNo: state.turnNo,
        totalTurns: totalTurns(),
        roundNo: Math.floor(state.turnNo / 2) + 1,
        activeTeam: state.phase === 'lobby' || state.phase === 'gameover' ? null : activeTeam(),
        narrator: narrator ? { id: narrator.id, name: narrator.name } : null,
        players: state.players.map((p) => ({
            id: p.id, name: p.name, team: p.team, connected: p.connected,
            isHost: p.id === state.hostId,
        })),
        you: me ? { id: me.id, name: me.name, team: me.team, role, isHost: me.id === state.hostId } : null,
        joinUrl: joinUrl(),
        card: null,
        endsAt: null,
        passesUsed: state.current ? state.current.passesUsed : 0,
        turnScore: turn ? turn.log.reduce((n, e) => n + (e.sonuc === 'dogru' ? 1 : e.sonuc === 'tabu' ? -1 : 0), 0) : 0,
        log: null,
        lastTurn: null,
    };

    if (state.phase === 'playing' && state.current) {
        view.endsAt = state.current.endsAt;
        if (kelimeGorebilir) {
            view.card = state.current.card;
            if (turn) view.log = turn.log;
        }
    }
    if (state.phase === 'summary' && turn) {
        view.lastTurn = { team: turn.team, narratorName: turn.narratorName, log: turn.log };
    }
    if (state.phase === 'gameover') {
        view.allTurns = state.turns.map((t) => ({ team: t.team, narratorName: t.narratorName, log: t.log }));
    }
    return view;
}

// ------------------------------------------------------------------ SSE akışı
const clients = new Map(); // playerId -> http.ServerResponse

function broadcast() {
    for (const [pid, res] of clients) {
        try { res.write(`data: ${JSON.stringify(viewFor(pid))}\n\n`); } catch { clients.delete(pid); }
    }
}

// El süresinin dolmasını yakalayan tik.
setInterval(() => {
    if (settle()) broadcast();
}, 250).unref();

// Araya giren vekillerin bağlantıyı kesmemesi için canlılık sinyali.
setInterval(() => {
    for (const [pid, res] of clients) {
        try { res.write(': ping\n\n'); } catch { clients.delete(pid); }
    }
}, 20000).unref();

// -------------------------------------------------------------------- eylemler
function handleAction(pid, type, payload = {}) {
    settle();
    const me = playerById(pid);
    if (!me) return { error: 'Oyuncu bulunamadı. Sayfayı yenile.' };
    const isHost = me.id === state.hostId;
    const role = roleOf(me);

    switch (type) {
        case 'setTeam': {
            if (state.phase !== 'lobby') return { error: 'Oyun başladıktan sonra takım değiştirilemez.' };
            if (payload.team === 'A' || payload.team === 'B') me.team = payload.team;
            break;
        }
        case 'setSettings': {
            if (!isHost) return { error: 'Bunu sadece kurucu yapabilir.' };
            if (state.phase !== 'lobby') return { error: 'Ayarlar sadece lobide değiştirilebilir.' };
            const s = state.settings;
            const n = (v, min, max, cur) => {
                const x = Number(v);
                return Number.isFinite(x) ? Math.min(max, Math.max(min, Math.round(x))) : cur;
            };
            s.turnSeconds = n(payload.turnSeconds, 30, 180, s.turnSeconds);
            s.passLimit = n(payload.passLimit, 0, 10, s.passLimit);
            s.targetRounds = n(payload.targetRounds, 1, 10, s.targetRounds);
            break;
        }
        case 'kick': {
            if (!isHost) return { error: 'Bunu sadece kurucu yapabilir.' };
            const victim = playerById(payload.id);
            if (!victim) break;
            if (state.phase !== 'lobby' && victim.connected) {
                return { error: 'Oyun sırasında sadece çevrimdışı oyuncu çıkarılabilir.' };
            }
            state.players = state.players.filter((p) => p.id !== payload.id);
            if (state.hostId === payload.id) state.hostId = state.players[0]?.id || null;
            clients.get(payload.id)?.end();
            clients.delete(payload.id);
            break;
        }
        case 'start': {
            if (!isHost) return { error: 'Oyunu sadece kurucu başlatabilir.' };
            if (membersOf('A').length === 0 || membersOf('B').length === 0) {
                return { error: 'Her iki takımda da en az bir oyuncu olmalı.' };
            }
            state.deck = shuffle(DECK);
            state.deckPos = 0;
            state.turns = [];
            state.turnNo = 0;
            prepareTurn();
            break;
        }
        case 'begin': {
            if (state.phase !== 'ready') return { error: 'Şu an el başlatılamaz.' };
            if (role !== 'anlatan' && !isHost) return { error: 'Eli anlatan kişi başlatır.' };
            beginTurn();
            break;
        }
        case 'dogru':
        case 'pas': {
            if (state.phase !== 'playing') return { error: 'El oynanmıyor.' };
            if (role !== 'anlatan') return { error: 'Bu butonu sadece anlatan kullanır.' };
            if (type === 'pas' && state.current.passesUsed >= state.settings.passLimit) {
                return { error: 'Pas hakkın bitti.' };
            }
            resolveCard(type);
            break;
        }
        case 'tabu': {
            if (state.phase !== 'playing') return { error: 'El oynanmıyor.' };
            if (role !== 'denetci') return { error: 'Tabu düdüğünü karşı takım çalar.' };
            resolveCard('tabu');
            break;
        }
        case 'bitir': {
            if (state.phase !== 'playing') return { error: 'El oynanmıyor.' };
            if (role !== 'anlatan' && !isHost) return { error: 'Eli anlatan veya kurucu bitirebilir.' };
            finishTurn();
            break;
        }
        case 'duzelt': {
            if (state.phase !== 'summary') return { error: 'Düzeltme sadece el özetinde yapılabilir.' };
            const turn = state.turns[state.turnNo];
            const entry = turn && turn.log[Number(payload.index)];
            if (!entry) return { error: 'Kelime bulunamadı.' };
            if (me.id !== turn.narratorId && !isHost) return { error: 'Düzeltmeyi anlatan veya kurucu yapabilir.' };
            const sira = ['dogru', 'tabu', 'pas'];
            entry.sonuc = sira[(sira.indexOf(entry.sonuc) + 1) % sira.length];
            break;
        }
        case 'sonraki': {
            if (state.phase !== 'summary') return { error: 'Şu an sıradaki ele geçilemez.' };
            const turn = state.turns[state.turnNo];
            if (me.id !== turn.narratorId && !isHost) return { error: 'Anlatan veya kurucu devam ettirir.' };
            state.turnNo += 1;
            prepareTurn();
            break;
        }
        case 'yeniOyun': {
            if (!isHost) return { error: 'Bunu sadece kurucu yapabilir.' };
            state.phase = 'lobby';
            state.deck = [];
            state.deckPos = 0;
            state.turns = [];
            state.turnNo = 0;
            state.current = null;
            break;
        }
        default:
            return { error: 'Bilinmeyen işlem: ' + type };
    }
    broadcast();
    return { ok: true };
}

// --------------------------------------------------------------- HTTP sunucusu
const MIME = {
    '.html': 'text/html; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
};

function serveStatic(req, res, urlPath) {
    const rel = urlPath === '/' ? 'index.html' : decodeURIComponent(urlPath).replace(/^\/+/, '');
    const file = path.join(PUBLIC_DIR, rel);
    if (!file.startsWith(PUBLIC_DIR)) { res.writeHead(403).end('403'); return; }
    fs.readFile(file, (err, data) => {
        if (err) { res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Bulunamadı'); return; }
        res.writeHead(200, {
            'Content-Type': MIME[path.extname(file)] || 'application/octet-stream',
            'Cache-Control': 'no-store',
        });
        res.end(data);
    });
}

function readBody(req) {
    return new Promise((resolve) => {
        let raw = '';
        req.on('data', (c) => {
            raw += c;
            if (raw.length > 1e5) req.destroy();
        });
        req.on('end', () => resolve(raw));
    });
}

function localAddresses() {
    const out = [];
    for (const list of Object.values(os.networkInterfaces())) {
        for (const net of list || []) {
            if (net.family === 'IPv4' && !net.internal) out.push(net.address);
        }
    }
    return out;
}

function joinUrl() {
    const ip = localAddresses()[0];
    return ip ? `http://${ip}:${PORT}` : `http://localhost:${PORT}`;
}

const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');

    if (url.pathname === '/api/stream') {
        const pid = url.searchParams.get('pid') || '';
        const name = (url.searchParams.get('name') || '').trim().slice(0, 20) || 'Oyuncu';
        let me = playerById(pid);

        if (!me) me = adoptStaleSlot(pid, name);
        if (!me) {
            me = { id: pid || uid(), name, team: teamOf(state.players.length), connected: true };
            state.players.push(me);
            if (!state.hostId) state.hostId = me.id;
        }
        me.connected = true;
        me.name = name || me.name;

        res.writeHead(200, {
            'Content-Type': 'text/event-stream; charset=utf-8',
            'Cache-Control': 'no-cache, no-transform',
            Connection: 'keep-alive',
            'X-Accel-Buffering': 'no',
        });
        res.write(`event: hello\ndata: ${JSON.stringify({ id: me.id })}\n\n`);

        clients.get(me.id)?.end();
        clients.set(me.id, res);
        broadcast();

        req.on('close', () => {
            if (clients.get(me.id) === res) {
                clients.delete(me.id);
                const p = playerById(me.id);
                if (p) p.connected = false;
                if (state.phase === 'lobby') {       // lobide ayrılanı listeden düşür
                    state.players = state.players.filter((x) => x.id !== me.id);
                    if (state.hostId === me.id) state.hostId = state.players[0]?.id || null;
                }
                // Giden kişi anlatansa rolü hemen bağlı birine devret.
                reassignNarratorIfAbsent();
                broadcast();
            }
        });
        return;
    }

    if (url.pathname === '/api/action' && req.method === 'POST') {
        const form = new URLSearchParams(await readBody(req));
        const payload = {};
        for (const [k, v] of form) if (k !== 'pid' && k !== 'type') payload[k] = v;
        const result = handleAction(form.get('pid'), form.get('type'), payload);
        res.writeHead(result.error ? 400 : 200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify(result));
        return;
    }

    serveStatic(req, res, url.pathname);
});

server.listen(PORT, '0.0.0.0', () => {
    const addrs = localAddresses();
    console.log('\n  🎮  Oyun Odası sunucusu çalışıyor\n');
    console.log(`  Bu cihazda : http://localhost:${PORT}`);
    for (const a of addrs) console.log(`  Arkadaşlar : http://${a}:${PORT}`);
    if (addrs.length === 0) console.log('  (Ağ adresi bulunamadı - WiFi açık mı?)');
    console.log(`\n  ${DECK.length} kart yüklendi. Kapatmak için Ctrl+C.\n`);
});
