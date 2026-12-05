/**
 * Oyunu gercek arayuzden, dort tarayici ile bastan sona oynar.
 *
 * Sunucu API testleri mantigi dogruluyor ama arayuzdeki bir eksigi
 * yakalayamaz: gercek oyunda anlatan cevrimdisi kalinca hic kimsenin
 * ekraninda "Basla" butonu cikmadi ve oyun kilitlendi. Bu betik ekrana
 * bakarak oynuyor, o tur hatalar icin.
 *
 *   node tabu-android/tools/arayuz.test.js
 */

const { chromium } = require('playwright');
const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');

const PORT = Number(process.env.PORT) || 3779;
const BASE = `http://127.0.0.1:${PORT}`;
const SHOTS = process.env.SHOTS || path.join(__dirname, 'ekranlar');
fs.mkdirSync(SHOTS, { recursive: true });

// Her kosu temiz bir sunucuyla baslar; onceki oyunun durumu sizmasin.
const server = spawn(process.execPath, [path.join(__dirname, '..', '..', 'tabu', 'server.js')], {
    env: { ...process.env, PORT: String(PORT) },
    stdio: 'ignore',
});
process.on('exit', () => server.kill());

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let fails = 0;
const check = (c, m) => { console.log((c ? '  ✓ ' : '  ✗ FAIL ') + m); if (!c) fails++; };
const hatalar = [];

async function oyuncuAc(browser, isim) {
    const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
    const page = await ctx.newPage();
    page.on('pageerror', (e) => hatalar.push(`${isim}: ${e.message}`));
    page.on('console', (m) => { if (m.type() === 'error') hatalar.push(`${isim} konsol: ${m.text()}`); });
    await page.goto(BASE);
    await page.fill('#nameInput', isim);
    await page.click('[data-act="join"]');
    await page.waitForSelector('text=Odaya davet', { timeout: 10000 });
    return { isim, ctx, page };
}

/** Ekranda gorunen rolu metinden anla. */
async function rol(p) {
    const t = await p.page.textContent('#app');
    if (t.includes('Hazır olunca başlat') || t.includes('✓ Doğru')) return 'anlatan';
    if (t.includes('Dinle ve tahmin et') || t.includes('sen tahmin edeceksin')) return 'tahminci';
    if (t.includes('denetçisin') || t.includes('Denetçisin')) return 'denetci';
    return '?';
}

async function gorunuyorMu(p, secici) {
    return (await p.page.locator(secici).count()) > 0;
}

