/**
 * Surec olurse oyun kaldigi yerden devam ediyor mu?
 *
 * Android, bellek sikistiginda on planda calisan bir servisi bile
 * oldurebiliyor (bazi ureticilerin pil yoneticileri daha da saldirgan) ve
 * servis START_STICKY ile geri geliyor. Durum saklanmasaydi oyunun ortasinda
 * skorlar sifirlanirdi. Bu test sunucuyu gercekten SIGKILL ile oldurup geri
 * baslatiyor ve oyunun korundugunu dogruluyor.
 *
 *   node tabu-android/tools/kalicilik.test.js
 */
const http = require('http');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn, spawnSync } = require('child_process');

const REPO = path.resolve(__dirname, '..', '..');
const PORT = 8123;
const BASE = `http://127.0.0.1:${PORT}`;
const OUT = fs.mkdtempSync(path.join(os.tmpdir(), 'tabu-kalicilik-'));
const CLASSES = path.join(OUT, 'classes');
const STATE = path.join(OUT, 'oyun-durumu.json');

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let fails = 0;
const check = (cond, msg) => {
    console.log((cond ? '  \x1b[32m✓\x1b[0m ' : '  \x1b[31m✗ FAIL\x1b[0m ') + msg);
    if (!cond) fails++;
};

class Client {
    constructor(name, pid = '') { this.name = name; this.pid = pid; this.view = null; }
    connect() {
        return new Promise((resolve, reject) => {
            const q = new URLSearchParams({ pid: this.pid, name: this.name });
            this.req = http.get(`${BASE}/api/stream?${q}`, (res) => {
                let buf = '';
                res.setEncoding('utf8');
                res.on('data', (chunk) => {
                    buf += chunk;
                    let i;
                    while ((i = buf.indexOf('\n\n')) >= 0) {
                        const raw = buf.slice(0, i);
                        buf = buf.slice(i + 2);
                        const line = raw.split('\n').find((l) => l.startsWith('data: '));
                        if (!line) continue;
                        const payload = JSON.parse(line.slice(6));
                        if (raw.includes('event: hello')) { this.pid = payload.id; resolve(); }
                        else this.view = payload;
                    }
                });
            });
            this.req.on('error', reject);
        });
    }
    drop() { try { this.req.destroy(); } catch { /* zaten kapali */ } }
    async until(pred, timeoutMs = 10000) {
        const deadline = Date.now() + timeoutMs;
        while (Date.now() < deadline) {
            try { if (this.view && pred(this.view)) return true; } catch { /* bekle */ }
            await wait(50);
        }
        return false;
    }
    async act(type, payload = {}) {
        const body = new URLSearchParams({ pid: this.pid, type });
        for (const [k, v] of Object.entries(payload)) body.set(k, String(v));
        const res = await fetch(`${BASE}/api/action`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
            body: body.toString(),
        });
        return res.json();
    }
}

function derle() {
    const core = path.join(REPO, 'tabu-android/app/src/main/java/com/anteplizeki/tabu/core');
    const sources = fs.readdirSync(core).filter((f) => f.endsWith('.java')).map((f) => path.join(core, f));
    sources.push(path.join(REPO, 'tabu-android/tools/DesktopMain.java'));
    const r = spawnSync('javac', ['-d', CLASSES, ...sources], { encoding: 'utf8' });
    if (r.status !== 0) {
        console.error(r.stderr);
        throw new Error('javac basarisiz');
    }
}

function sunucuBaslat() {
    const p = spawn('java', ['-cp', CLASSES, 'DesktopMain', path.join(REPO, 'tabu'), String(PORT), STATE],
        { stdio: 'ignore' });
    return p;
}

async function hazirOlanaKadar(timeoutMs = 15000) {
    const deadline = Date.now() + timeoutMs;
    while (Date.now() < deadline) {
        try {
            const r = await fetch(BASE + '/', { signal: AbortSignal.timeout(1000) });
            if (r.ok) return true;
        } catch { /* henuz yok */ }
        await wait(200);
    }
    return false;
}

