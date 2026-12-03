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
  const MODE_TAG = { ask: '', teach: 'Teach me', board: 'Exam answer', quiz: 'Quiz', check: 'Check my work', paper: 'Question paper' };
  const PLACE = {
    paper: 'Or type: e.g. 35 marks paper on Optics, with answers',
    ask: 'Ask a physics question…',
    teach: 'What should I teach you?',
    board: 'Which question should I answer for the exam?',
    quiz: 'Pick a chapter, or type your answer…',
    check: 'Add pages (📷), then send'
  };

  const S = {
    chatId: '', msgs: [], mode: 'ask', marks: 3, attached: 0, busy: false,
    settings: { lang: 'en', level: 'board', theme: 'light', size: 'm', ai: 'auto', cmodel: 'sonnet', first: 'claude', omodel: 'smart', easy: 'gemini', medium: 'openai', hard: 'claude', teamhard: 'off', strong: 'on' }, hasKey: false,
    keys: { claude: false, openai: false, gemini: false },
    liveEl: null, liveText: '', raf: 0, nextLv: ''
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
  const NAMES = { claude: 'Claude', openai: 'ChatGPT', gemini: 'Gemini' };
  function multi() { return S.settings.ai === 'auto' || S.settings.ai === 'all'; }
  function keyCount() { return ['claude', 'openai', 'gemini'].filter((k) => S.keys[k]).length; }
  function aiSummary(cname) {
    if (multi()) {
      const have = ['claude', 'openai', 'gemini'].filter((k) => S.keys[k]);
      if (have.length >= 2) return (S.settings.ai === 'all' ? 'All ' : 'Auto · ') + have.length + ' AIs';
      if (have.length === 1) return have[0] === 'claude' ? cname : NAMES[have[0]];
      return 'Auto';
    }
    return S.settings.ai === 'claude' ? cname : NAMES[S.settings.ai] || 'Gemini';
  }

  const LV = { easy: 'Easy', medium: 'Medium', hard: 'Hard' };
  const AGENT = { easy: 'Quick tutor', medium: 'Step-by-step teacher', hard: 'Expert solver' };
  /** which AI answers a question of this level, with the current settings */
  function aiFor(lv) {
    const have = ['claude', 'openai', 'gemini'].filter((k) => S.keys[k]);
    if (!have.length) return '';
    if (S.settings.ai === 'auto' && have.length >= 2) {
      const want = S.settings[lv];
      const pick = S.keys[want] ? want
        : ({ easy: ['gemini', 'openai', 'claude'], medium: ['openai', 'claude', 'gemini'], hard: ['claude', 'openai', 'gemini'] }[lv]).find((k) => S.keys[k]);
      return pick;
    }
    if (S.settings.ai === 'all') return S.settings.first;
    return S.keys[S.settings.ai] ? S.settings.ai : have[0];
  }
  function aiLong(ai, lv) {
    if (!ai) return '';
    const strong = lv === 'hard' && S.settings.strong === 'on';
    return NAMES[ai] + (strong && ai === 'claude' ? ' Opus' : strong && ai === 'openai' ? ' Best' : '');
  }
  function setNextLv(lv) {
    S.nextLv = lv;
    const b = $('#lvBtn');
    b.textContent = lv ? { easy: '🟢 Easy', medium: '🟡 Medium', hard: '🔴 Hard' }[lv] : '🎯 Auto';
    b.classList.toggle('set', !!lv);
  }
  function openLvSheet() {
    $$('#lvSheet [data-sub]').forEach((el) => {
      const lv = el.dataset.sub;
      el.textContent = lv ? AGENT[lv] + ' · ' + aiLong(aiFor(lv), lv)
        : 'The app reads the question and picks the level, the teaching agent and the AI';
    });
    $$('#lvSheet .lv-opt').forEach((b) => b.classList.toggle('on', b.dataset.lv === S.nextLv));
    $('#lvSheet').hidden = false;
  }

  // ---- question paper maker
  const PAPERS = {"sem4": {"label": "Sem IV · 35 marks", "text": "WBCHSE Class XII Semester IV Physics, Full Marks 35, Time 2 Hours, all written. Official topic-wise pattern (Type 1 short answer 2 marks = 10; Type 2 short answer 3 marks = 15; Descriptive 5 marks = 10): Optics 3×2 + 1×3 + 1×5 = 14; Dual Nature of Matter 2×2 = 4; Atomic Nuclei 2×3 = 6; Electronic Devices 1×3 + 1×5 = 8; Communication 1×3 = 3. Sections: Section A — Short Answer Type I (2 marks each), Section B — Short Answer Type II (3 marks each), Section C — Descriptive (5 marks each).", "marks": 35}, "sem3": {"label": "Sem III · 35 MCQ", "text": "WBCHSE Class XII Semester III Physics, Full Marks 35, Time 1 Hour 15 Minutes, OMR: 35 MCQs of 1 mark each with options (A)–(D) on Electrostatics, Current Electricity, Magnetic Effects of Current & Magnetism, Electromagnetic Induction & Alternating Current, and Electromagnetic Waves, at the official paper's difficulty.", "marks": 35}, "full": {"label": "Full syllabus · 70", "text": "WBCHSE Class XII Physics full syllabus (Semester III + IV chapters), Full Marks 70, Time 3 Hours, in the old full-year HS style of the 2016–2024 board papers: Group A — 1-mark MCQs and very short answers, Group B — 2-mark, Group C — 3-mark, Group D — 5-mark questions (numericals, derivations and ray/circuit diagrams).", "marks": 70}};
  const SUBJ = 'Physics';
  const PS = { preset: 'sem4', choice: 'all', ans: 'yes' };
  function paperUi() {
    $$('#pPreset button').forEach((b) => b.classList.toggle('on', b.dataset.v === PS.preset));
    $$('#pChoice button').forEach((b) => b.classList.toggle('on', b.dataset.v === PS.choice));
    $$('#pAns button').forEach((b) => b.classList.toggle('on', b.dataset.v === PS.ans));
    $('#pCustom').hidden = PS.preset !== 'custom';
    const mcq = /MCQ/.test((PAPERS[PS.preset] || {}).label || '');
    $('#pChoice').parentElement && ($('#pChoice').style.opacity = mcq ? '.4' : '1');
  }
  function openPaper() { paperUi(); $('#paperSheet').hidden = false; }
  function makePaper() {
    const ch = $('#pChapters').value.trim();
    let t;
    if (PS.preset === 'custom') {
      const fm = Math.max(5, Math.min(100, parseInt($('#pMarks').value, 10) || 50));
      const time = $('#pTime').value.trim();
      t = 'Make a Physics question paper of Full Marks ' + fm + (time ? ', Time ' + time : '')
        + ', in the WBCHSE Higher Secondary written-paper style (short answer 2-mark and 3-mark questions and 5-mark descriptive'
        + ' questions as in the Semester IV pattern' + (fm >= 50 ? ', plus a Group A of 1-mark MCQs' : '') + '), marks distributed'
        + ' over the chapters in proportion to the board\'s weightage, adding up to exactly ' + fm + '.';
    } else {
      t = 'Make a full question paper: ' + PAPERS[PS.preset].text;
    }
    if (ch) t += ' Only these chapters: ' + ch + ' (keep the same types of questions and the same full marks, spread over these chapters).';
    if (!/MCQ/.test((PAPERS[PS.preset] || {}).label || '')) {
      t += PS.choice === 'or' ? ' Give internal choice in the board\'s 2X way: for each question set an alternative with "OR" (answer any one).'
        : ' All questions compulsory, no OR choices.';
    }
    t += PS.ans === 'yes' ? ' Add the answer key with step-wise marking scheme at the end.' : ' Paper only, no answers.';
    $('#paperSheet').hidden = true;
    setMode('paper', true);
    send(t);
  }
  /** "Save as PDF": lay the paper out on A4 and open Android's print screen */
  function printPaper(m) {
    const area = $('#printArea');
    area.innerHTML = PhysicsRender.render(m.text, false);
    markPaper(area);
    const first = (m.text.match(/Class[^\n]*/) || [''])[0].replace(/[*#]/g, '').trim();
    call('printPaper', (SUBJ + ' ' + first).slice(0, 60) || 'Question paper');
  }
  /** right-align the "[2]" marks at the end of each question, start the answer key on a new page */
  function markPaper(root) {
    root.querySelectorAll('p, li').forEach((el) => {
      const h = el.innerHTML;
      const mm = h.match(/\s*\[(\d+(?:\.5|½)?(?:\s*[×x]\s*\d+\s*=\s*\d+)?)\]\s*$/);
      if (mm) el.innerHTML = h.slice(0, mm.index) + ' <span class="qm">[' + mm[1] + ']</span>';
    });
    root.querySelectorAll('h2, h3').forEach((h) => { if (/answer key/i.test(h.textContent)) h.classList.add('newpage'); });
  }

  // ---- question-paper booklet PDF
  function bookletCard(m, index) {
    const b = m.booklet || {};
    const c = document.createElement('div');
    c.className = 'pdf-card bk-card';
    c.innerHTML = '<span class="big">📘</span><div class="t"><b>Question paper booklet</b>'
      + (b.serial ? 'Q.B. Sl. No. ' + esc(b.qb) + ' · Serial No. ' + esc(b.serial) : 'Board-style PDF')
      + '</div><div class="bk-btns"></div>';
    const btns = c.querySelector('.bk-btns');
    const btn = (t, f) => { const x = document.createElement('button'); x.textContent = t; x.onclick = f; btns.appendChild(x); };
    if (m.qpdf) {
      btn('Open', () => call('openPdf', S.chatId, index, false));
      btn('Share', () => call('openPdf', S.chatId, index, true));
    } else {
      btn(S.bookletBusy ? 'Making…' : 'Make PDF', () => makeBooklet(m, index));
    }
    btn('✍️ Check my answers', () => {
      setMode('check', true);
      $('#input').value = 'My answer script for Model Question Paper Serial No. ' + (b.serial || '') + ' (Q.B. Sl. No. '
        + (b.qb || '') + '). Check it against this paper.';
      autoGrow();
      $('#photoSheet').hidden = false;
    });
    return c;
  }
  function makeBooklet(m, index) {
    if (S.bookletBusy || !window.Booklet) return;
    S.bookletBusy = true;
    const chatId = S.chatId;
    Booklet.make(m, {
      render: (t) => PhysicsRender.render(t, false),
      fit: null,
      subject: SUBJ, short: 'PHYS', app: 'Physics AI',
      send: (i, n, b64) => call('paperPage', i, n, b64),
      done: (n) => call('paperDone', chatId, index, n),
      progress: (t) => toast(t)
    }).catch((e) => { S.bookletBusy = false; toast('Could not make the PDF: ' + e.message); });
  }

  function applyLook() {
    const r = document.documentElement;
    r.classList.toggle('dark', S.settings.theme === 'dark');
    r.classList.remove('fs-s', 'fs-m', 'fs-l'); r.classList.add('fs-' + (S.settings.size || 'm'));
    const cname = 'Claude ' + ({ haiku: 'Haiku', sonnet: 'Sonnet', opus: 'Opus' }[S.settings.cmodel] || '');
    const ai = aiSummary(cname);
    $('#levelNote').textContent = LEVEL_NOTE[S.settings.level] || '';
    fillTopics();
    $('#levelLabel').textContent = (LEVEL_NAME[S.settings.level] || 'Class 11–12')
      + (S.settings.lang === 'bn' ? ' · বাংলা' : '') + ' · ' + ai;
    const n = keyCount();
    $('#routeRow').hidden = S.settings.ai !== 'auto' || n < 2;
    $('#firstRow').hidden = !(S.settings.ai === 'all' || (S.settings.ai === 'auto' && S.settings.teamhard === 'on')) || n < 2;
    $$('#routeRow .seg.mini button').forEach((b) => b.classList.toggle('nokey', !S.keys[b.dataset.v]));
    const who = (lv) => NAMES[S.settings[lv]] + (S.keys[S.settings[lv]] ? '' : ' (no key: the next AI answers)');
    $('#aiNote').textContent = S.settings.ai === 'auto'
      ? (n >= 2
        ? 'Auto: the app reads each question, decides whether it is easy, medium or hard, and gives it to one AI — easy → '
          + who('easy') + ', medium → ' + who('medium') + ', hard → ' + who('hard') + '. A lesson or quiz stays with the AI '
          + 'that started it. If an AI fails, the next one answers. Each answer shows the level and who answered.'
          + (S.settings.teamhard === 'on' ? ' The hardest problems go to all AIs together and their answers are compared.' : '')
        : 'Auto: add at least two keys below and the AIs work together on hard problems. With one key, that AI answers.')
      : S.settings.ai === 'all'
        ? 'All together: every question is solved by all your AIs and checked against each other (lessons and quizzes '
          + 'by the main AI only). Most accurate, but slower and uses more credit.'
        : S.settings.ai === 'claude' ? 'Only Claude answers. Needs a Claude API key with credit.'
          : S.settings.ai === 'openai' ? 'Only ChatGPT answers. Needs an OpenAI API key with credit.'
            : 'Only Gemini answers, free, with limits per minute and per day.';
    $('#omodelNote').textContent = {
      fast: 'Fast (GPT-6.1 Terra): cheapest. Good for quick doubts and quizzes.',
      smart: 'Smart (GPT-6.2 Sol): fast and strong. Best value.',
      best: 'Best (GPT-6.2 Astra): OpenAI\'s strongest model. Slower and costs more. For the hardest problems.'
    }[S.settings.omodel] || '';
    $('#cmodelNote').textContent = {
      haiku: 'Haiku: cheapest and fastest. Good for quick doubts and quizzes.',
      sonnet: 'Sonnet: best value. Strong at physics derivations and numericals.',
      opus: 'Opus: strongest and about twice the price of Sonnet. For the hardest JEE problems.'
    }[S.settings.cmodel] || '';
    $$('.key-card').forEach((c) => c.classList.toggle('off', !multi() && c.dataset.ai !== S.settings.ai));
    $$('.seg[data-setting]').forEach((seg) => {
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
      const tagText = tag ? tag + pages : (pages ? 'Pages' + pages : '');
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
        + (m.second ? ' · second opinion' : '') + (m.level ? ' · ' + (m.agent || m.level) + ' · ' + m.level + (m.picked ? ' (your pick)' : '') : '') + (m.team ? teamBadge(m) : '') + '</div>' : '';
      if (m.error) card.innerHTML = head + '<p>⚠️ ' + esc(m.text) + '</p>';
      else card.innerHTML = head + (m.note ? '<p class="ai-note">' + esc(m.note) + '</p>' : '') + pdfCard(m) + PhysicsRender.render(m.text, false);
      const pc = card.querySelector('.pdf-card');
      if (pc) {
        pc.querySelector('.open').onclick = () => call('openPdf', S.chatId, index, false);
        pc.querySelector('.share').onclick = () => call('openPdf', S.chatId, index, true);
      }
      if (m.paper && !m.error) { card.classList.add('paper'); markPaper(card); card.insertBefore(bookletCard(m, index), card.children[1] || null); }
      if (m.team && !m.error) appendTeam(card, m);
      addActs(wrap, m, index);
    }
    return wrap;
  }

  function teamBadge(m) {
    const ok = m.team.filter((t) => !t.error).length;
    return ok >= 2 ? ' · checked with ' + ok + ' AIs' : '';
  }
  /** "See each AI's own answer": the separate solutions behind a team answer, drawn when opened */
  function appendTeam(card, m) {
    const d = document.createElement('details'); d.className = 'team';
    d.innerHTML = '<summary>See each AI\'s own answer (' + m.team.length + ')</summary>';
    d.addEventListener('toggle', () => {
      if (!d.open || d.dataset.done) return;
      d.dataset.done = '1';
      m.team.forEach((t) => {
        const one = document.createElement('div'); one.className = 'team-one';
        one.innerHTML = '<div class="ai-label ' + esc(t.ai) + '"><i></i>' + esc(NAMES[t.ai] || t.ai) + '</div>'
          + (t.error ? '<p>⚠️ ' + esc(t.error) + '</p>' : PhysicsRender.render(t.text, false));
        d.appendChild(one);
      });
    });
    card.appendChild(d);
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
      const since = S.msgs.slice(lastUserIndex() + 1);
      const teamDone = since.some((x) => x.team && !x.error);
      ['claude', 'openai', 'gemini'].forEach((other) => {
        if (teamDone || !m.ai || other === m.ai || !S.keys[other]) return;
        if (since.some((x) => x.ai === other && !x.error)) return;
        add('Ask ' + NAMES[other] + ' too', () => call('secondOpinion', S.chatId, other));
        a.lastChild.className = 'other';
      });
      add('↻ Try again', () => retry());
    }
  }

  function aiLabel(m) {
    const model = m.model || '';
    if (m.ai === 'claude' || model.startsWith('claude')) {
      const f = (model.match(/claude-([a-z]+)/) || [])[1];
      return 'Claude' + (f ? ' ' + f.charAt(0).toUpperCase() + f.slice(1) : '');
    }
    if (m.ai === 'openai' || model.startsWith('gpt')) {
      const v = (model.match(/^gpt-([0-9.]+)-([a-z]+)/) || []);
      return 'ChatGPT' + (v[2] ? ' · ' + v[2].charAt(0).toUpperCase() + v[2].slice(1) : '');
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
    b.innerHTML = '🔑 First add your ' + ({ claude: 'Claude', openai: 'ChatGPT (OpenAI)', gemini: 'free Gemini' }[S.settings.ai] || 'Claude, ChatGPT or Gemini') + ' key. <button>Open settings</button>';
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
    if (!S.hasKey) { openSettings(); toast('Add an AI key in Settings first'); return; }
    if (S.mode === 'check' && !S.attached && text.length < 40) {
      toast('Add photos or a PDF of your written answers (📷), or type your full answer');
      return;
    }
    call('setNextLevel', S.nextLv);
    const ok = call('send', S.chatId || '', text, S.mode, S.mode === 'board' ? S.marks : 0);
    if (ok) setNextLv('');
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
    /** team mode: which AIs are still solving, and who is comparing the answers */
    onTeam(chatId, json) {
      if (chatId !== S.chatId || !S.liveEl || S.liveText) return;
      const j = JSON.parse(json);
      const chips = j.ais.map((x) => '<span class="tm ' + x.state + ' ' + esc(x.ai) + '">' + esc(NAMES[x.ai] || x.ai)
        + (x.state === 'ok' ? ' ✓' : x.state === 'fail' ? ' ✗' : ' …') + '</span>').join('');
      const head = j.judge ? 'Comparing the answers — ' + (NAMES[j.judge] || j.judge) + ' is checking them'
        : 'Hard problem: ' + j.ais.length + ' AIs are solving it together';
      S.liveEl.querySelector('.card').innerHTML = '<div class="team-live"><b>' + esc(head) + '</b><div class="tms">' + chips
        + '</div></div><div class="typing"><i></i><i></i><i></i></div>';
      scrollDown(false);
    },
    /** Auto mode: how hard the question looked, and which AI got it */
    onRoute(chatId, level, ai, agent) {
      if (chatId !== S.chatId || !S.liveEl || S.liveText) return;
      const note = S.liveEl.querySelector('.thinking-note');
      const lv = { easy: 'Easy question', medium: 'Medium problem', hard: 'Hard problem' }[level] || 'Question';
      if (note) note.textContent = lv + ' → ' + (agent || 'teacher') + ' · '
        + (ai === 'team' ? 'all AIs together…' : aiLong(ai, level) + ' is working…');
    },
    /** the booklet PDF is saved (json = the updated chat), or failed (json = '') */
    onPaperPdf(chatId, index, json) {
      S.bookletBusy = false;
      if (!json || chatId !== S.chatId) return;
      S.msgs = JSON.parse(json).messages || [];
      renderAll();
      toast('PDF ready — Q.B. booklet saved');
      call('openPdf', chatId, index, false);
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
      const lastIdx = S.msgs.length - 1, lastMsg = S.msgs[lastIdx];
      if (lastMsg && lastMsg.paper && lastMsg.booklet && !lastMsg.qpdf && !lastMsg.error) setTimeout(() => makeBooklet(lastMsg, lastIdx), 300);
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
      if (!$('#lvSheet').hidden) { $('#lvSheet').hidden = true; return true; }
      if (!$('#paperSheet').hidden) { $('#paperSheet').hidden = true; return true; }
      if (!$('#settings').hidden) { closeSettings(); return true; }
      if (!$('#rangeSheet').hidden) { closeRange(); return true; }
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
    const on = document.querySelector('.mode.on');
    if (on) on.scrollIntoView({ inline: 'nearest', block: 'nearest' });
    $('#marksRow').hidden = m !== 'board';
    $('#chapters').hidden = !((m === 'quiz' || m === 'teach') && !modeRunning(m));
    $('#input').placeholder = PLACE[m];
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

  // ------------------------------------------------------------------ big PDFs
  window.App.onPdfProgress = (stage, pct) => {
    const p = $('#pdfProg');
    if (stage === 'done') { p.hidden = true; return; }
    p.hidden = false;
    $('#pdfBar').style.width = (pct < 0 ? 30 : pct) + '%';
    $('#pdfProgText').textContent = stage === 'copy' ? 'Opening the PDF… ' + (pct < 0 ? '' : pct + '%')
      : 'Reading pages… ' + pct + '%';
  };
  window.App.onPdfAsk = (count, room) => {
    $('#rangeTitle').textContent = 'This PDF has ' + count + ' pages';
    $('#rangeNote').textContent = 'You can add up to ' + room + ' pages to one question. Which pages should I use?';
    $('#rangeFrom').value = 1; $('#rangeTo').value = Math.min(count, room);
    $('#rangeFrom').max = count; $('#rangeTo').max = count;
    S.rangeMax = { count, room };
    $('#rangeSheet').hidden = false;
  };
  function closeRange() { $('#rangeSheet').hidden = true; call('pdfCancel'); }

  // ------------------------------------------------------------------ settings page
  function keyCard(which) { return document.querySelector('.key-card[data-ai="' + which + '"]'); }
  function showKeyStatus(j) {
    [['claude', j.hasClaude, j.maskedClaude], ['openai', j.hasOpenai, j.maskedOpenai], ['gemini', j.hasKey, j.masked]].forEach(([w, has, masked]) => {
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
    S.keys = { claude: !!st.hasClaude, openai: !!st.hasOpenai, gemini: !!st.hasGemini };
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
    S.keys = { claude: !!st.hasClaude, openai: !!st.hasOpenai, gemini: !!st.hasGemini };
    applyLook();


    $('#menuBtn').onclick = showChats;
    $('#newBtn').onclick = newChat; $('#newBtn2').onclick = newChat;
    $('#setBtn').onclick = openSettings;
    $('#rangeCancel').onclick = closeRange;
    $('#rangeOk').onclick = () => {
      const m = S.rangeMax || { count: 1, room: 50 };
      let a = Math.round(+$('#rangeFrom').value || 1), b = Math.round(+$('#rangeTo').value || a);
      a = Math.max(1, Math.min(a, m.count)); b = Math.max(1, Math.min(b, m.count));
      if (b < a) [a, b] = [b, a];
      if (b - a + 1 > m.room) { toast('Up to ' + m.room + ' pages at a time. Pick a shorter range.'); return; }
      $('#rangeSheet').hidden = true;
      call('pdfRange', a, b);
    };
    $('#sendBtn').onclick = () => send();
    $('#camBtn').onclick = () => { $('#photoSheet').hidden = false; };
    $('#takePhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'camera'); };
    $('#pickPhoto').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'gallery'); };
    $('#pickPdf').onclick = () => { $('#photoSheet').hidden = true; call('attach', 'pdf'); };
    $('#checkStarter').onclick = () => { setMode('check', true); $('#photoSheet').hidden = false; };
    $('#attachX').onclick = () => { call('clearAttach'); clearAttachUi(); };
    $('#micBtn').onclick = () => { $('#micBtn').classList.add('listening'); call('voice', S.settings.lang); };
    $('#input').addEventListener('input', autoGrow);
    $$('.mode').forEach((b) => { b.onclick = () => { setMode(b.dataset.mode); if (b.dataset.mode === 'paper') openPaper(); }; });
    $$('#pPreset button').forEach((b) => { b.onclick = () => { PS.preset = b.dataset.v; paperUi(); }; });
    $$('#pChoice button').forEach((b) => { b.onclick = () => { PS.choice = b.dataset.v; paperUi(); }; });
    $$('#pAns button').forEach((b) => { b.onclick = () => { PS.ans = b.dataset.v; paperUi(); }; });
    $('#pMake').onclick = makePaper;
    $$('#paperSheet [data-close]').forEach((x) => { x.onclick = () => { $('#paperSheet').hidden = true; }; });
    $('#lvBtn').onclick = openLvSheet;
    $$('#lvSheet .lv-opt').forEach((b) => { b.onclick = () => { setNextLv(b.dataset.lv); $('#lvSheet').hidden = true; }; });
    $$('#lvSheet [data-close]').forEach((x) => { x.onclick = () => { $('#lvSheet').hidden = true; }; });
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
        if (w.id === 'settings') closeSettings(); else if (w.id === 'rangeSheet') closeRange(); else w.hidden = true;
      };
    });

    // settings
    $$('.seg[data-setting]').forEach((seg) => seg.querySelectorAll('button').forEach((b) => {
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
