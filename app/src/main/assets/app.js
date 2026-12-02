/* Physics AI — screen logic. Talks to the Android side through window.PA. */
(function () {
  'use strict';
  const $ = (s) => document.querySelector(s);
  const $$ = (s) => Array.from(document.querySelectorAll(s));
  const PA = window.PA || window.MockPA;   // MockPA is only used when testing in a browser

  const SCHOOL = [
    'Units & Measurement', 'Motion in a Straight Line', 'Motion in a Plane', 'Laws of Motion', 'Work, Energy & Power',
    'Rotational Motion', 'Gravitation', 'Mechanical Properties of Solids', 'Fluids', 'Thermal Properties of Matter',
    'Thermodynamics', 'Kinetic Theory', 'Oscillations', 'Waves',
    'Electric Charges & Fields', 'Electrostatic Potential & Capacitance', 'Current Electricity',
    'Moving Charges & Magnetism', 'Magnetism & Matter', 'Electromagnetic Induction', 'Alternating Current',
    'Electromagnetic Waves', 'Ray Optics', 'Wave Optics', 'Dual Nature of Radiation & Matter', 'Atoms', 'Nuclei',
    'Semiconductor Electronics'
  ];
  const TOPICS = {
    board: SCHOOL,
    jee: SCHOOL,
    bsc: ['Mathematical Physics', 'Mechanics', 'Oscillations & Waves', 'Electricity & Magnetism', 'Optics',
      'Thermal Physics', 'Special Relativity', 'Modern Physics', 'Quantum Mechanics', 'Statistical Mechanics',
      'Solid State Physics', 'Analog & Digital Electronics', 'Nuclear & Particle Physics', 'Lasers & Fibre Optics',
      'Semiconductor Physics', 'Atomic & Molecular Physics'],
    msc: ['Mathematical Methods', 'Classical Mechanics', 'Electrodynamics', 'Quantum Mechanics',
      'Statistical Mechanics', 'Condensed Matter Physics', 'Atomic & Molecular Spectroscopy', 'Nuclear & Particle Physics',
      'Electronics', 'Quantum Field Theory basics', 'General Relativity', 'Astrophysics', 'Plasma Physics', 'Computational Physics']
  };
  const LEVEL_NAME = { board: 'Class 11–12', jee: 'JEE', bsc: 'BSc/BTech', msc: 'MSc' };
  const LEVEL_NOTE = {
    board: 'WBCHSE Class 11–12 (NCERT): answers written the way board examiners want them.',
    jee: 'JEE Main & Advanced: deeper problems, fastest methods, shortcuts and traps.',
    bsc: 'BSc (Hons) and BTech Engineering Physics: calculus-based, full derivations, university exam style.',
    msc: 'MSc, CSIR-NET, GATE, JEST, JAM: full rigour, advanced methods and notation.'
  };
  const MODE_TAG = { ask: '', teach: 'Teach me', board: 'Exam answer', quiz: 'Quiz', check: 'Check my work' };
  const PLACE = {
    ask: 'Ask a physics question…',
    teach: 'What should I teach you?',
    board: 'Which question should I answer for the exam?',
    quiz: 'Pick a chapter, or type your answer…',
    check: 'Add pages (📷), then send'
  };

  const S = {
    chatId: '', msgs: [], mode: 'ask', marks: 3, attached: 0, busy: false,
    settings: { lang: 'en', level: 'board', theme: 'light', size: 'm', ai: 'gemini', cmodel: 'sonnet', first: 'claude' }, hasKey: false,
    keys: { claude: false, gemini: false }, book: null,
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
    $('#levelNote').textContent = LEVEL_NOTE[S.settings.level] || '';
    fillTopics();
    $('#levelLabel').textContent = (LEVEL_NAME[S.settings.level] || 'Class 11–12')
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
      const pics = m.imgs || (m.img ? [m.img] : []);
      const pages = pics.length > 1 ? ' · ' + pics.length + ' pages' : '';
      const bp = Array.isArray(m.pages) ? (m.pages.length ? '📚 book p. ' + m.pages.slice().sort((a, b) => a - b).join(', ')
        : '📚 no matching pages in the book') : '';
      const tagText = [tag ? tag + pages : (pages ? 'Photos' + pages : ''), bp].filter(Boolean).join(' · ');
      wrap.innerHTML = (tagText ? '<div class="tag">' + esc(tagText) + '</div>' : '')
        + (pics.length ? '<div class="pics' + (pics.length === 1 ? ' one' : '') + '"></div>' : '')
        + (m.text ? '<div class="bubble">' + esc(m.text) + '</div>' : '');
      pics.forEach((src, k) => {
        const im = document.createElement('img'); im.alt = 'page ' + (k + 1); if (src) im.src = src;
        im.onclick = () => call('viewPhoto', S.chatId, index, k);
        wrap.querySelector('.pics').appendChild(im);
      });
    } else {
      wrap.className = 'msg ai' + (m.error ? ' err' : '');
      wrap.innerHTML = '<div class="card md"></div><div class="acts"></div>';
      const card = wrap.querySelector('.card');
      const who = aiLabel(m);
      const head = who ? '<div class="ai-label ' + (m.ai || '') + '"><i></i>' + esc(who)
        + (m.second ? ' · second opinion' : '') + '</div>' : '';
      if (m.error) card.innerHTML = head + '<p>⚠️ ' + esc(m.text) + '</p>';
      else card.innerHTML = head + (m.note ? '<p class="ai-note">' + esc(m.note) + '</p>' : '') + pdfCard(m) + PhysicsRender.render(m.text, false);
      const pc = card.querySelector('.pdf-card');
      if (pc) {
        pc.querySelector('.open').onclick = () => call('openPdf', S.chatId, index, false);
        pc.querySelector('.share').onclick = () => call('openPdf', S.chatId, index, true);
      }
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
  function pdfCard(m) {
    if (!m.pdf) return '';
    return '<div class="pdf-card"><span class="big">📝</span><div class="t"><b>Marked script'
      + (m.score ? ': ' + esc(m.score) : '') + '</b>Red-ink marks on every page + marks grid</div>'
      + '<button class="open">Open</button><button class="share">Share</button></div>';
  }
  function lastUserIndex() {
    for (let i = S.msgs.length - 1; i >= 0; i--) if (S.msgs[i].role === 'user') return i;
    return -1;
  }

  function bookBanner() {
    const old = $('.book-banner'); if (old) old.remove();
    $('#input').placeholder = S.book ? 'Ask from this book…' : PLACE[S.mode];
    if (!S.book) return;
    const b = document.createElement('div'); b.className = 'book-banner';
    b.innerHTML = '<span>📚</span><div class="t"><b></b><small>Asking from this book. Say "page 45" to use exact pages.</small></div>'
      + '<button>Open</button>';
    b.querySelector('b').textContent = S.book.name;
    b.querySelector('button').onclick = () => call('openBook', S.book.id);
    $('#msgs').parentNode.insertBefore(b, $('#msgs'));
  }

  function renderAll() {
    bookBanner();
    const box = $('#msgs'); box.innerHTML = '';
    S.msgs.forEach((m, i) => box.appendChild(msgEl(m, i)));
    $('#welcome').hidden = S.msgs.length > 0 || !!S.book;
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
      if (S.mode === 'check') { $('#photoSheet').hidden = false; return; }
      toast(S.mode === 'check' ? 'Add a photo of your solution first' : 'Type a question first');
      return;
    }
    if (!S.hasKey) { openSettings(); toast('Add your Gemini key first'); return; }
    if (S.mode === 'check' && !S.attached && text.length < 40) {
      toast('Add photos or a PDF of your written answers (📷), or type your full answer');
      return;
    }
    const ok = call('send', S.chatId || '', text, S.mode, S.mode === 'board' ? S.marks : 0, S.book ? S.book.id : '');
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
    /** all pages waiting to be sent, as a JSON list of thumbnails */
    onAttach(json) {
      const list = JSON.parse(json || '[]');
      S.attached = list.length;
      const box = $('#thumbs'); box.innerHTML = '';
      list.forEach((src, k) => {
        const d = document.createElement('div'); d.className = 'th';
        d.innerHTML = '<img alt=""><b>' + (k + 1) + '</b><button aria-label="Remove page">✕</button>';
        if (src) d.querySelector('img').src = src;
        d.querySelector('button').onclick = () => call('removeAttach', k);
        box.appendChild(d);
      });
      $('#attachCount').textContent = list.length === 1 ? '1 page' : list.length + ' pages';
      $('#attach').hidden = list.length === 0;
      $('#photoSheet').hidden = true;
      if (list.length) box.scrollLeft = box.scrollWidth;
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
      if (!$('#booksPage').hidden) { $('#booksPage').hidden = true; return true; }
      if (!$('#drawer').hidden) { $('#drawer').hidden = true; return true; }
      if (!$('#photoSheet').hidden) { $('#photoSheet').hidden = true; return true; }
      if (S.msgs.length && !S.busy) { newChat(); return true; }
      return false;
    }
  };

  // ------------------------------------------------------------------ chats
  function newChat(book) {
    if (S.busy) call('stop');
    S.chatId = ''; S.msgs = []; S.book = book && book.id ? book : null;
    $('#booksPage').hidden = true;
    renderAll(); $('#drawer').hidden = true;
    setMode('ask');
  }
  function openChat(id) {
    const j = call('openChat', id); if (!j) return;
    const c = JSON.parse(j);
    S.chatId = c.id; S.msgs = c.messages || [];
    S.book = c.book ? { id: c.book, name: c.bookName || 'Book' } : null;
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
      row.querySelector('b').textContent = (c.book ? '📚 ' : '') + (c.title || 'Photo question');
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
    const on = document.querySelector('.mode.on');
    if (on) on.scrollIntoView({ inline: 'nearest', block: 'nearest' });
    $('#marksRow').hidden = m !== 'board';
    $('#chapters').hidden = !((m === 'quiz' || m === 'teach') && !modeRunning(m));
    $('#input').placeholder = S.book ? 'Ask from this book…' : PLACE[m];
    if (m === 'check' && !S.attached && !quiet) $('#photoSheet').hidden = false;
  }
  function modeRunning(m) {
    return S.msgs.some((x) => x.role === 'user' && x.mode === m);
  }
  function fillTopics() {
    const chips = $('#chapters'); chips.innerHTML = '';
    (TOPICS[S.settings.level] || SCHOOL).forEach((c) => {
      const b = document.createElement('button'); b.className = 'chap'; b.textContent = c;
      b.onclick = () => send(S.mode === 'teach' ? 'Teach me ' + c + '.' : 'Quiz me on ' + c + '.');
      chips.appendChild(b);
    });
  }
  function setMarks(n) {
    S.marks = n;
    $$('.mk').forEach((b) => b.classList.toggle('on', +b.dataset.m === n));
  }

  // ------------------------------------------------------------------ My Books
  function size(n) {
    if (n >= 1073741824) return (n / 1073741824).toFixed(2) + ' GB';
    if (n >= 1048576) return (n / 1048576).toFixed(1) + ' MB';
    return Math.max(1, Math.round(n / 1024)) + ' KB';
  }
  function openBooks() {
    $('#drawer').hidden = true;
    renderBooks(call('listBooks') || '[]');
    $('#booksPage').hidden = false;
  }
  function renderBooks(json) {
    const list = JSON.parse(json || '[]');
    const box = $('#bookList'); box.innerHTML = '';
    if (!list.length) box.innerHTML = '<p class="small center">No books yet.</p>';
    list.forEach((b) => {
      const c = document.createElement('section'); c.className = 'card';
      const status = b.indexing ? 'Reading pages… ' + (b.done || 0) + '/' + b.pages
        : b.text ? 'Searchable' : 'Scanned: mention page numbers';
      c.innerHTML = '<div class="book"><span class="ic">📘</span><div class="t"><b></b><span></span></div></div>'
        + '<div class="acts2"><button class="pill primary ask">Ask from this book</button>'
        + '<button class="pill open">Open PDF</button><button class="pill danger del" aria-label="Delete">🗑</button></div>';
      c.querySelector('b').textContent = b.name;
      c.querySelector('.t span').textContent = b.pages + ' pages · ' + size(b.size || 0) + ' · ' + status;
      c.querySelector('.ask').onclick = () => { newChat({ id: b.id, name: b.name }); setMode('ask', true); $('#input').focus(); };
      c.querySelector('.open').onclick = () => call('openBook', b.id);
      const del = c.querySelector('.del');
      del.onclick = () => {
        if (!del.dataset.armed) { del.dataset.armed = '1'; del.textContent = 'Tap again to delete'; return; }
        call('deleteBook', b.id);
        if (S.book && S.book.id === b.id) newChat();
      };
      box.appendChild(c);
    });
  }
  window.App.onBooks = (json) => renderBooks(json);
  window.App.onBookProgress = (stage, pct) => {
    const p = $('#bookProg'), btn = $('#addBook');
    if (stage === 'done' || stage === 'error') { p.hidden = true; btn.disabled = false; btn.style.opacity = ''; return; }
    p.hidden = false; btn.disabled = true; btn.style.opacity = '.5';
    $('#bookBar').style.width = (pct < 0 ? 30 : pct) + '%';
    $('#bookProgText').textContent = stage === 'copy' ? 'Saving the PDF on your phone… ' + (pct < 0 ? '' : pct + '%')
      : stage === 'read' ? 'Reading the pages so I can search them… ' + pct + '%' : 'Opening…';
  };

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
    S.attached = 0; $('#attach').hidden = true; $('#thumbs').innerHTML = '';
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


    $('#menuBtn').onclick = showChats;
    $('#newBtn').onclick = () => newChat(); $('#newBtn2').onclick = () => newChat();
    $('#setBtn').onclick = openSettings;
    $('#booksBtn').onclick = openBooks;
    $('#addBook').onclick = () => call('addBook');
    $('#sendBtn').onclick = () => send();
    $('#camBtn').onclick = () => { $('#photoSheet').hidden = false; };
    $('#takePhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'camera'); };
    $('#pickPhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'gallery'); };
    $('#pickPdf').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'pdf'); };
    $('#checkStarter').onclick = () => { setMode('check', true); $('#photoSheet').hidden = false; };
    $('#attachX').onclick = () => { call('clearAttach'); clearAttachUi(); };
    $('#micBtn').onclick = () => { $('#micBtn').classList.add('listening'); call('voice', S.settings.lang); };
    $('#input').addEventListener('input', autoGrow);
    $$('.mode').forEach((b) => { b.onclick = () => setMode(b.dataset.mode); });
    $$('.mk').forEach((b) => { b.onclick = () => setMarks(+b.dataset.m); });
    $$('.starter[data-q]').forEach((b) => {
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
