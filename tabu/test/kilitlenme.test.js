/**
 * Oyun kilitlenebiliyor mu?
 *
 * Gercek oyunda yasandi: anlatan olarak secilen oyuncu cevrimdisi kaldi,
 * kimsenin ekraninda "Basla" butonu cikmadi ve oyun ilerleyemedi.
 * Bu test o senaryolari zorluyor.
 *
 *   node tabu/test/kilitlenme.test.js
 *   TABU_BASE=http://127.0.0.1:8080 node tabu/test/kilitlenme.test.js
 */
const http = require('http');
const path = require('path');
const { spawn } = require('child_process');

const EXTERNAL = process.env.TABU_BASE || '';
const PORT = 3778;
const BASE = EXTERNAL || `http://127.0.0.1:${PORT}`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

let fails = 0;
const check = (cond, msg) => {
    console.log((cond ? '  \x1b[32m✓\x1b[0m ' : '  \x1b[31m✗ FAIL\x1b[0m ') + msg);
    if (!cond) fails++;
};

class Client {
    constructor(name, pid = '') {
        this.name = name;
        this.pid = pid;
        this.view = null;
        this.kapatildi = false;
    }
    connect() {
        this.kapatildi = false;
        return new Promise((resolve, reject) => {
            let cozuldu = false;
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
                        if (raw.includes('event: hello')) { this.pid = payload.id; cozuldu = true; resolve(); }
                        else this.view = payload;
                    }
                });
            });
            this.req.on('error', (e) => { if (!cozuldu) reject(e); });
        });
    }
    drop() { this.kapatildi = true; try { this.req.destroy(); } catch { /* kapali */ } }
    async until(pred, timeoutMs = 8000) {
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

async function dortKisiBasla() {
    const isimler = ['Ali', 'Betül', 'Can', 'Derya'];
    const cs = isimler.map((n) => new Client(n));
    for (const c of cs) await c.connect();
    for (const c of cs) await c.until((v) => v.players.length === 4);
    await cs[0].act('setSettings', { turnSeconds: 90, passLimit: 3, targetRounds: 3 });
    await cs[0].act('start');
    await cs[0].until((v) => v.phase === 'ready');
    return cs;
}

async function main() {
    console.log('\n\x1b[1m[1. Anlatan cevrimdisi kalirsa oyun kilitlenmemeli]\x1b[0m');
    {
        const [ali, betul, can, derya] = await dortKisiBasla();
        const anlatan = [ali, betul, can, derya].find((c) => c.view.you.role === 'anlatan');
        check(!!anlatan, 'bir anlatan secildi: ' + (anlatan && anlatan.name));

        anlatan.drop();
        await wait(500);

        const kalanlar = [ali, betul, can, derya].filter((c) => c !== anlatan);
        const yeniAnlatan = kalanlar.find((c) => c.view && c.view.you.role === 'anlatan');
        check(!!yeniAnlatan, 'anlatan gidince bagli bir oyuncu anlatan oluyor'
            + (yeniAnlatan ? ' (' + yeniAnlatan.name + ')' : ''));

        // Kurucu da gitmis olabilir; yetki bagli birine gecmeli.
        const kurucuVar = await kalanlar[0].until(
            (v) => v.players.some((p) => p.isHost && p.connected));
        check(kurucuVar, 'kurucu yetkisi bagli bir oyuncuya gecti');

        const r = await yeniAnlatan.act('begin');
        check(!r.error, 'yeni anlatan eli baslatabiliyor' + (r.error ? ' — ' + r.error : ''));
        check(await yeniAnlatan.until((v) => v.phase === 'playing'), 'oyun ilerledi');

        const kurucu = kalanlar.find((c) => c.view && c.view.you.isHost) || kalanlar[0];
        await kurucu.act('yeniOyun').catch(() => {});
        for (const c of kalanlar) c.drop();
    }

    console.log('\n\x1b[1m[2. Oyuncu yeni kimlikle donunce hayalet kalmamali]\x1b[0m');
    {
        const [ali, betul, can, derya] = await dortKisiBasla();
        const oncekiSayi = ali.view.players.length;

        // Betül tarayici hafizasini kaybetmis gibi: ayni isim, yeni kimlik.
        betul.drop();
        await wait(400);
        const betul2 = new Client('Betül');          // pid yok -> yeni kimlik
        await betul2.connect();
        await wait(400);

        check(await ali.until((v) => v.players.length === oncekiSayi),
            `oyuncu sayisi ayni kaldi (${ali.view.players.length}), hayalet olusmadi`);
        const cevrimdisi = ali.view.players.filter((p) => !p.connected);
        check(cevrimdisi.length === 0, 'cevrimdisi hayalet oyuncu yok');
        for (const c of [ali, betul2, can, derya]) c.drop();
        await ali.act('yeniOyun').catch(() => {});
    }

    console.log('\n\x1b[1m[3. Kurucunun her zaman cikis yolu olmali]\x1b[0m');
    {
        const [ali, betul, can, derya] = await dortKisiBasla();
        const kurucu = [ali, betul, can, derya].find((c) => c.view.you.isHost);
        const r = await kurucu.act('yeniOyun');
        check(!r.error, 'kurucu oyunun ortasinda lobiye donebiliyor'
            + (r.error ? ' — ' + r.error : ''));
        check(await kurucu.until((v) => v.phase === 'lobby'), 'lobiye donuldu');

        // Oyun sirasinda cevrimdisi kalan oyuncu listeden cikarilabilmeli.
        for (const c of [ali, betul, can, derya]) c.drop();
    }
}

let server = null;
if (!EXTERNAL) {
    server = spawn(process.execPath, [path.join(__dirname, '..', 'server.js')], {
        env: { ...process.env, PORT: String(PORT) },
        stdio: 'ignore',
    });
    process.on('exit', () => server && server.kill());
}

(async () => {
    await wait(EXTERNAL ? 100 : 800);
    console.log(`\nHedef sunucu: ${BASE}`);
    try {
        await main();
    } catch (err) {
        console.error('\n\x1b[31mTest hatasi:\x1b[0m', err.message);
        fails++;
    }
    console.log(fails === 0
        ? '\n\x1b[32m✅ KILITLENME TESTLERI GECTI\x1b[0m\n'
        : `\n\x1b[31m❌ ${fails} kontrol basarisiz\x1b[0m\n`);
    if (server) server.kill();
    process.exit(fails ? 1 : 0);
})();