(async () => {
    let server = null;
    try {
        derle();

        console.log('\n\x1b[1m[Oyun kuruluyor]\x1b[0m');
        server = sunucuBaslat();
        check(await hazirOlanaKadar(), 'sunucu ayaga kalkti');

        const isimler = ['Ali', 'Ayşe', 'Can', 'Deniz'];
        let [ali, ayse, can, deniz] = isimler.map((n) => new Client(n));
        for (const c of [ali, ayse, can, deniz]) await c.connect();
        for (const c of [ali, ayse, can, deniz]) await c.until((v) => v.players.length === 4);

        await ali.act('setSettings', { turnSeconds: 120, passLimit: 3, targetRounds: 2 });
        await ali.act('start');
        await ali.until((v) => v.phase === 'ready');
        await ali.act('begin');
        await ali.until((v) => v.phase === 'playing' && !!v.card);
        await ali.act('dogru');
        await ali.act('dogru');
        check(await ali.until((v) => v.scores.A === 2), 'oyun ortasinda skor A=2');

        const kimlikler = [ali, ayse, can, deniz].map((c) => c.pid);
        const oncekiTur = ali.view.turnNo;
        const oncekiAnlatan = ali.view.narrator.name;

        console.log('\n\x1b[1m[Surec oldurulüyor (SIGKILL)]\x1b[0m');
        check(fs.existsSync(STATE), 'durum dosyasi diske yazilmis');
        for (const c of [ali, ayse, can, deniz]) c.drop();
        server.kill('SIGKILL');
        await wait(600);
        let ulasilabilir = true;
        try { await fetch(BASE + '/', { signal: AbortSignal.timeout(800) }); } catch { ulasilabilir = false; }
        check(!ulasilabilir, 'sunucu gercekten oldu');

        console.log('\n\x1b[1m[Servis geri geliyor]\x1b[0m');
        server = sunucuBaslat();
        check(await hazirOlanaKadar(), 'sunucu yeniden ayaga kalkti');

        // Tarayicidaki EventSource gibi, ayni kimlikle yeniden baglaniyoruz.
        [ali, ayse, can, deniz] = isimler.map((n, i) => new Client(n, kimlikler[i]));
        for (const c of [ali, ayse, can, deniz]) await c.connect();
        check(await ali.until((v) => v.players.length === 4), '4 oyuncu da geri dondu');

        console.log('\n\x1b[1m[Oyun korundu mu]\x1b[0m');
        check(ali.view.scores.A === 2, `skor korundu (A=${ali.view.scores.A})`);
        check(ali.view.phase === 'playing' || ali.view.phase === 'summary',
            `oyun devam ediyor (${ali.view.phase})`);
        check(ali.view.turnNo === oncekiTur, 'el sirasi korundu');
        check(ali.view.narrator.name === oncekiAnlatan, 'anlatan korundu: ' + ali.view.narrator.name);
        check(ali.view.you.isHost, 'kurucu hala Ali');
        check(ali.view.you.team === 'A' && ayse.view.you.team === 'B', 'takimlar korundu');
        check(ali.view.settings.targetRounds === 2, 'ayarlar korundu');

        console.log('\n\x1b[1m[Oyun oynanmaya devam ediyor]\x1b[0m');
        await ali.act('bitir');
        check(await ali.until((v) => v.phase === 'summary'), 'el bitirilebiliyor');
        await ali.act('sonraki');
        check(await ali.until((v) => v.activeTeam === 'B'), 'sonraki ele gecilebiliyor');
    } catch (err) {
        console.error('\n\x1b[31mTest hatasi:\x1b[0m', err.message);
        fails++;
    } finally {
        if (server) server.kill('SIGKILL');
        fs.rmSync(OUT, { recursive: true, force: true });
    }

    console.log(fails === 0
        ? '\n\x1b[32m✅ KALICILIK TESTI GECTI\x1b[0m\n'
        : `\n\x1b[31m❌ ${fails} kontrol basarisiz\x1b[0m\n`);
    process.exit(fails ? 1 : 0);
})();
