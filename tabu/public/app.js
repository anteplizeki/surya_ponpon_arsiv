/* Tabu - istemci. Sunucu durumu SSE ile gelir, eylemler form-encoded POST ile gider.
   Aynı istemci hem Node sunucusuyla hem Android içindeki Java sunucusuyla çalışır. */
(() => {
    const app = document.getElementById('app');
    const toastEl = document.getElementById('toast');

    const store = {
        get pid() { return localStorage.getItem('tabu_pid') || ''; },
        set pid(v) { localStorage.setItem('tabu_pid', v); },
        get name() { return localStorage.getItem('tabu_name') || ''; },
        set name(v) { localStorage.setItem('tabu_name', v); },
    };

    let view = null;         // sunucudan gelen son görünüm
    let clockSkew = 0;       // sunucu saati - bizim saat
    let source = null;
    let lastBeepAt = 0;

    const esc = (s) => String(s).replace(/[&<>"']/g, (c) => (
        { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
    ));

    let toastTimer = null;
    function toast(msg) {
        toastEl.textContent = msg;
        toastEl.hidden = false;
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => { toastEl.hidden = true; }, 2600);
    }

    function buzz(ms) {
        if (navigator.vibrate) navigator.vibrate(ms);
    }

    let audioCtx = null;
    function beep(freq = 880, dur = 0.12) {
        try {
            audioCtx = audioCtx || new (window.AudioContext || window.webkitAudioContext)();
            if (audioCtx.state === 'suspended') audioCtx.resume();
            const osc = audioCtx.createOscillator();
            const gain = audioCtx.createGain();
            osc.frequency.value = freq;
            osc.type = 'square';
            gain.gain.value = 0.05;
            osc.connect(gain).connect(audioCtx.destination);
            osc.start();
            osc.stop(audioCtx.currentTime + dur);
        } catch { /* ses yoksa sorun değil */ }
    }

    async function act(type, payload = {}) {
        const body = new URLSearchParams({ pid: store.pid, type });
        for (const [k, v] of Object.entries(payload)) body.set(k, String(v));
        try {
            const res = await fetch('/api/action', {
                method: 'POST',
                headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
                body: body.toString(),
            });
            const data = await res.json();
            if (data.error) toast(data.error);
            return data;
        } catch {
            toast('Sunucuya ulaşılamadı.');
            return {};
        }
    }

    // ------------------------------------------------------------- bağlantı
    function connect() {
        if (source) source.close();
        const q = new URLSearchParams({ pid: store.pid, name: store.name });
        source = new EventSource('/api/stream?' + q);
        source.addEventListener('hello', (e) => {
            store.pid = JSON.parse(e.data).id;
        });
        source.onmessage = (e) => {
            const next = JSON.parse(e.data);
            clockSkew = next.serverNow - Date.now();
            const phaseChanged = !view || view.phase !== next.phase;
            view = next;
            render();
            if (phaseChanged && next.phase === 'playing') beep(660, 0.1);
        };
        source.onerror = () => { /* EventSource kendi kendine yeniden bağlanır */ };
    }

    const now = () => Date.now() + clockSkew;
    const remainingMs = () => (view && view.endsAt ? Math.max(0, view.endsAt - now()) : 0);

    // --------------------------------------------------------------- ekranlar
    function joinScreen() {
        return `
            <div class="grow col" style="justify-content:center">
                <h1 class="center">🎤 TABU</h1>
                <p class="muted center">Aynı WiFi'deki arkadaşlarınla oyna.</p>
                <div class="card col">
                    <label class="field">Adın
                        <input type="text" id="nameInput" maxlength="20" placeholder="Örn. Tuğrul"
                               value="${esc(store.name)}" autocomplete="off">
                    </label>
                    <button class="block big ok" data-act="join">Odaya gir</button>
                </div>
            </div>`;
    }

    function scoreboard() {
        const t = view.activeTeam;
        return `
            <div class="scoreboard">
                <div class="score a ${t === 'A' ? 'on' : ''}">
                    <div class="lbl">${esc(view.teamNames.A)}</div>
                    <div class="val">${view.scores.A}</div>
                </div>
                <div class="score b ${t === 'B' ? 'on' : ''}">
                    <div class="lbl">${esc(view.teamNames.B)}</div>
                    <div class="val">${view.scores.B}</div>
                </div>
            </div>`;
    }

    function playerList(showKick) {
        return `<div class="plist">${view.players.map((p) => `
            <div class="pill ${p.team === 'A' ? 'a' : 'b'} ${p.connected ? '' : 'off'}">
                <span class="grow">${esc(p.name)}${p.id === view.you.id ? ' <span class="muted">(sen)</span>' : ''}</span>
                ${p.isHost ? '<span class="tag">kurucu</span>' : ''}
                ${p.connected ? '' : '<span class="tag">çevrimdışı</span>'}
                ${showKick && view.you.isHost && p.id !== view.you.id
                    ? `<button class="ghost" style="padding:4px 10px" data-act="kick" data-id="${p.id}">✕</button>` : ''}
            </div>`).join('')}</div>`;
    }

    function lobbyScreen() {
        const s = view.settings;
        const host = view.you.isHost;
        const canStart = view.players.some((p) => p.team === 'A') && view.players.some((p) => p.team === 'B');
        return `
            <h1>🎤 TABU</h1>
            <div class="card col">
                <h2>Odaya davet</h2>
                <p class="muted">Arkadaşların aynı WiFi'ye bağlanıp tarayıcıdan bu adresi açsın:</p>
                <div class="url">${esc(view.joinUrl || location.origin)}</div>
            </div>
            <div class="card col">
                <h2>Takımın</h2>
                <div class="row">
                    <button class="grow ${view.you.team === 'A' ? 'sel' : ''}" data-act="team" data-team="A">${esc(view.teamNames.A)}</button>
                    <button class="grow ${view.you.team === 'B' ? 'sel' : ''}" data-act="team" data-team="B">${esc(view.teamNames.B)}</button>
                </div>
            </div>
            <div class="card col">
                <h2>Oyuncular (${view.players.length})</h2>
                ${playerList(true)}
            </div>
            <div class="card col">
                <h2>Ayarlar</h2>
                ${host ? `
                    <label class="field">Süre (saniye)
                        <input type="number" id="setSeconds" min="30" max="180" step="5" value="${s.turnSeconds}">
                    </label>
                    <label class="field">Pas hakkı (el başına)
                        <input type="number" id="setPass" min="0" max="10" value="${s.passLimit}">
                    </label>
                    <label class="field">Her takım kaç el oynasın
                        <input type="number" id="setRounds" min="1" max="10" value="${s.targetRounds}">
                    </label>
                    <button class="block" data-act="saveSettings">Ayarları kaydet</button>
                ` : `
                    <p class="muted">${s.turnSeconds} sn · ${s.passLimit} pas · takım başına ${s.targetRounds} el</p>
                    <p class="muted">Ayarları kurucu değiştirir.</p>
                `}
            </div>
            ${host
                ? `<button class="block big ok" data-act="start" ${canStart ? '' : 'disabled'}>Oyunu başlat</button>
                   ${canStart ? '' : '<p class="muted center">Her iki takımda da en az bir kişi olmalı.</p>'}`
                : '<p class="muted center">Kurucunun başlatması bekleniyor…</p>'}
            <p class="muted center">Nasıl oynanır: anlatan kelimeyi yasaklı kelimeleri kullanmadan anlatır,
            takım arkadaşı tahmin eder, karşı takım ekranı görüp tabu düdüğünü çalar.</p>`;
    }

    /** Çevrimdışı oyuncu varsa uyarı; kurucu listeden çıkarabilir. */
    function offlineNotice() {
        const off = view.players.filter((p) => !p.connected);
        if (off.length === 0) return '';
        return `
            <div class="card col">
                <p class="muted">Bağlantısı kopan: ${off.map((p) => esc(p.name)).join(', ')}</p>
                ${view.you.isHost ? off.map((p) => `
                    <button class="ghost" data-act="kick" data-id="${p.id}">${esc(p.name)} oyuncusunu çıkar</button>
                `).join('') : ''}
            </div>`;
    }

    /** Kurucuya her zaman açık bir çıkış yolu: oyun takılırsa lobiye döner. */
    function hostFooter() {
        if (!view.you.isHost) return '';
        return '<button class="block ghost" data-act="yeniOyun">⟳ Oyunu sıfırla (lobiye dön)</button>';
    }

    function readyScreen() {
        const mine = view.you.role === 'anlatan';
        const teamCls = view.activeTeam === 'A' ? 'a' : 'b';
        const takimArkadasiVar = view.players.filter((p) => p.team === view.activeTeam).length > 1;
        return `
            ${scoreboard()}
            <div class="banner ${teamCls}">${view.roundNo}. tur · ${esc(view.teamNames[view.activeTeam])}</div>
            <div class="grow col center" style="justify-content:center">
                <h2>Anlatan: ${esc(view.narrator ? view.narrator.name : '-')}</h2>
                ${mine
                    ? `<p class="muted">Telefonu kimseye gösterme. Hazır olunca başlat.</p>
                       <button class="block big ok" data-act="begin">Başla · ${view.settings.turnSeconds} sn</button>`
                    : view.you.role === 'tahminci'
                        ? '<p class="muted">Takım arkadaşın anlatacak, sen tahmin edeceksin. Hazır ol!</p>'
                        : '<p class="muted">Sen denetçisin. Başlayınca kelimeyi göreceksin, yasaklıyı söylerse tabu düdüğünü çal.</p>'}
                ${!mine && view.you.isHost
                    ? `<p class="muted">Anlatan başlatamıyorsa sen başlatabilirsin.</p>
                       <button class="block" data-act="begin">Eli başlat</button>`
                    : ''}
                ${!takimArkadasiVar
                    ? '<p class="muted">⚠️ Anlatanın takımında tahmin edecek kimse yok. Oyunun çalışması için her takımda en az 2 kişi olmalı.</p>'
                    : ''}
            </div>
            ${offlineNotice()}
            ${hostFooter()}`;
    }

    function wordCard(card) {
        return `
            <div class="wordcard">
                <div class="word">${esc(card.kelime)}</div>
                <ul>${card.yasakli.map((w) => `<li>${esc(w)}</li>`).join('')}</ul>
            </div>`;
    }

    function passDots() {
        const total = view.settings.passLimit;
        if (total === 0) return '';
        let out = '<span class="dots">';
        for (let i = 0; i < total; i++) out += `<i class="${i < view.passesUsed ? 'used' : ''}"></i>`;
        return out + '</span>';
    }

    function playingScreen() {
        const role = view.you.role;
        const head = `
            <div class="row">
                <div class="grow muted">${view.roundNo}. tur · ${esc(view.teamNames[view.activeTeam])} · ${esc(view.narrator.name)} anlatıyor</div>
                <div class="muted">El: ${view.turnScore > 0 ? '+' : ''}${view.turnScore}</div>
            </div>
            <div class="timer" id="timer">--</div>
            <div class="bar" id="bar"><i style="width:100%"></i></div>`;

        if (role === 'anlatan') {
            return `
                ${head}
                ${wordCard(view.card)}
                <div class="grow"></div>
                <div class="col">
                    <button class="block big ok" data-act="dogru">✓ Doğru</button>
                    <div class="row">
                        <button class="grow" data-act="pas" ${view.passesUsed >= view.settings.passLimit ? 'disabled' : ''}>
                            Pas ${passDots()}
                        </button>
                        <button class="grow ghost" data-act="bitir">Eli bitir</button>
                    </div>
                </div>`;
        }
        if (role === 'denetci') {
            return `
                ${head}
                <div class="banner">Denetçisin — yasaklıyı söylerse bas!</div>
                ${wordCard(view.card)}
                <div class="grow"></div>
                <button class="block big no" data-act="tabu">🚨 TABU!</button>`;
        }
        return `
            ${head}
            <div class="grow col center" style="justify-content:center">
                <h1>🤔</h1>
                <h2>Dinle ve tahmin et!</h2>
                <p class="muted">Kelime sende görünmez. Bağır bağır tahmin et.</p>
            </div>
            ${scoreboard()}`;
    }

    function summaryScreen() {
        const t = view.lastTurn;
        const canEdit = view.you.role === 'anlatan' || view.you.isHost;
        const net = t.log.reduce((n, e) => n + (e.sonuc === 'dogru' ? 1 : e.sonuc === 'tabu' ? -1 : 0), 0);
        const labels = { dogru: 'Doğru', tabu: 'Tabu', pas: 'Pas' };
        return `
            ${scoreboard()}
            <div class="card col">
                <div class="row">
                    <h2 class="grow">El bitti · ${esc(view.teamNames[t.team])}</h2>
                    <span class="tag">${net > 0 ? '+' : ''}${net} puan</span>
                </div>
                ${t.log.length === 0 ? '<p class="muted">Hiç kelime oynanmadı.</p>' : ''}
                <div class="log">
                    ${t.log.map((e, i) => `
                        <button class="item" ${canEdit ? `data-act="duzelt" data-index="${i}"` : 'disabled'}>
                            <span class="w">${esc(e.kelime)}</span>
                            <span class="r ${e.sonuc}">${labels[e.sonuc]}</span>
                        </button>`).join('')}
                </div>
                ${canEdit && t.log.length ? '<p class="muted">Yanlış işaretlenen varsa üstüne dokunup değiştir.</p>' : ''}
            </div>
            <div class="grow"></div>
            ${canEdit
                ? `<button class="block big ok" data-act="sonraki">${view.turnNo + 1 >= view.totalTurns ? 'Sonuçları gör' : 'Sıradaki el'}</button>`
                : '<p class="muted center">Anlatanın devam etmesi bekleniyor…</p>'}
            ${!canEdit && view.you.isHost
                ? '<button class="block" data-act="sonraki">Sıradaki ele geç</button>' : ''}
            ${offlineNotice()}
            ${hostFooter()}`;
    }

    function gameoverScreen() {
        const { A, B } = view.scores;
        const winner = A === B ? null : (A > B ? 'A' : 'B');
        return `
            <h1 class="center">${winner ? '🏆 ' + esc(view.teamNames[winner]) + ' kazandı!' : '🤝 Berabere!'}</h1>
            ${scoreboard()}
            <div class="card col">
                <h2>Oynanan eller</h2>
                ${(view.allTurns || []).map((t, i) => {
                    const net = t.log.reduce((n, e) => n + (e.sonuc === 'dogru' ? 1 : e.sonuc === 'tabu' ? -1 : 0), 0);
                    const dogru = t.log.filter((e) => e.sonuc === 'dogru').length;
                    const tabu = t.log.filter((e) => e.sonuc === 'tabu').length;
                    return `<div class="pill ${t.team === 'A' ? 'a' : 'b'}">
                        <span class="grow">${i + 1}. el · ${esc(t.narratorName)}</span>
                        <span class="muted">${dogru}✓ ${tabu}🚨</span>
                        <span class="tag">${net > 0 ? '+' : ''}${net}</span>
                    </div>`;
                }).join('')}
            </div>
            <div class="grow"></div>
            ${view.you.isHost
                ? '<button class="block big ok" data-act="yeniOyun">Yeni oyun</button>'
                : '<p class="muted center">Kurucu yeni oyun kurabilir.</p>'}`;
    }

    // ----------------------------------------------------------------- render
    function render() {
        if (!view || !view.you || !store.name) { app.innerHTML = joinScreen(); return; }
        let html;
        switch (view.phase) {
            case 'lobby': html = lobbyScreen(); break;
            case 'ready': html = readyScreen(); break;
            case 'playing': html = playingScreen(); break;
            case 'summary': html = summaryScreen(); break;
            case 'gameover': html = gameoverScreen(); break;
            default: html = '<p class="muted">Yükleniyor…</p>';
        }
        app.innerHTML = html;
        tick();
    }

    function tick() {
        if (!view || view.phase !== 'playing') return;
        const el = document.getElementById('timer');
        const bar = document.getElementById('bar');
        if (!el) return;
        const ms = remainingMs();
        const sec = Math.ceil(ms / 1000);
        el.textContent = sec;
        const low = sec <= 10;
        el.classList.toggle('low', low);
        if (bar) {
            bar.classList.toggle('low', low);
            bar.firstElementChild.style.width =
                Math.max(0, (ms / (view.settings.turnSeconds * 1000)) * 100) + '%';
        }
        if (low && sec > 0 && sec !== lastBeepAt) {
            lastBeepAt = sec;
            beep(1100, 0.06);
        }
    }
    setInterval(tick, 200);

    // ------------------------------------------------------------- etkileşim
    app.addEventListener('click', (e) => {
        const btn = e.target.closest('[data-act]');
        if (!btn || btn.disabled) return;
        const a = btn.dataset.act;

        if (a === 'join') {
            const name = document.getElementById('nameInput').value.trim();
            if (!name) { toast('Bir isim yaz.'); return; }
            store.name = name;
            beep(520, 0.05);   // ilk dokunuşta sesi aç (iOS için gerekli)
            connect();
            return;
        }
        if (a === 'team') { act('setTeam', { team: btn.dataset.team }); return; }
        if (a === 'kick') { act('kick', { id: btn.dataset.id }); return; }
        if (a === 'saveSettings') {
            act('setSettings', {
                turnSeconds: document.getElementById('setSeconds').value,
                passLimit: document.getElementById('setPass').value,
                targetRounds: document.getElementById('setRounds').value,
            }).then(() => toast('Ayarlar kaydedildi.'));
            return;
        }
        if (a === 'dogru') { buzz(30); beep(1320, 0.09); act('dogru'); return; }
        if (a === 'pas') { buzz(20); act('pas'); return; }
        if (a === 'tabu') { buzz([60, 40, 120]); beep(180, 0.3); act('tabu'); return; }
        if (a === 'duzelt') { act('duzelt', { index: Number(btn.dataset.index) }); return; }
        act(a);
    });

    app.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' && e.target.id === 'nameInput') {
            e.preventDefault();
            app.querySelector('[data-act="join"]').click();
        }
    });

    // Anlatan/denetçi ekranı kapanmasın.
    let wakeLock = null;
    async function keepAwake() {
        try {
            if ('wakeLock' in navigator && !wakeLock) {
                wakeLock = await navigator.wakeLock.request('screen');
                wakeLock.addEventListener('release', () => { wakeLock = null; });
            }
        } catch { /* desteklenmiyorsa boşver */ }
    }
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'visible') keepAwake();
    });
    document.addEventListener('click', keepAwake, { once: true });

    // --------------------------------------------------------------- başlangıç
    render();
    if (store.name) connect();
})();
