/**
 * 4 oyunculu tam oyun simülasyonu.
 *   node test/oyun.test.js                 -> Node sunucusunu kendi başlatır
 *   TABU_BASE=http://127.0.0.1:8080 node test/oyun.test.js
 *                                          -> zaten çalışan bir sunucuya karşı koşar
 *                                             (Android'deki Java sunucusunu da böyle doğruluyoruz)
 */
const http = require('http');
const path = require('path');
const { spawn } = require('child_process');

const EXTERNAL = process.env.TABU_BASE || '';
const PORT = 3777;
const BASE = EXTERNAL || `http://127.0.0.1:${PORT}`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

let fails = 0;
const check = (cond, msg) => {
    console.log((cond ? '  \x1b[32m✓\x1b[0m ' : '  \x1b[31m✗ FAIL\x1b[0m ') + msg);
    if (!cond) fails++;
};

class Client {
    constructor(name) { this.name = name; this.pid = ''; this.view = null; }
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
    drop() { this.req.destroy(); }
    async act(type, payload = {}) {
        const body = new URLSearchParams({ pid: this.pid, type });
        for (const [k, v] of Object.entries(payload)) body.set(k, String(v));
        const res = await fetch(`${BASE}/api/action`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
            body: body.toString(),
        });
        await wait(60);
        return res.json();
    }
}

