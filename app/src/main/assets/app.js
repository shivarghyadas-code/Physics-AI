/* Physics AI — a doubt solver: ask what you can't understand, get the simplest explanation and the board-ready answer. */
(function () {
  'use strict';
  const $ = (s) => document.querySelector(s);
  const $$ = (s) => Array.from(document.querySelectorAll(s));
  const PA = window.PA;
  const R = window.MathRender || window.PhysicsRender || window.ChemRender;
  const APP = 'Physics AI';

  const S = {
    chatId: '', msgs: [], attached: false, busy: false, nextLv: '',
    settings: { lang: 'en', theme: 'light', size: 'm', ai: 'auto', easy: 'gemini', medium: 'gemini', hard: 'gemini', verify: 'on', vlang: 'auto', budget: '0.25', exam: 'board' },
    hasKey: false, keys: { claude: false, openai: false, gemini: false },
    liveEl: null, liveText: '', raf: 0, inr: 93
  };
  const NAMES = { claude: 'Claude', openai: 'ChatGPT', gemini: 'Gemini' };

  // ------------------------------------------------------------------ helpers
  function esc(s) { const d = document.createElement('div'); d.textContent = s == null ? '' : s; return d.innerHTML; }
  function toast(msg) {
    const t = $('#toast'); t.textContent = msg; t.hidden = false;
    clearTimeout(toast._t); toast._t = setTimeout(() => { t.hidden = true; }, 2600);
  }
  function scrollDown(force) {
    const f = $('#feed');
    if (force || f.scrollHeight - f.scrollTop - f.clientHeight < 220) f.scrollTop = f.scrollHeight;
  }
  function call(name, ...args) {
    try { return PA[name](...args); } catch (e) { toast('Error: ' + e.message); return null; }
  }
  function when(t) {
    const d = new Date(t), now = new Date();
    if (d.toDateString() === now.toDateString()) return d.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
    return d.toLocaleDateString([], { day: 'numeric', month: 'short' });
  }
  /** USD → rupees (the AI companies bill in dollars). rate: the rate saved with an answer, else today's. */
  function money(x, rate) {
    const r = (x > 0 ? x : 0) * (rate || S.inr || 93);
    if (r === 0) return '₹0';
    return r < 0.1 ? '₹' + r.toFixed(3) : r < 100 ? '₹' + r.toFixed(2) : '₹' + Math.round(r).toLocaleString('en-IN');
  }
  function dollars(x) { return '$' + (x > 0 ? (x < 0.1 ? x.toFixed(5) : x.toFixed(3)) : '0'); }
  const WHAT = { solve: 'solving (board answer)', teach: 'explanation around it', 'fix board answer': 'fixing the board answer', easy: 'answer (easy)', medium: 'answer (medium)', hard: 'answer (hard)', check: 'checking', 'rewrite after check': 'rewrite after check',
    'draw diagram': 'drawing the diagram', 'read photo': 'reading the photo' };
  function modelName(ai, model) {
    const m = String(model || '');
    const f = (m.match(/claude-([a-z]+)/) || [])[1] || (m.match(/^gpt-[0-9.]+-([a-z]+)/) || [])[1];
    return (ai === 'claude' ? 'Claude' : ai === 'openai' ? 'ChatGPT' : 'Gemini') + (f ? ' ' + f.charAt(0).toUpperCase() + f.slice(1) : '');
  }
  /** Exactly what one answer cost: every request it made, with the tokens the AI reported. */
  function billHtml(m) {
    const rows = (m.bill || []).map((b) => {
      const t = b.tok || [0, 0, 0, 0];
      const tok = (t[0] + t[1] + t[2]).toLocaleString('en-IN') + ' in' + (t[1] ? ' (' + t[1].toLocaleString('en-IN') + ' cached)' : '') + ' + ' + (t[3] || 0).toLocaleString('en-IN') + ' out';
      const w = String(b.what || '').replace(/ \(try again\)$/, '');
      return '<li>' + esc(modelName(b.ai, b.model)) + ' · ' + esc(WHAT[w] || w || 'answer') + ': <b>' + (b.ai === 'gemini' ? 'free' : money(b.usd, m.inr)) + '</b> <span>' + tok + ' tokens</span></li>';
    });
    return '<div class="bill" hidden><ul>' + rows.join('') + '</ul><p>Total: <b>' + money(m.cost, m.inr) + '</b> (' + dollars(m.cost) + ' at $1 = ₹'
      + (m.inr || S.inr || 93).toFixed(2) + '). Worked out from the tokens each AI reported and its official price.</p></div>';
  }
  function draw(md, partial) {
    // a diagram described by the solver and not drawn yet
    const t = String(md || '').replace(/```\s*draw\s*\n[\s\S]*?(```|$)/g, '\n\n<p class="drawing">✏️ The diagram is being drawn…</p>\n\n');
    return R.render(t, partial);
  }
  function fit(el) { if (R.fit) R.fit(el); }

  /** Board answer in a box; the 🧠 "why" lines shown as notes that are not to be written in the exam. */
  function decorate(card) {
    card.querySelectorAll('h3').forEach((h) => {
      if (!/Board answer|Exam answer|Full solution/i.test(h.textContent)) return;
      const box = document.createElement('div'); box.className = 'board-box';
      h.parentNode.insertBefore(box, h);
      box.appendChild(h);
      while (box.nextSibling && !(box.nextSibling.nodeName === 'H3' || box.nextSibling.nodeName === 'H2')) box.appendChild(box.nextSibling);
      const tip = document.createElement('div'); tip.className = 'board-tip';
      tip.textContent = 'Write this in the exam · 🧠 lines are only for you';
      h.after(tip);
    });
    card.querySelectorAll('p, li').forEach((el) => { if (/^\s*🧠/.test(el.textContent)) el.classList.add('why'); });
  }

  // ------------------------------------------------------------------ which AI answers
  function keyCount() { return ['claude', 'openai', 'gemini'].filter((k) => S.keys[k]).length; }
  function aiFor(lv) {
    const have = ['claude', 'openai', 'gemini'].filter((k) => S.keys[k]);
    if (!have.length) return '';
    if (S.settings.ai === 'auto') {
      const want = S.settings[lv];
      return S.keys[want] ? want
        : ({ easy: ['gemini', 'claude', 'openai'], medium: ['claude', 'gemini', 'openai'], hard: ['claude', 'openai', 'gemini'] }[lv]).find((k) => S.keys[k]);
    }
    return S.keys[S.settings.ai] ? S.settings.ai : have[0];
  }
  const MODEL = {
    claude: { easy: 'Haiku', medium: 'Sonnet', hard: 'Opus' },
    openai: { easy: 'Luna', medium: 'Sol', hard: 'Astra' },
    gemini: { easy: '', medium: '', hard: '' }
  };
  function aiLong(ai, lv) { return ai ? (NAMES[ai] + (MODEL[ai][lv] ? ' ' + MODEL[ai][lv] : '')) : 'no key yet'; }

  function setNextLv(lv) {
    S.nextLv = lv;
    const b = $('#lvBtn');
    b.textContent = lv ? { easy: '🟢 Easy', medium: '🟡 Medium', hard: '🔴 Hard' }[lv] : '🎯 Auto';
    b.classList.toggle('set', !!lv);
  }
  function openLvSheet() {
    const sub = { easy: 'short doubt', medium: 'normal problem', hard: 'tricky problem, checked by a second AI' };
    $$('#lvSheet [data-sub]').forEach((el) => {
      const lv = el.dataset.sub;
      el.textContent = lv ? sub[lv] + ' · ' + aiLong(aiFor(lv), lv) : 'The app reads the question and picks the level and the AI';
    });
    $$('#lvSheet .lv-opt').forEach((b) => b.classList.toggle('on', b.dataset.lv === S.nextLv));
    $('#lvSheet').hidden = false;
  }

  // ------------------------------------------------------------------ which exam
  const EXAMS = { board: '📘 Board', jeemain: '🎯 JEE Main', jeeadv: '🏆 JEE Adv', wbjee: '🎯 WBJEE', neet: '🩺 NEET',
    bsc: '🎓 BSc', btech: '🎓 BTech', msc: '🎓 MSc', other: '📝 Other exam', beast: '🦁 Beast mode' };
  function showExam() {
    const e = EXAMS[S.settings.exam] ? S.settings.exam : 'board';
    $('#examBtn').textContent = EXAMS[e];
    $('#examBtn').classList.toggle('set', e !== 'board');
    $$('#examSheet .exam-opt').forEach((b) => b.classList.toggle('on', b.dataset.exam === e));
  }

  // ------------------------------------------------------------------ voice
  const V = { on: false, t0: 0, timer: 0, levels: [] };
  function voiceUi(state, text) {
    const sh = $('#voiceSheet');
    if (state === 'off') {
      sh.hidden = true; V.on = false; clearInterval(V.timer);
      $('#micBtn').classList.remove('listening');
      return;
    }
    sh.hidden = false;
    $('#micBtn').classList.add('listening');
    $('#vState').textContent = text;
    $('#vDone').hidden = state !== 'listen';
    sh.classList.toggle('busy', state === 'busy');
  }
  function voiceBars() {
    const box = $('#vBars');
    if (!box.children.length) for (let i = 0; i < 28; i++) box.appendChild(document.createElement('i'));
    const bars = box.children;
    for (let i = 0; i < bars.length; i++) {
      const l = V.levels[V.levels.length - bars.length + i] || 0;
      bars[i].style.height = Math.round(6 + l * 52) + 'px';
    }
  }
  function micTap() {
    if (V.on) { call('voiceStop'); return; }
    const r = call('voiceStart');
    if (r === 'google') { $('#micBtn').classList.add('listening'); call('voice', S.settings.lang); return; }
    V.levels = []; voiceBars();
    voiceUi('listen', 'Starting the microphone…');
  }

  // ------------------------------------------------------------------ look and settings
  function applyLook() {
    const r = document.documentElement;
    r.classList.toggle('dark', S.settings.theme === 'dark');
    r.classList.remove('fs-s', 'fs-m', 'fs-l'); r.classList.add('fs-' + (S.settings.size || 'm'));
    const n = keyCount();
    const ex = S.settings.exam && S.settings.exam !== 'board' && EXAMS[S.settings.exam] ? EXAMS[S.settings.exam].replace(/^\S+\s/, '') : '';
    $('#levelLabel').textContent = ex ? 'Doubt solver · ' + ex + (S.settings.lang === 'bn' ? ' · বাংলা' : '') : 'Doubt solver · ' + (S.settings.ai === 'auto' ? (n >= 2 ? 'Auto · ' + n + ' AIs' : n === 1 ? NAMES[aiFor('medium')] : 'Auto') : NAMES[S.settings.ai])
      + (S.settings.lang === 'bn' ? ' · বাংলা' : '');
    $('#routeRow').hidden = S.settings.ai !== 'auto' || n < 2;
    $$('#routeRow .seg.mini button').forEach((b) => b.classList.toggle('nokey', !S.keys[b.dataset.v]));
    const who = (lv) => aiLong(aiFor(lv), lv);
    $('#aiNote').textContent = S.settings.ai === 'auto'
      ? (n >= 2 ? 'Now: easy → ' + who('easy') + ', medium → ' + who('medium') + ', hard → ' + who('hard')
        + '. A follow-up ("I didn\'t understand") stays with the same teacher. ↻ Try again goes straight to Claude or ChatGPT\'s strongest model.'
        : 'Add two or more keys and the app picks the right AI for each question. With one key, that AI answers.')
      : 'Only ' + NAMES[S.settings.ai] + ' answers.';
    $$('.seg[data-setting="budget"] button').forEach((b) => {
      if (b.dataset.v !== 'off') b.textContent = money(parseFloat(b.dataset.v)).replace(/\.\d+$/, '') + ' / day';
    });
    $$('.seg[data-setting]').forEach((seg) => {
      const v = S.settings[seg.dataset.setting];
      seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === v));
    });
    call('setDark', S.settings.theme === 'dark');
  }
  function keyCard(which) { return document.querySelector('.key-card[data-ai="' + which + '"]'); }
  function showKeyStatus(j) {
    [['claude', j.hasClaude, j.maskedClaude], ['openai', j.hasOpenai, j.maskedOpenai], ['gemini', j.hasKey, j.masked]].forEach(([w, has, masked]) => {
      const st = keyCard(w).querySelector('.status');
      st.className = 'status ' + (has ? 'ok' : 'bad');
      st.textContent = has ? 'Key saved: ' + masked : 'No key yet.';
    });
  }
  function useUi() {
    let u = {};
    try { u = JSON.parse(call('usageInfo') || '{}'); } catch (e) { u = {}; }
    if (u.inr > 40) S.inr = u.inr;
    const rows = [['claude', 'Claude'], ['openai', 'ChatGPT'], ['gemini', 'Gemini']].filter(([k]) => u[k] && u[k].n)
      .map(([k, n]) => '<li>' + n + ': ' + (k === 'gemini' ? 'free' : money(u[k].cost)) + ' · ' + u[k].n + ' requests</li>');
    const total = (u.claude ? u.claude.cost || 0 : 0) + (u.openai ? u.openai.cost || 0 : 0);
    $('#useInfo').innerHTML = rows.length
      ? '<p><b>Today: ' + money(u.today || 0) + '</b> · ' + esc(u.month || 'This month') + ': <b>' + money(total) + '</b></p><ul>' + rows.join('') + '</ul>'
        + '<p class="small">In this app, at today\'s rate $1 = ₹' + (S.inr || 93).toFixed(2) + '. Tap the ₹ amount on any answer to see exactly what it cost.</p>'
      : '<p class="small">Nothing spent yet this month.</p>';
  }
  function openSettings() {
    useUi();
    const j = JSON.parse(call('getKeyInfo') || '{}');
    $$('.key-input').forEach((i) => { i.value = ''; });
    showKeyStatus(j);
    $('#version').textContent = APP + ' ' + (j.version || '');
    $('#settings').hidden = false;
  }
  function refreshReady() {
    const st = JSON.parse(call('init') || '{}');
    S.hasKey = !!st.hasKey;
    S.keys = { claude: !!st.hasClaude, openai: !!st.hasOpenai, gemini: !!st.hasGemini };
    if (st.settings) S.settings.ai = st.settings.ai;
    applyLook();
  }
  function closeSettings() { $('#settings').hidden = true; refreshReady(); noKeyBanner(); }

  // ------------------------------------------------------------------ messages
  function aiLabel(m) {
    const model = m.model || '';
    if (m.ai === 'team') {   // one answer made by several AIs: who solved + who explained
      return model.split('+').map((x) => modelName(/^claude/.test(x) ? 'claude' : /^gpt/.test(x) ? 'openai' : 'gemini', x)).join(' + ');
    }
    if (m.ai === 'claude' || model.startsWith('claude')) {
      const f = (model.match(/claude-([a-z]+)/) || [])[1];
      return 'Claude' + (f ? ' ' + f.charAt(0).toUpperCase() + f.slice(1) : '');
    }
    if (m.ai === 'openai' || model.startsWith('gpt')) {
      const v = model.match(/^gpt-([0-9.]+)-([a-z]+)/) || [];
      return 'ChatGPT' + (v[2] ? ' ' + v[2].charAt(0).toUpperCase() + v[2].slice(1) : '');
    }
    return m.ai === 'gemini' || model.startsWith('gemini') ? 'Gemini' : '';
  }
  function checkWord(c) {
    const list = String((c || '').split(':')[1] || '').split('+').map((a) => NAMES[a]).filter(Boolean);
    const who = list.length ? list.join(' + ') : 'another AI';
    if (/^ok:/.test(c)) return ' · ✔ checked by ' + who;
    if (/^fixed:/.test(c)) return ' · ✔ corrected after ' + who + (list.length > 1 ? "' check" : "'s check");
    if (/^warn:/.test(c)) return ' · ⚠️ ' + who + (list.length > 1 ? ' found' : ' found') + ' a possible mistake';
    return '';
  }
  function head(m) {
    const who = aiLabel(m);
    if (!who) return '';
    const lv = { easy: 'easy', medium: 'medium', hard: 'hard' }[m.level] || '';
    const paid = (m.bill || []).some((b) => b.ai !== 'gemini');
    const cost = m.error ? '' : !paid && !(m.cost > 0) ? (m.ai ? ' · free' : '') : ' · <button class="cost" title="See exactly what this answer cost">' + money(m.cost, m.inr) + ' ▾</button>';
    return '<div class="ai-label ' + esc(m.ai === 'team' ? 'openai' : m.ai || '') + '"><i></i>' + esc(who) + (lv ? ' · ' + lv : '') + cost + checkWord(m.checked) + '</div>';
  }

  function msgEl(m, index) {
    const wrap = document.createElement('div');
    if (m.role === 'user') {
      wrap.className = 'msg user';
      const img = (m.imgs && m.imgs[0]) || m.img || '';
      wrap.innerHTML = (img ? '<img alt="photo">' : '') + (m.text ? '<div class="bubble">' + esc(m.text) + '</div>' : '');
      if (img) { const im = wrap.querySelector('img'); im.src = img; im.onclick = () => call('viewPhoto', S.chatId, index); }
    } else {
      wrap.className = 'msg ai' + (m.error ? ' err' : '');
      wrap.innerHTML = '<div class="card md"></div><div class="acts"></div>';
      const card = wrap.querySelector('.card');
      if (m.error) card.innerHTML = head(m) + '<p>⚠️ ' + esc(m.text) + '</p>';
      else {
        card.innerHTML = head(m) + (m.bill && m.bill.length ? billHtml(m) : '') + (m.steps && m.steps.length ? '<p class="ai-note">🤝 ' + esc(m.steps.join(' · ')) + '</p>' : '')
          + (m.note ? '<p class="ai-note">' + esc(m.note) + '</p>' : '') + draw(m.text, false);
        decorate(card);
        const cb = card.querySelector('.ai-label .cost'), bl = card.querySelector('.bill');
        if (cb && bl) cb.onclick = () => { bl.hidden = !bl.hidden; cb.textContent = money(m.cost, m.inr) + (bl.hidden ? ' ▾' : ' ▴'); };
      }
      addActs(wrap, m, index);
    }
    return wrap;
  }

  const FOLLOW = {
    again: 'I still didn\'t understand. Explain it again in a different, simpler way — use a new example or a picture.',
    deeper: 'Explain it in more detail, step by step from the basics.',
    short: 'Make it shorter: just the key idea and the board answer.',
    pictures: 'Explain with pictures: teach it to me from zero, as if I know nothing about it, with simple pictures step by step.'
  };
  function addActs(wrap, m, index) {
    const a = wrap.querySelector('.acts'); a.innerHTML = '';
    const add = (label, fn, cls) => { const b = document.createElement('button'); b.textContent = label; b.onclick = fn; if (cls) b.className = cls; a.appendChild(b); };
    const isLast = index === S.msgs.length - 1;
    if (isLast && !S.busy && !m.error) {
      add('🤔 Still not clear', () => send(FOLLOW.again), 'other');
      add('🖼️ Explain with pictures', () => send(FOLLOW.pictures), 'other');
      add('🔍 More detail', () => send(FOLLOW.deeper));
      add('✂️ Shorter', () => send(FOLLOW.short));
    }
    if (!m.error) {
      add('Copy', () => { call('copy', m.text); toast('Copied'); });
      add('Share', () => call('share', m.text));
    }
    if (isLast && !S.busy) add('↻ Try again (stronger AI)', () => { if (!S.busy && S.chatId) call('retry', S.chatId); });
  }

  function renderAll() {
    const box = $('#msgs'); box.innerHTML = '';
    S.msgs.forEach((m, i) => box.appendChild(msgEl(m, i)));
    fit(box);
    $('#welcome').hidden = S.msgs.length > 0;
    noKeyBanner();
    scrollDown(true);
  }
  function noKeyBanner() {
    const old = $('.banner'); if (old) old.remove();
    if (S.hasKey) return;
    const b = document.createElement('div'); b.className = 'banner';
    b.innerHTML = '🔑 First add a Claude, ChatGPT or free Gemini key. <button>Open settings</button>';
    b.querySelector('button').onclick = openSettings;
    $('#feed').insertBefore(b, $('#feed').firstChild);
  }

  function startLive() {
    const wrap = document.createElement('div');
    wrap.className = 'msg ai live';
    wrap.innerHTML = '<div class="card md"><div class="typing"><i></i><i></i><i></i></div><span class="thinking-note">Thinking…</span></div>';
    $('#msgs').appendChild(wrap);
    S.liveEl = wrap; S.liveText = '';
    scrollDown(true);
  }
  function paintLive() {
    S.raf = 0;
    if (!S.liveEl || !S.liveText) return;
    const card = S.liveEl.querySelector('.card');
    const note = S.liveEl.querySelector('.thinking-note');
    const keep = note && /checking|writing it again|drawing|reading/.test(note.textContent) ? '<span class="thinking-note">' + esc(note.textContent) + '</span>' : '';
    card.innerHTML = draw(S.liveText, true) + '<div class="typing"><i></i><i></i><i></i></div>' + keep;
    decorate(card);
    fit(S.liveEl);
    scrollDown(false);
  }
  function setBusy(b) {
    S.busy = b;
    $('#app').classList.toggle('busy', b);
    $('#sendBtn').setAttribute('aria-label', b ? 'Stop' : 'Send');
  }

  function send(textOverride) {
    if (S.busy) { call('stop'); return; }
    const text = (textOverride != null ? textOverride : $('#input').value).trim();
    if (!text && !S.attached) { toast('Type your doubt or add a photo first'); return; }
    if (!S.hasKey) { openSettings(); toast('Add an AI key in Settings first'); return; }
    call('setNextLevel', S.nextLv);
    const ok = call('send', S.chatId || '', text);
    if (!ok) return;
    setNextLv('');
    if (textOverride == null) { $('#input').value = ''; autoGrow(); }
    clearAttachUi();
  }

  // ------------------------------------------------------------------ callbacks from Android
  window.App = {
    onChat(json) { const c = JSON.parse(json); S.chatId = c.id; S.msgs = c.messages || []; renderAll(); },
    onStart(chatId) { if (chatId === S.chatId) { setBusy(true); startLive(); } },
    onRoute(chatId, text) {
      if (chatId !== S.chatId || !S.liveEl) return;
      let note = S.liveEl.querySelector('.thinking-note');
      if (!note) { note = document.createElement('span'); note.className = 'thinking-note'; S.liveEl.querySelector('.card').appendChild(note); }
      note.textContent = text;
      scrollDown(false);
    },
    onDelta(chatId, fullText) {
      if (chatId !== S.chatId || !S.liveEl) return;
      S.liveText = fullText;
      if (!S.raf) S.raf = requestAnimationFrame(paintLive);
    },
    onDone(chatId, json) {
      setBusy(false);
      if (chatId !== S.chatId) return;
      S.msgs = JSON.parse(json).messages || [];
      S.liveEl = null;
      renderAll();
      const last = $('#msgs').lastElementChild;
      if (last) last.scrollIntoView({ block: 'start' });
    },
    onAttach(dataUrl) {
      S.attached = true;
      $('#attachImg').src = dataUrl; $('#attach').hidden = false;
      $('#photoSheet').hidden = true;
      $('#input').focus();
    },
    onVoice(text) {
      voiceUi('off');
      if (!text) return;
      const i = $('#input');
      i.value = (i.value ? i.value.trim() + ' ' : '') + text;
      autoGrow();
    },
    onVoiceReady() {
      V.on = true; V.t0 = Date.now(); V.levels = [];
      voiceUi('listen', 'Listening… speak your doubt');
      clearInterval(V.timer);
      V.timer = setInterval(() => {
        const s = Math.floor((Date.now() - V.t0) / 1000);
        $('#vTime').textContent = Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
      }, 250);
    },
    onVoiceLevel(l) { V.levels.push(l); if (V.levels.length > 60) V.levels.shift(); voiceBars(); },
    onVoiceBusy() { V.on = false; clearInterval(V.timer); voiceUi('busy', '✍️ Writing down what you said…'); },
    onVoiceErr(msg) { voiceUi('off'); if (msg) toast(msg); },
    onVoiceEnd() { voiceUi('off'); },
    setInput(text) {
      if (S.msgs.length && !S.busy) newChat();
      $('#input').value = text; autoGrow(); $('#input').focus();
    },
    onKeyTest(which, ok, msg) {
      const st = keyCard(which).querySelector('.status'); st.className = 'status ' + (ok ? 'ok' : 'bad'); st.textContent = msg;
    },
    toast,
    back() {
      if (window.MathKbd && window.MathKbd.isOpen()) { window.MathKbd.close(); return true; }
      if (!$('#voiceSheet').hidden) { call('voiceCancel'); voiceUi('off'); return true; }
      if (!$('#lvSheet').hidden) { $('#lvSheet').hidden = true; return true; }
      if (!$('#examSheet').hidden) { $('#examSheet').hidden = true; return true; }
      if (!$('#settings').hidden) { closeSettings(); return true; }
      if (!$('#drawer').hidden) { $('#drawer').hidden = true; return true; }
      if (!$('#photoSheet').hidden) { $('#photoSheet').hidden = true; return true; }
      if (S.msgs.length && !S.busy) { newChat(); return true; }
      return false;
    }
  };

  // ------------------------------------------------------------------ chats
  function newChat() {
    if (S.busy) call('stop');
    S.chatId = ''; S.msgs = [];
    renderAll(); $('#drawer').hidden = true;
  }
  function openChat(id) {
    const j = call('openChat', id); if (!j) return;
    const c = JSON.parse(j);
    S.chatId = c.id; S.msgs = c.messages || [];
    renderAll(); $('#drawer').hidden = true;
  }
  function showChats() {
    const list = JSON.parse(call('listChats') || '[]');
    const box = $('#chatList'); box.innerHTML = '';
    if (!list.length) box.innerHTML = '<div class="empty">No doubts yet. Ask your first one!</div>';
    list.forEach((c) => {
      const row = document.createElement('div');
      row.className = 'chat-item' + (c.id === S.chatId ? ' on' : '');
      row.innerHTML = '<div class="t"><b></b><span></span></div><button class="del" aria-label="Delete">✕</button>';
      row.querySelector('b').textContent = c.title || 'Photo question';
      row.querySelector('span').textContent = when(c.time) + (c.count ? ' · ' + c.count + ' messages' : '');
      row.querySelector('.t').onclick = () => openChat(c.id);
      row.querySelector('.del').onclick = (e) => {
        e.stopPropagation();
        const b = row.querySelector('.del');
        if (!b.dataset.armed) {
          b.dataset.armed = '1'; b.textContent = 'Delete?'; b.style.width = 'auto'; b.style.padding = '0 10px';
          setTimeout(() => { if (b.isConnected) { delete b.dataset.armed; b.textContent = '✕'; b.style = ''; } }, 3000);
          return;
        }
        call('deleteChat', c.id);
        if (c.id === S.chatId) newChat();
        showChats();
      };
      box.appendChild(row);
    });
    $('#drawer').hidden = false;
  }

  function clearAttachUi() { S.attached = false; $('#attach').hidden = true; $('#attachImg').removeAttribute('src'); }
  function autoGrow() {
    const i = $('#input'); i.style.height = 'auto'; i.style.height = Math.min(i.scrollHeight + 2, window.innerHeight * 0.34) + 'px';
  }

  // ------------------------------------------------------------------ wire up
  function init() {
    const st = JSON.parse(call('init') || '{}');
    Object.assign(S.settings, st.settings || {});
    if (st.inr > 40) S.inr = st.inr;
    S.hasKey = !!st.hasKey;
    S.keys = { claude: !!st.hasClaude, openai: !!st.hasOpenai, gemini: !!st.hasGemini };
    applyLook();

    $('#menuBtn').onclick = showChats;
    $('#newBtn').onclick = newChat; $('#newBtn2').onclick = newChat;
    $('#setBtn').onclick = openSettings;
    $('#sendBtn').onclick = () => send();
    $('#camBtn').onclick = () => { $('#photoSheet').hidden = false; };
    $('#takePhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'camera'); };
    $('#pickPhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'gallery'); };
    $('#attachX').onclick = () => { call('clearAttach'); clearAttachUi(); };
    $('#micBtn').onclick = micTap;
    $('#vCancel').onclick = () => { call('voiceCancel'); voiceUi('off'); };
    $('#vDone').onclick = () => call('voiceStop');
    $('#input').addEventListener('input', autoGrow);
    $('#lvBtn').onclick = openLvSheet;
    $('#examBtn').onclick = () => { showExam(); $('#examSheet').hidden = false; };
    $$('#examSheet .exam-opt').forEach((b) => {
      b.onclick = () => {
        S.settings.exam = b.dataset.exam;
        call('setSetting', 'exam', b.dataset.exam);
        $('#examSheet').hidden = true;
        showExam(); applyLook();
        if (b.dataset.exam === 'beast') toast('🦁 Beast mode: any mathematics, solved by Claude Opus and cross-checked by ChatGPT and Gemini. About ₹6–15 per question.');
        else toast('Answers will now be written for ' + b.textContent.replace(/\s+/g, ' ').split(' ').slice(0, 3).join(' ').replace(/^[^A-Za-z]+/, '') + '.');
      };
    });
    showExam();
    $$('#lvSheet .lv-opt').forEach((b) => { b.onclick = () => { setNextLv(b.dataset.lv); $('#lvSheet').hidden = true; }; });
    $$('.starter').forEach((b) => { b.onclick = () => send(b.dataset.q); });
    $$('[data-close]').forEach((el) => {
      el.onclick = () => {
        const w = el.closest('.sheet-wrap, .page');
        if (w.id === 'settings') closeSettings(); else w.hidden = true;
      };
    });
    $$('.seg[data-setting]').forEach((seg) => seg.querySelectorAll('button').forEach((b) => {
      b.onclick = () => {
        S.settings[seg.dataset.setting] = b.dataset.v;
        call('setSetting', seg.dataset.setting, b.dataset.v);
        applyLook();
        if (seg.dataset.setting === 'budget') useUi();
      };
    }));
    $$('.key-card').forEach((card) => {
      const which = card.dataset.ai, input = card.querySelector('.key-input'), st = card.querySelector('.status');
      card.querySelector('[data-k=paste]').onclick = () => { const k = call('pasteKey'); if (k) input.value = k; else toast('Clipboard is empty'); };
      card.querySelector('[data-k=test]').onclick = () => { st.className = 'status wait'; st.textContent = 'Testing the key…'; call('testKey', which, input.value.trim()); };
      card.querySelector('[data-k=save]').onclick = () => {
        const k = input.value.trim();
        if (k.length < 20) { toast('Paste the whole key first'); return; }
        call('saveKey', which, k);
        refreshReady();
        st.className = 'status ok'; st.textContent = 'Saved ✓ You can start asking now.';
        input.value = '';
      };
      card.querySelector('[data-k=get]').onclick = (e) => call('openUrl', e.currentTarget.dataset.url);
    });
    $('#wipe').onclick = (e) => {
      const b = e.currentTarget;
      if (!b.dataset.armed) { b.dataset.armed = '1'; b.textContent = 'Tap again to delete every chat'; return; }
      call('deleteAll'); newChat(); toast('All chats deleted');
      delete b.dataset.armed; b.textContent = 'Delete all chats';
    };

    renderAll();
    if (!S.hasKey) setTimeout(openSettings, 300);
  }

  document.addEventListener('DOMContentLoaded', init);
})();