(async () => {
    await wait(1000);
    const browser = await chromium.launch();
    const oyuncular = [];
    try {
        console.log('\n[Lobi]');
        for (const isim of ['Tuğrul', 'Betül', 'Mert', 'Zeynep']) {
            oyuncular.push(await oyuncuAc(browser, isim));
            await wait(200);
        }
        const [t, b, m, z] = oyuncular;
        await wait(600);
        check((await t.page.textContent('#app')).includes('Oyuncular (4)'), '4 oyuncu lobide');
        check(await gorunuyorMu(t, '[data-act="start"]'), 'kurucuda başlat butonu var');
        check(!(await gorunuyorMu(b, '[data-act="start"]')), 'kurucu olmayanda başlat butonu yok');

        const adres = await t.page.textContent('.url');
        check(/^http:\/\/[\d.]+:\d+$/.test(adres.trim()), 'davet adresi gösteriliyor: ' + adres.trim());

        // Ayar ekranini da arayuzden kullan: takim basina 2 el (toplam 4).
        await t.page.fill('#setRounds', '2');
        await t.page.click('[data-act="saveSettings"]');
        await wait(600);
        check((await b.page.textContent('#app')).includes('takım başına 2 el'),
            'kurucunun ayarı diğer oyunculara yansıdı');

        console.log('\n[Oyun başlıyor]');
        await t.page.click('[data-act="start"]');
        await wait(800);

        for (let el = 1; el <= 4; el++) {
            console.log(`\n[${el}. el]`);
            const roller = {};
            for (const p of oyuncular) roller[p.isim] = await rol(p);
            const anlatan = oyuncular.find((p) => roller[p.isim] === 'anlatan');
            const tahminciler = oyuncular.filter((p) => roller[p.isim] === 'tahminci');
            const denetciler = oyuncular.filter((p) => roller[p.isim] === 'denetci');

            check(!!anlatan, `anlatan var: ${anlatan ? anlatan.isim : 'YOK'}`);
            check(tahminciler.length === 1, `1 tahminci var (${tahminciler.map((p) => p.isim)})`);
            check(denetciler.length === 2, `2 denetçi var (${denetciler.map((p) => p.isim)})`);
            if (!anlatan) break;

            await anlatan.page.click('[data-act="begin"]');
            await wait(700);

            // Kelime gizliligi: tahminci gormemeli, denetci gormeli
            check(await gorunuyorMu(anlatan, '.wordcard'), 'anlatan kelimeyi görüyor');
            check(!(await gorunuyorMu(tahminciler[0], '.wordcard')), 'tahminci kelimeyi GÖRMÜYOR');
            check(await gorunuyorMu(denetciler[0], '.wordcard'), 'denetçi kelimeyi görüyor');

            if (el === 1) {
                await anlatan.page.screenshot({ path: `${SHOTS}/el1-anlatan.png` });
                await tahminciler[0].page.screenshot({ path: `${SHOTS}/el1-tahminci.png` });
                await denetciler[0].page.screenshot({ path: `${SHOTS}/el1-denetci.png` });
            }

            const kelime = await anlatan.page.textContent('.wordcard .word');
            await anlatan.page.click('[data-act="dogru"]');
            await wait(400);
            const yeni = await anlatan.page.textContent('.wordcard .word');
            check(kelime !== yeni, 'doğru sonrası kelime değişti');

            await denetciler[0].page.click('[data-act="tabu"]');
            await wait(400);
            await anlatan.page.click('[data-act="pas"]');
            await wait(400);
            await anlatan.page.click('[data-act="dogru"]');
            await wait(400);

            await anlatan.page.click('[data-act="bitir"]');
            await wait(700);

            check(await gorunuyorMu(anlatan, '[data-act="sonraki"]'), 'özet ekranında devam butonu var');
            check((await tahminciler[0].page.textContent('#app')).includes('El bitti'), 'özeti herkes görüyor');
            if (el === 1) await anlatan.page.screenshot({ path: `${SHOTS}/el1-ozet.png` });

            // Yanlis isaretlemeyi duzelt
            const ilkSonuc = await anlatan.page.textContent('.log .item .r');
            await anlatan.page.click('.log .item');
            await wait(400);
            const yeniSonuc = await anlatan.page.textContent('.log .item .r');
            check(ilkSonuc !== yeniSonuc, `özet düzeltilebiliyor (${ilkSonuc} → ${yeniSonuc})`);
            await anlatan.page.click('.log .item');
            await wait(300);
            await anlatan.page.click('.log .item');
            await wait(300);

            await anlatan.page.click('[data-act="sonraki"]');
            await wait(800);
        }

        console.log('\n[Oyun sonu]');
        const son = await oyuncular[0].page.textContent('#app');
        check(son.includes('kazandı') || son.includes('Berabere'), 'oyun sonu ekranı geldi');
        check(son.includes('Oynanan eller'), 'tüm eller listeleniyor');
        for (const p of oyuncular.slice(1)) {
            check((await p.page.textContent('#app')).includes('kazandı')
                || (await p.page.textContent('#app')).includes('Berabere'),
                `${p.isim} da sonucu görüyor`);
        }
        await oyuncular[0].page.screenshot({ path: `${SHOTS}/oyun-sonu.png` });

        console.log('\n[Anlatan ekranı kapatırsa oyun kilitleniyor mu]');
        await oyuncular[0].page.click('[data-act="yeniOyun"]');
        await wait(600);
        await oyuncular[0].page.click('[data-act="start"]');
        await wait(800);
        let anlatan2 = null;
        for (const p of oyuncular) if (await rol(p) === 'anlatan') anlatan2 = p;
        check(!!anlatan2, 'yeni oyunda anlatan var: ' + (anlatan2 && anlatan2.isim));

        await anlatan2.ctx.close();                    // anlatan telefonu kapattı
        oyuncular.splice(oyuncular.indexOf(anlatan2), 1);
        await wait(1500);

        let yeniAnlatan = null;
        for (const p of oyuncular) if (await rol(p) === 'anlatan') yeniAnlatan = p;
        check(!!yeniAnlatan, 'anlatan gidince başkası anlatan oldu: ' + (yeniAnlatan && yeniAnlatan.isim));
        check(yeniAnlatan && await gorunuyorMu(yeniAnlatan, '[data-act="begin"]'),
            'yeni anlatanda BAŞLA butonu çıktı');
        await oyuncular[0].page.screenshot({ path: `${SHOTS}/anlatan-koptu.png` });

        if (yeniAnlatan) {
            await yeniAnlatan.page.click('[data-act="begin"]');
            await wait(700);
            check(await gorunuyorMu(yeniAnlatan, '.wordcard'), 'oyun kilitlenmeden devam etti');
        }
    } catch (err) {
        console.error('  ✗ Oynarken hata:', err.message);
        fails++;
    } finally {
        console.log('\n[Sayfa hataları]');
        check(hatalar.length === 0, hatalar.length ? 'JS hatası var:\n    ' + hatalar.join('\n    ') : 'hiç JS hatası yok');
        await browser.close();
        server.kill();
    }
    console.log(fails === 0 ? '\n✅ OYUN BAŞTAN SONA OYNANDI, SORUN YOK\n' : `\n❌ ${fails} sorun\n`);
    process.exit(fails ? 1 : 0);
})();
