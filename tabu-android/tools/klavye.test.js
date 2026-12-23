/**
 * Yazarken ekran yenilenince odak dusuyor mu?
 *
 * Gercek kullanimda yasandi: giris ekraninda isim yazilamiyordu, klavye
 * surekli acilip kapaniyordu. Sebep, Android'de klavye acilinca tetiklenen
 * resize olayinda ekranin yeniden cizilmesi, input'un yok edilip odagin
 * dusmesiydi. Bu test iki durumu da zorluyor:
 *   1) klavye acilmasi (gorunum yuksekligi kuculmesi)
 *   2) yazarken baska bir oyuncunun odaya girmesi (sunucudan yayin)
 *
 *   node tabu-android/tools/klavye.test.js
 */
const { chromium } = require('playwright');
const path = require('path');
const { spawn } = require('child_process');

const PORT = Number(process.env.PORT) || 3783;
const BASE = `http://127.0.0.1:${PORT}`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let fails = 0;
const check = (c, m) => { console.log((c ? '  ✓ ' : '  ✗ FAIL ') + m); if (!c) fails++; };

const server = spawn(process.execPath, [path.join(__dirname, '..', '..', 'tabu', 'server.js')], {
    env: { ...process.env, PORT: String(PORT) }, stdio: 'ignore',
});
process.on('exit', () => server.kill());

const odakBilgisi = (page) => page.evaluate(() => ({
    id: document.activeElement ? document.activeElement.id : null,
    deger: document.activeElement ? document.activeElement.value : null,
}));

(async () => {
    await wait(1000);
    const browser = await chromium.launch();
    try {
        console.log('\n[Giriş ekranı: klavye açılınca]');
        const ctx = await browser.newContext({ viewport: { width: 390, height: 844 } });
        const page = await ctx.newPage();
        await page.goto(BASE);
        await page.click('#nameInput');
        await page.type('#nameInput', 'Tuğ', { delay: 30 });

        // Android'de klavye acilinca gorunum kisalir ve resize tetiklenir.
        await page.setViewportSize({ width: 390, height: 420 });
        await wait(500);

        let o = await odakBilgisi(page);
        check(o.id === 'nameInput', 'klavye açılınca odak input\'ta kaldı (gelen: ' + o.id + ')');
        check(o.deger === 'Tuğ', 'yazılan metin korundu (gelen: ' + JSON.stringify(o.deger) + ')');

        // Yazmaya devam edebilmeli
        await page.type('#nameInput', 'rul', { delay: 30 });
        o = await odakBilgisi(page);
        check(o.deger === 'Tuğrul', 'yazmaya devam edilebildi: ' + o.deger);

        // Klavye kapanmasi gibi geri buyume de bozmamali
        await page.setViewportSize({ width: 390, height: 844 });
        await wait(400);
        check((await page.inputValue('#nameInput')) === 'Tuğrul', 'klavye kapanınca metin durdu');

        await page.click('[data-act="join"]');
        await page.waitForSelector('text=Odaya davet', { timeout: 8000 });
        check(true, 'odaya girilebildi');

        console.log('\n[Lobi: yazarken başkası odaya girince]');
        await page.click('#setSeconds');
        await page.fill('#setSeconds', '');
        await page.type('#setSeconds', '90', { delay: 30 });

        const ctx2 = await browser.newContext({ viewport: { width: 390, height: 844 } });
        const page2 = await ctx2.newPage();
        await page2.goto(BASE);
        await page2.fill('#nameInput', 'Betül');
        await page2.click('[data-act="join"]');
        await wait(900);        // yayın gelir, lobi yeniden çizilir

        o = await odakBilgisi(page);
        check(o.id === 'setSeconds', 'başkası girince odak ayar alanında kaldı (gelen: ' + o.id + ')');
        check(o.deger === '90', 'yazılan ayar korundu (gelen: ' + JSON.stringify(o.deger) + ')');
        check((await page.textContent('#app')).includes('Oyuncular (2)'), 'lobi yine de güncellendi');
    } catch (err) {
        console.error('  ✗ Hata:', err.message);
        fails++;
    } finally {
        await browser.close();
        server.kill();
    }
    console.log(fails === 0 ? '\n✅ KLAVYE/ODAK TESTİ GEÇTİ\n' : `\n❌ ${fails} sorun\n`);
    process.exit(fails ? 1 : 0);
})();