async function main() {
    const [ali, ayse, can, deniz] = ['Ali', 'Ayşe', 'Can', 'Deniz'].map((n) => new Client(n));
    for (const c of [ali, ayse, can, deniz]) { await c.connect(); await wait(80); }

    console.log('\n\x1b[1m[Lobi]\x1b[0m');
    check(ali.view.players.length === 4, '4 oyuncu odada');
    check(ali.view.you.isHost, 'ilk giren kurucu oldu');
    check(ali.view.you.team === 'A' && ayse.view.you.team === 'B', 'takımlar A/B/A/B dağıldı');
    check(can.view.you.team === 'A' && deniz.view.you.team === 'B', 'diğer ikisi de doğru takımda');
    check(!!ali.view.joinUrl, 'lobide davet adresi geliyor: ' + ali.view.joinUrl);
    check(!!(await ayse.act('start')).error, 'kurucu olmayan oyunu başlatamıyor');

    await ali.act('setSettings', { turnSeconds: 45, passLimit: 2, targetRounds: 2 });
    check(ali.view.settings.turnSeconds === 45 && ali.view.settings.passLimit === 2, 'ayarlar kaydedildi');

    console.log('\n\x1b[1m[Oyun başlıyor]\x1b[0m');
    await ali.act('start');
    check(ali.view.phase === 'ready', 'hazırlık ekranına geçildi');
    check(ali.view.activeTeam === 'A' && ali.view.narrator.name === 'Ali', 'ilk el A takımında, anlatan Ali');
    check(ali.view.totalTurns === 4, 'toplam 4 el (takım başına 2)');
    check(!!(await ayse.act('begin')).error, 'eli sadece anlatan başlatabiliyor');

    console.log('\n\x1b[1m[Kelime gizliliği]\x1b[0m');
    await ali.act('begin');
    check(ali.view.phase === 'playing', 'el başladı');
    check(!!ali.view.card && !!ali.view.card.kelime, 'anlatan kelimeyi görüyor');
    check(ali.view.card.yasakli.length === 5, 'kartta 5 yasaklı kelime var');
    check(can.view.card === null, 'TAHMİNCİ kelimeyi göremiyor');
    check(can.view.log === null, 'tahminci oynanmış kelimeleri de göremiyor');
    check(!!ayse.view.card, 'karşı takım (denetçi) kelimeyi görüyor');

    console.log('\n\x1b[1m[Puanlama]\x1b[0m');
    check(!!(await can.act('dogru')).error, 'tahminci "doğru" basamıyor');
    check(!!(await ali.act('tabu')).error, 'anlatan kendi tabusunu basamıyor');

    const ilk = ali.view.card.kelime;
    await ali.act('dogru');
    check(ali.view.card.kelime !== ilk, 'doğru sonrası yeni kelime geldi');
    check(ali.view.scores.A === 1, 'doğru = +1');
    await ayse.act('tabu');
    check(ali.view.scores.A === 0, 'karşı takımın tabusu = -1');
    await ali.act('pas');
    await ali.act('pas');
    check(ali.view.passesUsed === 2, '2 pas kullanıldı');
    check(!!(await ali.act('pas')).error, 'pas limiti aşılamıyor');
    check(ali.view.scores.A === 0, 'pas puan değiştirmiyor');
    await ali.act('dogru');
    check(ali.view.scores.A === 1, 'skor tekrar +1');

    console.log('\n\x1b[1m[El özeti ve düzeltme]\x1b[0m');
    await ali.act('bitir');
    check(ali.view.phase === 'summary', 'el özetine geçildi');
    check(ali.view.lastTurn.log.length === 5, 'özette 5 kelime var');
    check(deniz.view.lastTurn.log.length === 5, 'özeti herkes görüyor');

    const idx = ali.view.lastTurn.log.findIndex((e) => e.sonuc === 'pas');
    await ali.act('duzelt', { index: idx });
    check(ali.view.lastTurn.log[idx].sonuc === 'dogru' && ali.view.scores.A === 2, 'pas → doğru, skor arttı');
    await ali.act('duzelt', { index: idx });
    check(ali.view.lastTurn.log[idx].sonuc === 'tabu' && ali.view.scores.A === 0, 'doğru → tabu, skor düştü');
    await ali.act('duzelt', { index: idx });
    check(ali.view.lastTurn.log[idx].sonuc === 'pas' && ali.view.scores.A === 1, 'tabu → pas, skor geri geldi');
    check(!!(await ayse.act('duzelt', { index: 0 })).error, 'karşı takım düzeltme yapamıyor');

    console.log('\n\x1b[1m[Sıra ve anlatan dönüşümü]\x1b[0m');
    await ali.act('sonraki');
    check(ali.view.activeTeam === 'B' && ali.view.narrator.name === 'Ayşe', '2. el B takımında, anlatan Ayşe');
    await ayse.act('begin'); await ayse.act('dogru'); await ayse.act('bitir'); await ayse.act('sonraki');
    check(ali.view.scores.B === 1, 'B takımı puan aldı');
    check(ali.view.narrator.name === 'Can', '3. elde A takımının 2. üyesi anlatıyor');
    await can.act('begin'); await can.act('dogru'); await can.act('bitir'); await can.act('sonraki');
    check(ali.view.narrator.name === 'Deniz', '4. elde B takımının 2. üyesi anlatıyor');

    console.log('\n\x1b[1m[Bağlantı kopması]\x1b[0m');
    const eskiPid = ayse.pid;
    ayse.drop();
    await wait(400);
    check(ali.view.players.find((p) => p.id === eskiPid).connected === false, 'kopan oyuncu çevrimdışı işaretlendi');
    check(ali.view.players.length === 4, 'oyun sırasında listeden silinmedi');
    await ayse.connect();
    await wait(400);
    check(ayse.pid === eskiPid && ayse.view.you.team === 'B', 'aynı kimlik ve takımla geri döndü');

    console.log('\n\x1b[1m[Süre dolunca otomatik bitiş]\x1b[0m');
    await deniz.act('begin');
    const kalan = deniz.view.endsAt - deniz.view.serverNow;
    check(kalan > 43000 && kalan <= 45000, `sayaç 45 sn'ye ayarlandı (${Math.round(kalan / 1000)} sn)`);
    console.log('  \x1b[2m45 sn bekleniyor…\x1b[0m');
    await wait(46000);
    check(deniz.view.phase === 'summary', 'süre dolunca el otomatik bitti');
    check(!deniz.view.card, 'süre dolunca kelime gizlendi');
    await deniz.act('sonraki');

    console.log('\n\x1b[1m[Oyun sonu]\x1b[0m');
    check(ali.view.phase === 'gameover', 'oyun bitti');
    check(ali.view.allTurns.length === 4, 'tüm eller kayıtlı');
    check(!!(await ayse.act('yeniOyun')).error, 'kurucu olmayan yeni oyun kuramıyor');
    await ali.act('yeniOyun');
    check(ali.view.phase === 'lobby' && ali.view.scores.A === 0 && ali.view.scores.B === 0,
        'yeni oyun: lobiye dönüldü, skorlar sıfırlandı');
    check(ali.view.players.length === 4, 'oyuncular korundu');
    check(!!(await ali.act('bilinmeyen_islem')).error, 'bilinmeyen işlem reddedildi');

    console.log('\n\x1b[1m[Statik dosyalar]\x1b[0m');
    for (const [p, type] of [['/', 'text/html'], ['/app.js', 'javascript'], ['/style.css', 'text/css']]) {
        const r = await fetch(BASE + p);
        check(r.ok && (r.headers.get('content-type') || '').includes(type), `${p} sunuluyor (${r.status})`);
    }
    check((await fetch(BASE + '/yok.txt')).status === 404, 'olmayan dosya 404 veriyor');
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
    console.log(`\nHedef sunucu: ${BASE}${EXTERNAL ? ' (dışarıdan)' : ' (Node, test tarafından başlatıldı)'}`);
    try {
        await main();
    } catch (err) {
        console.error('\n\x1b[31mTest çalışırken hata:\x1b[0m', err.message);
        fails++;
    }
    console.log(fails === 0
        ? '\n\x1b[32m✅ TÜM TESTLER GEÇTİ\x1b[0m\n'
        : `\n\x1b[31m❌ ${fails} test başarısız\x1b[0m\n`);
    if (server) server.kill();
    process.exit(fails ? 1 : 0);
})();
