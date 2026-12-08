/**
 * Kelime oyununu gercek tarayicidan, yatay ekranda oynar.
 *
 *   node tabu-android/tools/kelime-arayuz.test.js
 *
 * Sunucuyu kendisi baslatir (Java cekirdegi; kelime oyunu yalniz orada var).
 */
const { chromium } = require('playwright');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn, spawnSync } = require('child_process');

const REPO = path.resolve(__dirname, '..', '..');
const PORT = Number(process.env.PORT) || 3781;
const BASE = `http://127.0.0.1:${PORT}`;
const SHOTS = process.env.SHOTS || path.join(__dirname, 'ekranlar');
const OUT = fs.mkdtempSync(path.join(os.tmpdir(), 'kelime-ui-'));
fs.mkdirSync(SHOTS, { recursive: true });

const YATAY = { width: 844, height: 390 };
const DIKEY = { width: 390, height: 844 };
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let fails = 0;
const check = (c, m) => { console.log((c ? '  ✓ ' : '  ✗ FAIL ') + m); if (!c) fails++; };
const hatalar = [];

function derleVeBaslat() {
    const core = path.join(REPO, 'tabu-android/app/src/main/java/com/anteplizeki/tabu/core');
    const kaynaklar = fs.readdirSync(core).filter((f) => f.endsWith('.java')).map((f) => path.join(core, f));
    kaynaklar.push(path.join(REPO, 'tabu-android/tools/DesktopMain.java'));
    const r = spawnSync('javac', ['-d', path.join(OUT, 'classes'), ...kaynaklar], { encoding: 'utf8' });
    if (r.status !== 0) { console.error(r.stderr); throw new Error('javac basarisiz'); }
    return spawn('java', ['-cp', path.join(OUT, 'classes'), 'DesktopMain',
        path.join(REPO, 'tabu'), String(PORT)], { stdio: 'ignore' });
}

async function oyuncuAc(browser, isim) {
    const ctx = await browser.newContext({ viewport: YATAY });
    const page = await ctx.newPage();
    page.on('pageerror', (e) => hatalar.push(`${isim}: ${e.message}`));
    page.on('console', (m) => { if (m.type() === 'error') hatalar.push(`${isim} konsol: ${m.text()}`); });
    await page.goto(BASE);
    await page.fill('#nameInput', isim);
    await page.click('[data-act="join"]');
    await page.waitForSelector('text=Odaya davet', { timeout: 10000 });
    return { isim, ctx, page };
}

