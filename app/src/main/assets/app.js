/* Physics AI — screen logic. Talks to the Android side through window.PA. */
(function () {
  'use strict';
  const $ = (s) => document.querySelector(s);
  const $$ = (s) => Array.from(document.querySelectorAll(s));
  const PA = window.PA || window.MockPA;   // MockPA is only used when testing in a browser

  const CHAPTERS = [
    'Electric Charges & Fields', 'Electrostatic Potential & Capacitance', 'Current Electricity',
    'Moving Charges & Magnetism', 'Magnetism & Matter', 'Electromagnetic Induction', 'Alternating Current',
    'Electromagnetic Waves', 'Ray Optics', 'Wave Optics', 'Dual Nature of Radiation & Matter', 'Atoms', 'Nuclei',
    'Semiconductor Electronics'
  ];
  const MODE_TAG = { ask: '', board: 'Board answer', quiz: 'Quiz', check: 'Check my work' };
  const PLACE = {
    ask: 'Ask a physics question…',
    board: 'Which question should I answer for the exam?',
    quiz: 'Pick a chapter, or type your answer…',
    check: 'Add a photo of your solution, then send'
  };

  const S = {
    chatId: '', msgs: [], mode: 'ask', marks: 3, attached: false, busy: false,
    settings: { lang: 'en', level: 'board', theme: 'light', size: 'm', ai: 'gemini', cmodel: 'sonnet', first: 'claude' }, hasKey: false,
    keys: { claude: false, gemini: false },
    liveEl: null, liveText: '', raf: 0
  };

  // ------------------------------------------------------------------ helpers
  function esc(s) { const d = document.createElement('div'); d.textContent = s; return d.innerHTML; }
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

  // ------------------------------------------------------------------ settings / look
  function applyLook() {
    const r = document.documentElement;
    r.classList.toggle('dark', S.settings.theme === 'dark');
    r.classList.remove('fs-s', 'fs-m', 'fs-l'); r.classList.add('fs-' + (S.settings.size || 'm'));
    const cname = 'Claude ' + ({ haiku: 'Haiku', sonnet: 'Sonnet', opus: 'Opus' }[S.settings.cmodel] || '');
    const ai = S.settings.ai === 'claude' ? cname : S.settings.ai === 'both'
      ? (S.settings.first === 'gemini' ? 'Gemini + Claude' : 'Claude + Gemini') : 'Gemini';
    $('#levelLabel').textContent = (S.settings.level === 'jee' ? 'JEE' : 'WBCHSE')
      + (S.settings.lang === 'bn' ? ' · বাংলা' : '') + ' · ' + ai;
    $('#firstRow').hidden = S.settings.ai !== 'both';
    $('#aiNote').textContent = S.settings.ai === 'claude'
      ? 'Claude answers your questions. Needs a Claude API key with credit.'
      : S.settings.ai === 'gemini'
        ? 'Gemini answers your questions, free, with limits per minute and per day.'
        : 'Both keys work together. The first AI answers. If it can\'t (no credit, free limit used up, server busy), '
          + 'the other answers automatically. Every answer also has a button to ask the other AI too.';
    $('#cmodelNote').textContent = {
      haiku: 'Haiku: cheapest and fastest. Good for quick doubts and quizzes.',
      sonnet: 'Sonnet: best value. Strong at physics derivations and numericals.',
      opus: 'Opus: strongest and about twice the price of Sonnet. For the hardest JEE problems.'
    }[S.settings.cmodel] || '';
    $$('.key-card').forEach((c) => c.classList.toggle('off', S.settings.ai !== 'both' && c.dataset.ai !== S.settings.ai));
    $$('.seg').forEach((seg) => {
      const v = S.settings[seg.dataset.setting];
      seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === v));
    });
    call('setDark', S.settings.theme === 'dark');
  }

  // ------------------------------------------------------------------ messages
  function msgEl(m, index) {
    const wrap = document.createElement('div');
    if (m.role === 'user') {
      wrap.className = 'msg user';
      const tag = MODE_TAG[m.mode] ? MODE_TAG[m.mode] + (m.mode === 'board' && m.marks ? ' · ' + m.marks + ' marks' : '') : '';
      wrap.innerHTML = (tag ? '<div class="tag">' + esc(tag) + '</div>' : '')
        + (m.img ? '<img alt="photo">' : '')
        + (m.text ? '<div class="bubble">' + esc(m.text) + '</div>' : '');
      if (m.img) { const im = wrap.querySelector('img'); im.src = m.img; im.onclick = () => call('viewPhoto', S.chatId, index); }
    } else {
      wrap.className = 'msg ai' + (m.error ? ' err' : '');
      wrap.innerHTML = '<div class="card md"></div><div class="acts"></div>';
      const card = wrap.querySelector('.card');
      const who = aiLabel(m);
      const head = who ? '<div class="ai-label ' + (m.ai || '') + '"><i></i>' + esc(who)
        + (m.second ? ' · second opinion' : '') + '</div>' : '';
      if (m.error) card.innerHTML = head + '<p>⚠️ ' + esc(m.text) + '</p>';
      else card.innerHTML = head + (m.note ? '<p class="ai-note">' + esc(m.note) + '</p>' : '') + PhysicsRender.render(m.text, false);
      addActs(wrap, m, index);
    }
    return wrap;
  }

  function addActs(wrap, m, index) {
    const a = wrap.querySelector('.acts'); a.innerHTML = '';
    const isLast = index === S.msgs.length - 1;
    const add = (label, fn) => { const b = document.createElement('button'); b.textContent = label; b.onclick = fn; a.appendChild(b); };
    if (!m.error) {
      add('Copy', () => { call('copy', m.text); toast('Copied'); });
      add('Share', () => call('share', m.text));
    }
    if (isLast && !S.busy) {
      const other = m.ai === 'claude' ? 'gemini' : m.ai === 'gemini' ? 'claude' : '';
      const asked = S.msgs.slice(lastUserIndex() + 1).some((x) => x.ai === other && !x.error);
      if (other && S.keys[other] && !asked) {
        add('Ask ' + (other === 'claude' ? 'Claude' : 'Gemini') + ' too', () => call('secondOpinion', S.chatId, other));
        a.lastChild.className = 'other';
      }
      add('↻ Try again', () => retry());
    }
  }

  function aiLabel(m) {
    const model = m.model || '';
    if (m.ai === 'claude' || model.startsWith('claude')) {
      const f = (model.match(/claude-([a-z]+)/) || [])[1];
      return 'Claude' + (f ? ' ' + f.charAt(0).toUpperCase() + f.slice(1) : '');
    }
    if (m.ai === 'gemini' || model.startsWith('gemini')) return 'Gemini';
    return '';
  }
  function lastUserIndex() {
    for (let i = S.msgs.length - 1; i >= 0; i--) if (S.msgs[i].role === 'user') return i;
    return -1;
  }

  function renderAll() {
    const box = $('#msgs'); box.innerHTML = '';
    S.msgs.forEach((m, i) => box.appendChild(msgEl(m, i)));
    $('#welcome').hidden = S.msgs.length > 0;
    noKeyBanner();
    scrollDown(true);
  }

  function noKeyBanner() {
    const old = $('.banner'); if (old) old.remove();
    if (S.hasKey) return;
    const b = document.createElement('div'); b.className = 'banner';
    b.innerHTML = '🔑 First add your ' + ({ claude: 'Claude', gemini: 'free Gemini', both: 'Claude or Gemini' }[S.settings.ai] || 'Gemini') + ' key. <button>Open settings</button>';
    b.querySelector('button').onclick = openSettings;
    $('#feed').insertBefore(b, $('#feed').firstChild);
  }

  // live (streaming) answer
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
    S.liveEl.querySelector('.card').innerHTML = PhysicsRender.render(S.liveText, true) + '<div class="typing"><i></i><i></i><i></i></div>';
    scrollDown(false);
  }

  function setBusy(b) {
    S.busy = b;
    $('#app').classList.toggle('busy', b);
    $('#sendBtn').setAttribute('aria-label', b ? 'Stop' : 'Send');
  }

  // ------------------------------------------------------------------ sending
  function send(textOverride) {
    if (S.busy) { call('stop'); return; }
    let text = (textOverride != null ? textOverride : $('#input').value).trim();
    if (!text && !S.attached) {
      toast(S.mode === 'check' ? 'Add a photo of your solution first' : 'Type a question first');
      return;
    }
    if (!S.hasKey) { openSettings(); toast('Add your Gemini key first'); return; }
    if (S.mode === 'check' && !S.attached && text.length < 40) {
      toast('Add a photo of your written solution (📷), or type your full solution');
      return;
    }
    const ok = call('send', S.chatId || '', text, S.mode, S.mode === 'board' ? S.marks : 0);
    if (ok === false) return;
    $('#input').value = ''; autoGrow();
    clearAttachUi();
  }

  function retry() {
    if (S.busy || !S.chatId) return;
    call('retry', S.chatId);
  }

  // ------------------------------------------------------------------ callbacks from Android
  window.App = {
    /** whole chat (after creating it / adding the student's message) */
    onChat(json) {
      const c = JSON.parse(json);
      S.chatId = c.id; S.msgs = c.messages || [];
      renderAll();
    },
    onStart(chatId) {
      if (chatId !== S.chatId) return;
      setBusy(true); startLive();
    },
    onDelta(chatId, fullText) {
      if (chatId !== S.chatId || !S.liveEl) return;
      S.liveText = fullText;
      if (!S.raf) S.raf = requestAnimationFrame(paintLive);
    },
    onDone(chatId, json) {
      setBusy(false);
      if (chatId !== S.chatId) return;
      const c = JSON.parse(json);
      S.msgs = c.messages || [];
      S.liveEl = null;
      renderAll();
      // keep the start of the new answer in view instead of jumping to its end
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
      $('#micBtn').classList.remove('listening');
      if (!text) return;
      const i = $('#input');
      i.value = (i.value ? i.value.trim() + ' ' : '') + text;
      autoGrow();
    },
    onVoiceEnd() { $('#micBtn').classList.remove('listening'); },
    /** text shared to the app from another app */
    setInput(text) {
      if (S.msgs.length && !S.busy) newChat();
      $('#input').value = text; autoGrow(); $('#input').focus();
    },
    onKeyTest(which, ok, msg) {
      const st = keyCard(which).querySelector('.status'); st.className = 'status ' + (ok ? 'ok' : 'bad'); st.textContent = msg;
    },
    toast,
    back() {
      // Android back button. Return true if we handled it.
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
    setMode('ask');
  }
  function openChat(id) {
    const j = call('openChat', id); if (!j) return;
    const c = JSON.parse(j);
    S.chatId = c.id; S.msgs = c.messages || [];
    const lastUser = [...S.msgs].reverse().find((m) => m.role === 'user');
    setMode(lastUser && lastUser.mode ? lastUser.mode : 'ask', true);
    if (lastUser && lastUser.marks) setMarks(lastUser.marks);
    renderAll(); $('#drawer').hidden = true;
  }
  function showChats() {
    const list = JSON.parse(call('listChats') || '[]');
    const box = $('#chatList'); box.innerHTML = '';
    if (!list.length) box.innerHTML = '<div class="empty">No chats yet. Ask your first question!</div>';
    list.forEach((c) => {
      const row = document.createElement('div');
      row.className = 'chat-item' + (c.id === S.chatId ? ' on' : '');
      row.innerHTML = '<div class="t"><b></b><span></span></div><button class="del" aria-label="Delete">✕</button>';
      row.querySelector('b').textContent = c.title || 'Photo question';
      row.querySelector('span').textContent = when(c.time) + (c.count ? ' · ' + c.count + ' messages' : '');
      row.querySelector('.t').onclick = () => openChat(c.id);
      row.querySelector('.del').onclick = (e) => {
        e.stopPropagation();
        if (!confirmTwice(row)) return;
        call('deleteChat', c.id);
        if (c.id === S.chatId) newChat();
        showChats();
      };
      box.appendChild(row);
    });
    $('#drawer').hidden = false;
  }
  // first tap arms the button, second tap deletes (no blocking dialogs)
  function confirmTwice(row) {
    const b = row.querySelector('.del');
    if (b.dataset.armed) return true;
    b.dataset.armed = '1'; b.textContent = 'Delete?'; b.style.width = 'auto'; b.style.padding = '0 10px';
    b.style.color = 'var(--bad)';
    setTimeout(() => { if (b.isConnected) { delete b.dataset.armed; b.textContent = '✕'; b.style = ''; } }, 3000);
    return false;
  }

  // ------------------------------------------------------------------ modes
  function setMode(m, quiet) {
    S.mode = m;
    $$('.mode').forEach((b) => b.classList.toggle('on', b.dataset.mode === m));
    $('#marksRow').hidden = m !== 'board';
    $('#chapters').hidden = !(m === 'quiz' && !quizRunning());
    $('#input').placeholder = PLACE[m];
    if (m === 'check' && !S.attached && !quiet) $('#photoSheet').hidden = false;
  }
  function quizRunning() {
    return S.msgs.some((x) => x.role === 'user' && x.mode === 'quiz');
  }
  function setMarks(n) {
    S.marks = n;
    $$('.mk').forEach((b) => b.classList.toggle('on', +b.dataset.m === n));
  }

  // ------------------------------------------------------------------ settings page
  function keyCard(which) { return document.querySelector('.key-card[data-ai="' + which + '"]'); }
  function showKeyStatus(j) {
    [['claude', j.hasClaude, j.maskedClaude], ['gemini', j.hasKey, j.masked]].forEach(([w, has, masked]) => {
      const st = keyCard(w).querySelector('.status');
      st.className = 'status ' + (has ? 'ok' : 'bad');
      st.textContent = has ? 'Key saved: ' + masked : 'No key yet.';
    });
  }
  function openSettings() {
    const j = JSON.parse(call('getKeyInfo') || '{}');
    $$('.key-input').forEach((i) => { i.value = ''; });
    showKeyStatus(j);
    $('#version').textContent = 'Physics AI ' + (j.version || '');
    $('#settings').hidden = false;
  }
  function refreshReady() {
    const st = JSON.parse(call('init') || '{}');
    S.hasKey = !!st.hasKey;
    S.keys = { claude: !!st.hasClaude, gemini: !!st.hasGemini };
    if (st.settings) { S.settings.ai = st.settings.ai; S.settings.first = st.settings.first; }
    applyLook();
    return st;
  }
  function closeSettings() { $('#settings').hidden = true; refreshReady(); noKeyBanner(); }

  function clearAttachUi() {
    S.attached = false; $('#attach').hidden = true; $('#attachImg').removeAttribute('src');
  }

  function autoGrow() {
    const i = $('#input'); i.style.height = 'auto'; i.style.height = Math.min(i.scrollHeight + 2, window.innerHeight * 0.34) + 'px';
  }

  // ------------------------------------------------------------------ wire up
  function init() {
    const st = JSON.parse(call('init') || '{}');
    Object.assign(S.settings, st.settings || {});
    S.hasKey = !!st.hasKey;
    S.keys = { claude: !!st.hasClaude, gemini: !!st.hasGemini };
    applyLook();

    const chips = $('#chapters');
    CHAPTERS.forEach((c) => {
      const b = document.createElement('button'); b.className = 'chap'; b.textContent = c;
      b.onclick = () => send('Quiz me on ' + c + '.');
      chips.appendChild(b);
    });

    $('#menuBtn').onclick = showChats;
    $('#newBtn').onclick = newChat; $('#newBtn2').onclick = newChat;
    $('#setBtn').onclick = openSettings;
    $('#sendBtn').onclick = () => send();
    $('#camBtn').onclick = () => { $('#photoSheet').hidden = false; };
    $('#takePhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'camera'); };
    $('#pickPhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'gallery'); };
    $('#attachX').onclick = () => { call('clearAttach'); clearAttachUi(); };
    $('#micBtn').onclick = () => { $('#micBtn').classList.add('listening'); call('voice', S.settings.lang); };
    $('#input').addEventListener('input', autoGrow);
    $$('.mode').forEach((b) => { b.onclick = () => setMode(b.dataset.mode); });
    $$('.mk').forEach((b) => { b.onclick = () => setMarks(+b.dataset.m); });
    $$('.starter').forEach((b) => {
      b.onclick = () => {
        setMode(b.dataset.mode, true);
        if (b.dataset.marks) setMarks(+b.dataset.marks);
        send(b.dataset.q);
      };
    });
    $$('[data-close]').forEach((el) => {
      el.onclick = () => {
        const w = el.closest('.sheet-wrap, .page');
        if (w.id === 'settings') closeSettings(); else w.hidden = true;
      };
    });

    // settings
    $$('.seg').forEach((seg) => seg.querySelectorAll('button').forEach((b) => {
      b.onclick = () => {
        S.settings[seg.dataset.setting] = b.dataset.v;
        call('setSetting', seg.dataset.setting, b.dataset.v);
        applyLook();
        refreshReady();
      };
    }));
    $$('.key-card').forEach((card) => {
      const which = card.dataset.ai, input = card.querySelector('.key-input'), st = card.querySelector('.status');
      card.querySelector('[data-k=paste]').onclick = () => { const k = call('pasteKey'); if (k) input.value = k; else toast('Clipboard is empty'); };
      card.querySelector('[data-k=test]').onclick = () => {
        st.className = 'status wait'; st.textContent = 'Testing the key…';
        call('testKey', which, input.value.trim());
      };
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

    setMode('ask', true);
    renderAll();
    if (st.openChat) openChat(st.openChat);
    if (!S.hasKey) setTimeout(openSettings, 300);
  }

  document.addEventListener('DOMContentLoaded', init);
})();
