/**
 * Kelime oyunu surec olumunden sonra kaldigi yerden devam ediyor mu?
 * Tabu'dan farkli olarak burada tahta, raflar, torba ve puanlar var;
 * yarim yuklenirse oyun coker. Bu test onu zorluyor.
 *
 *   node tabu-android/tools/kelime-kalicilik.test.js
 */
const http = require('http');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn, spawnSync } = require('child_process');

const REPO = path.resolve(__dirname, '..', '..');
const PORT = Number(process.env.PORT) || 3782;
const BASE = `http://127.0.0.1:${PORT}`;
const OUT = fs.mkdtempSync(path.join(os.tmpdir(), 'kelime-kal-'));
const CLASSES = path.join(OUT, 'classes');
const STATE = path.join(OUT, 'durum.json');

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let fails = 0;
const check = (c, m) => { console.log((c ? '  \x1b[32m✓\x1b[0m ' : '  \x1b[31m✗ FAIL\x1b[0m ') + m); if (!c) fails++; };
const kucuk = (c) => (c === 'İ' ? 'i' : c === 'I' ? 'ı' : c.toLowerCase());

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
                        const raw = buf.slice(0, i); buf = buf.slice(i + 2);
                        const line = raw.split('\n').find((l) => l.startsWith('data: '));
                        if (!line) continue;
                        const p = JSON.parse(line.slice(6));
                        if (raw.includes('event: hello')) { this.pid = p.id; resolve(); }
                        else this.view = p;
                    }
                });
            });
            this.req.on('error', reject);
        });
    }
    drop() { try { this.req.destroy(); } catch { /* kapali */ } }
    async until(pred, ms = 10000) {
        const son = Date.now() + ms;
        while (Date.now() < son) {
            try { if (this.view && pred(this.view)) return true; } catch { /* bekle */ }
            await wait(50);
        }
        return false;
    }
    async act(type, payload = {}) {
        const body = new URLSearchParams({ pid: this.pid, type });
        for (const [k, v] of Object.entries(payload)) body.set(k, String(v));
        const r = await fetch(`${BASE}/api/action`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
            body: body.toString(),
        });
        return r.json();
    }
}

function derle() {
    const core = path.join(REPO, 'tabu-android/app/src/main/java/com/anteplizeki/tabu/core');
    const src = fs.readdirSync(core).filter((f) => f.endsWith('.java')).map((f) => path.join(core, f));
    src.push(path.join(REPO, 'tabu-android/tools/DesktopMain.java'));
    const r = spawnSync('javac', ['-d', CLASSES, ...src], { encoding: 'utf8' });
    if (r.status !== 0) { console.error(r.stderr); throw new Error('javac basarisiz'); }
}
const baslat = () => spawn('java', ['-cp', CLASSES, 'DesktopMain', path.join(REPO, 'tabu'), String(PORT), STATE], { stdio: 'ignore' });

async function hazir(ms = 15000) {
    const son = Date.now() + ms;
    while (Date.now() < son) {
        try { if ((await fetch(BASE + '/', { signal: AbortSignal.timeout(1000) })).ok) return true; }
        catch { /* henuz yok */ }
        await wait(200);
    }
    return false;
}

(async () => {
    let server = null;
    try {
        derle();
        server = baslat();
        check(await hazir(), 'sunucu kalktı');

        console.log('\n\x1b[1m[Kelime oyunu kuruluyor]\x1b[0m');
        let a = new Client('Ali');
        let b = new Client('Betül');
        for (const c of [a, b]) await c.connect();
        for (const c of [a, b]) await c.until((v) => v.players.length === 2);

        const kurucu = a.view.you.isHost ? a : b;
        await kurucu.act('oyunSec', { oyun: 'kelime' });
        await kurucu.act('kelimeAyar', { tahtaBoyutu: 15, sozlukZorunlu: 0 });
        await kurucu.act('start');
        check(await a.until((v) => v.phase === 'kelime' && !!v.kelime), 'kelime oyunu başladı');

        const siradaki = a.view.kelime.benimSiram ? a : b;
        const el = siradaki.view.kelime.el;
        check(el.length === 7, 'rafta 7 harf var: ' + el);

        const hamle = `7,7,${kucuk(el[0])},0;7,8,${kucuk(el[1])},0`;
        const r = await siradaki.act('hamle', { yerlesimler: hamle });
        check(!r.error, 'hamle oynandı' + (r.error ? ' — ' + r.error : ''));
        await a.until((v) => v.kelime.tahta[7][7] !== '.');

        const oncekiTahta = a.view.kelime.tahta.join('|');
        const oncekiPuanlar = a.view.kelime.oyuncular.map((o) => o.ad + ':' + o.puan).join(',');
        const oncekiSira = a.view.kelime.siradaki;
        const oncekiTorba = a.view.kelime.torba;
        const kimlikler = [a.pid, b.pid];
        const beklenenEl = b.view.kelime.el;

        console.log('\x1b[2m  tahta: 2 harf, puanlar: ' + oncekiPuanlar + ', torba: ' + oncekiTorba + '\x1b[0m');

        console.log('\n\x1b[1m[Süreç öldürülüyor]\x1b[0m');
        check(fs.existsSync(STATE), 'durum diske yazılmış');
        a.drop(); b.drop();
        server.kill('SIGKILL');
        await wait(700);

        console.log('\n\x1b[1m[Geri geliyor]\x1b[0m');
        server = baslat();
        check(await hazir(), 'sunucu yeniden kalktı');
        a = new Client('Ali', kimlikler[0]);
        b = new Client('Betül', kimlikler[1]);
        for (const c of [a, b]) await c.connect();
        check(await a.until((v) => v.phase === 'kelime' && !!v.kelime), 'kelime oyunu geri yüklendi');
        await b.until((v) => v.phase === 'kelime' && !!v.kelime);

        console.log('\n\x1b[1m[Oyun korundu mu]\x1b[0m');
        check(a.view.kelime.tahta.join('|') === oncekiTahta, 'tahta aynı');
        check(a.view.kelime.oyuncular.map((o) => o.ad + ':' + o.puan).join(',') === oncekiPuanlar,
            'puanlar aynı: ' + a.view.kelime.oyuncular.map((o) => o.ad + ':' + o.puan).join(','));
        check(a.view.kelime.siradaki === oncekiSira, 'sıra aynı oyuncuda');
        check(a.view.kelime.torba === oncekiTorba, 'torba aynı (' + a.view.kelime.torba + ')');
        check(b.view.kelime.el === beklenenEl, 'oyuncunun rafı korundu: ' + b.view.kelime.el);

        console.log('\n\x1b[1m[Oyun devam edebiliyor]\x1b[0m');
        const sira2 = a.view.kelime.benimSiram ? a : b;
        const el2 = sira2.view.kelime.el;
        const r2 = await sira2.act('hamle', { yerlesimler: `8,7,${kucuk(el2[0])},0` });
        check(!r2.error, 'kaldığı yerden hamle yapılabiliyor' + (r2.error ? ' — ' + r2.error : ''));
        a.drop(); b.drop();
    } catch (err) {
        console.error('\n\x1b[31mTest hatasi:\x1b[0m', err.message);
        fails++;
    } finally {
        if (server) server.kill('SIGKILL');
        fs.rmSync(OUT, { recursive: true, force: true });
    }
    console.log(fails === 0
        ? '\n\x1b[32m✅ KELİME OYUNU KALICILIK TESTİ GEÇTİ\x1b[0m\n'
        : `\n\x1b[31m❌ ${fails} kontrol başarısız\x1b[0m\n`);
    process.exit(fails ? 1 : 0);
})();