(async () => {
    const server = derleVeBaslat();
    let browser = null;
    try {
        await wait(2500);
        browser = await chromium.launch();

        console.log('\n[Lobi: oyun seçimi]');
        const a = await oyuncuAc(browser, 'Ali');
        const b = await oyuncuAc(browser, 'Betül');
        await wait(600);
        check(await a.page.locator('[data-act="oyunSec"][data-oyun="kelime"]').count() > 0,
            'lobide Kelime Oyunu seçeneği var');

        await a.page.click('[data-act="oyunSec"][data-oyun="kelime"]');
        await wait(500);
        check((await b.page.textContent('#app')).includes('Kelime Oyunu'),
            'seçim diğer oyuncuya yansıdı');
        check(!(await a.page.textContent('#app')).includes('Takımın'),
            'kelime oyununda takım seçimi gizlendi');

        // Tahta kucult ve sozlugu kapat: test herhangi bir harfle hamle yapabilsin.
        await a.page.click('[data-act="klAyar"][data-boyut="11"]');
        await wait(300);
        await a.page.click('[data-act="klAyar"][data-sozluk="0"]');
        await wait(400);
        check((await a.page.textContent('#app')).includes('11×11'), '11×11 tahta seçildi');

        console.log('\n[Oyun başlıyor]');
        await a.page.click('[data-act="start"]');
        await wait(900);

        check(await a.page.locator('.kl-tahta').count() > 0, 'tahta çizildi');
        check(await a.page.locator('.kl-kare').count() === 121, '11×11 = 121 kare var');
        check(await a.page.locator('.kl-tas').count() === 7, 'rafta 7 taş var');
        await a.page.screenshot({ path: `${SHOTS}/kelime-yatay.png` });

        console.log('\n[Gizlilik]');
        const aEl = await a.page.locator('.kl-tas').allTextContents();
        const bEl = await b.page.locator('.kl-tas').allTextContents();
        check(aEl.join('') !== bEl.join(''), 'iki oyuncunun harfleri farklı');
        const bSayfa = await b.page.content();
        const aHarfler = aEl.map((t) => t.trim().charAt(0)).join('');
        check(aHarfler.length === 7, 'raf okunabiliyor: ' + aHarfler);

        console.log('\n[Sıra kontrolü]');
        const aSirada = (await a.page.textContent('#app')).includes('Sıra sende');
        const bSirada = (await b.page.textContent('#app')).includes('Sıra sende');
        check(aSirada !== bSirada, 'sadece bir oyuncunun sırası');
        const siradaki = aSirada ? a : b;
        const bekleyen = aSirada ? b : a;
        check(await bekleyen.page.locator('[data-act="klOnayla"]:not([disabled])').count() === 0,
            'sırası olmayanın onayla butonu kapalı');

        console.log('\n[Hamle yapma]');
        const orta = 5;                       // 11x11 merkez
        const kareSec = (r, c) => `[data-act="klKare"][data-r="${r}"][data-c="${c}"]`;
        // Joker olmayan iki tas sec (joker ★ gosterilir)
        const taslar = await siradaki.page.locator('.kl-tas').allTextContents();
        const normal = [];
        taslar.forEach((t, i) => { if (!t.includes('★')) normal.push(i); });
        check(normal.length >= 2, 'en az 2 normal taş var');

        await siradaki.page.locator('.kl-tas').nth(normal[0]).click();
        await wait(200);
        check(await siradaki.page.locator('.kl-tas.secili').count() === 1, 'taş seçildi');
        await siradaki.page.click(kareSec(orta, orta));
        await wait(300);
        check(await siradaki.page.locator('.kl-kare.yeni').count() === 1, 'taş merkeze kondu');

        await siradaki.page.locator('.kl-tas').nth(normal[1]).click();
        await wait(150);
        await siradaki.page.click(kareSec(orta, orta + 1));
        await wait(300);
        check(await siradaki.page.locator('.kl-kare.yeni').count() === 2, 'ikinci taş kondu');
        await siradaki.page.screenshot({ path: `${SHOTS}/kelime-hamle.png` });

        // Konan tasa dokununca geri alinmali
        await siradaki.page.click(kareSec(orta, orta + 1));
        await wait(250);
        check(await siradaki.page.locator('.kl-kare.yeni').count() === 1, 'konan taş geri alındı');
        await siradaki.page.locator('.kl-tas').nth(normal[1]).click();
        await siradaki.page.click(kareSec(orta, orta + 1));
        await wait(250);

        await siradaki.page.click('[data-act="klOnayla"]');
        await wait(900);
        check(await siradaki.page.locator('.kl-kare.dolu').count() === 2, 'hamle onaylandı, taşlar tahtada');
        check(await siradaki.page.locator('.kl-kare.yeni').count() === 0, 'bekleyen taş kalmadı');
        check((await bekleyen.page.textContent('#app')).includes('Sıra sende'), 'sıra diğerine geçti');
        check(await siradaki.page.locator('.kl-tas').count() === 7, 'raf 7 taşa tamamlandı');

        console.log('\n[Pas ve dikey ekran]');
        await bekleyen.page.click('[data-act="klPas"]');
        await wait(700);
        check((await siradaki.page.textContent('#app')).includes('Sıra sende'), 'pas sonrası sıra döndü');

        await siradaki.page.setViewportSize(DIKEY);
        await wait(500);
        check((await siradaki.page.textContent('#app')).includes('yan çevir'),
            'dikey tutunca çevirme uyarısı çıkıyor');
        await siradaki.page.screenshot({ path: `${SHOTS}/kelime-dikey.png` });
        await siradaki.page.setViewportSize(YATAY);
        await wait(500);
        check(await siradaki.page.locator('.kl-tahta').count() > 0, 'yatayda tahta geri geldi');
    } catch (err) {
        console.error('  ✗ Oynarken hata:', err.message);
        fails++;
    } finally {
        console.log('\n[Sayfa hataları]');
        check(hatalar.length === 0, hatalar.length ? 'JS hatası:\n    ' + hatalar.join('\n    ') : 'hiç JS hatası yok');
        if (browser) await browser.close();
        server.kill('SIGKILL');
        fs.rmSync(OUT, { recursive: true, force: true });
    }
    console.log(fails === 0 ? '\n✅ KELİME OYUNU ARAYÜZDEN OYNANDI\n' : `\n❌ ${fails} sorun\n`);
    process.exit(fails ? 1 : 0);
})();
