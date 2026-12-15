'use strict';
/**
 * Physics AI for Windows. The same doubt solver as the phone app, with the same screen (web/), the same teacher and the
 * same three AIs: the app judges how hard each question is and gives it to the right AI; free Gemini reads photos,
 * draws diagrams and checks answers; Claude or ChatGPT only think and write.
 */
const { app, BrowserWindow, ipcMain, dialog, shell, clipboard, nativeImage, safeStorage, Menu, session, systemPreferences } = require('electron');
const MAC = process.platform === 'darwin';
const fs = require('fs');
const path = require('path');
const ai = require('./core/ai');
const saver = require('./core/saver');
const router = require('./core/router');
const Store = require('./core/store');
const Chats = require('./core/chats');
const listen = require('./core/listen');
const P = require('./prompts.json');

const SUBJECT = 'physics';
const APP = 'Physics AI';
const MAX_TURNS = 16, MAX_PHOTOS_SENT = 4;
const NAMES = { claude: 'Claude', openai: 'ChatGPT', gemini: 'Gemini' };
const aiName = (a) => NAMES[a] || 'Gemini';
const paid = (a) => a === 'claude' || a === 'openai';

if (!app.requestSingleInstanceLock()) { app.quit(); }

let win = null, store = null, chats = null, current = null, nextLevel = '', pageReady = false;
const queued = [];
let pending = null;   // {photo: Buffer, thumb: Buffer}

function js(code) {
  if (!win || win.isDestroyed()) return;
  if (!pageReady) { queued.push(code); return; }
  win.webContents.executeJavaScript(code).catch(() => {});
}
const q = (s) => JSON.stringify(s == null ? '' : String(s));
const toast = (m) => js('App.toast(' + q(m) + ')');
const route = (id, t) => js('App.onRoute(' + q(id) + ',' + q(t) + ')');

function teacher(lang, share) { return P.system[SUBJECT + '|' + (lang === 'bn' ? 'bn' : 'en') + '|' + (share ? 1 : 0)] + (P.exam[store.get('exam')] || ''); }

// ------------------------------------------------------------------ photos

/** A photo for the AI (longest side 2000 px) and a small one for the screen. */
function preparePhoto(img) {
  if (!img || img.isEmpty()) throw new Error('Could not open that picture.');
  const s = img.getSize();
  const scale = (max) => (Math.max(s.width, s.height) > max ? img.resize(s.width >= s.height ? { width: max, quality: 'best' } : { height: max, quality: 'best' }) : img);
  return { photo: scale(2000).toJPEG(88), thumb: scale(480).toJPEG(80) };
}
function attachImage(img) {
  try {
    pending = preparePhoto(img);
    js('App.onAttach(' + q('data:image/jpeg;base64,' + pending.thumb.toString('base64')) + ')');
  } catch (e) { pending = null; toast(e.message); }
}

// ------------------------------------------------------------------ the conversation sent to an AI

function lastUser(chat) {
  const ms = chat.messages || [];
  for (let i = ms.length - 1; i >= 0; i--) if (ms[i].role === 'user') return ms[i];
  return {};
}
function previousAnswer(chat) {
  const ms = chat.messages || [];
  let skipped = false;
  for (let i = ms.length - 1; i >= 0; i--) {
    if (ms[i].role === 'user') { if (!skipped) skipped = true; } else if (skipped && !ms[i].error) return ms[i];
  }
  return null;
}

/** useRead: a photo free Gemini already read out goes as that text, so a paid model does not pay to look at it. */
function contents(chat, useRead) {
  const ms = chat.messages || [];
  const start = Math.max(0, ms.length - MAX_TURNS);
  let left = MAX_PHOTOS_SENT;
  const send = [];
  for (let i = ms.length - 1; i >= start; i--) { const n = Chats.imgs(ms[i]).length; if (n > 0 && n <= left) { send[i] = true; left -= n; } }
  const out = [];
  let lastRole = '', parts = null;
  for (let i = start; i < ms.length; i++) {
    const m = ms[i];
    if (m.error) continue;
    const role = m.role === 'model' ? 'model' : 'user';
    if (!out.length && role === 'model') continue;
    if (role !== lastRole) { parts = []; out.push({ role, parts }); lastRole = role; }
    if (role === 'user') {
      let imgs = Chats.imgs(m);
      const read = useRead ? (m.read || '') : '';
      if (read) { parts.push({ text: '[My photo of the question, read out exactly by another AI:]\n' + read }); imgs = []; }
      for (const n of imgs) {
        if (!send[i]) { parts.push({ text: '[The student sent a photo here earlier.]' }); break; }
        const f = chats.image(chat.id, n);
        if (f) parts.push({ inlineData: { mimeType: 'image/jpeg', data: fs.readFileSync(f).toString('base64') } });
      }
      parts.push({ text: (m.text || '').trim() || "I can't understand this question in the photo. Solve it and explain it to me." });
    } else {
      parts.push({ text: m.text || '' });
    }
  }
  return out;
}

// ------------------------------------------------------------------ who answers

const levelName = (l) => (l === router.EASY ? 'easy' : l === router.HARD ? 'hard' : 'medium');
const levelNum = (s) => (s === 'easy' ? router.EASY : s === 'hard' ? router.HARD : router.MEDIUM);

/** The student's pick; a short follow-up keeps the level (and teacher) of the answer it is about; else judged. */
function levelOf(chat) {
  const u = lastUser(chat);
  if (/^(easy|medium|hard)$/.test(u.hard || '')) return levelNum(u.hard);
  const t = (u.text || '').trim();
  const photos = Chats.imgs(u).length;
  const prev = previousAnswer(chat);
  if (prev && !photos && t.length < 140 && prev.level) return levelNum(prev.level);
  return router.level(t, photos);
}

/** The cheapest AI for a side job: free Gemini, else the smallest paid model. */
function cheapest() {
  const o = [];
  if (store.has('gemini')) o.push('gemini');
  if (store.paidAllowed()) for (const a of ['claude', 'openai']) if (store.has(a)) o.push(a);
  return o;
}
function checker(solver) {
  for (const a of ['gemini', 'claude', 'openai']) if (a !== solver && store.has(a) && (a === 'gemini' || store.paidAllowed())) return a;
  return null;
}

/** Job 1: free Gemini writes out the newest photo once; a paid solver then reads text instead of the picture. */
async function readPhoto(chat, call, id, steps) {
  const u = lastUser(chat);
  if (!Chats.imgs(u).length || u.read || !store.has('gemini')) return;
  route(id, '📷 Gemini is reading the photo (free)…');
  try {
    const parts = [];
    for (const n of Chats.imgs(u)) { const f = chats.image(id, n); if (f) parts.push({ inlineData: { mimeType: 'image/jpeg', data: fs.readFileSync(f).toString('base64') } }); }
    if (!parts.length) return;
    parts.push({ text: 'Read out the question in this photo.' });
    const r = await ai.ask('gemini', store, { purpose: 'read photo', spent: [0] }, P.reader, [{ role: 'user', parts }], call);
    const t = r.text.trim();
    if (t.length > 15 && !t.includes('UNREADABLE')) { u.read = t; chats.save(chat); steps.push('Gemini read the photo'); }
  } catch (e) {
    if (e instanceof ai.Cancelled) throw e;
  }
}

/**
 * Who checks an answer. Free Gemini solved it: the small paid models check it, which costs almost nothing —
 * Claude Haiku for a medium problem, Claude Haiku AND ChatGPT Luna at the same time for a hard one. A paid AI
 * solved it: free Gemini checks.
 */
const beast = () => store.get('exam') === 'beast';
function checkers(solver, level) {
  if (beast()) return ['gemini', 'openai', 'claude'].filter((a) => a !== solver && store.has(a) && (a === 'gemini' || store.paidAllowed()));
  if (solver === 'gemini') {
    const o = store.paidAllowed() ? ['claude', 'openai'].filter((a) => store.has(a)) : [];
    return level === router.HARD ? o : o.slice(0, 1);
  }
  const c = checker(solver);
  return c ? [c] : [];
}
const names = (l) => l.map(aiName).join(' and ');

/** The other AIs check together like strict board examiners; only a real mistake gets the answer written again. */
async function doubleCheck(solver, level, lang, conv, r, call, onText, id, ctx) {
  const who = checkers(solver, level);
  if (!who.length || call.cancelled) return null;
  route(id, '🔎 ' + names(who) + (who.length > 1 ? ' are' : ' is') + ' checking the answer against the board rules…');
  const conv2 = JSON.parse(JSON.stringify(conv));
  conv2.push({ role: 'model', parts: [{ text: r.text }] });
  conv2.push({ role: 'user', parts: [{ text: 'Check the answer above as the strict examiner described. JSON only.' }] });
  const vs = await Promise.all(who.map((w) => ai.ask(w, store, Object.assign({}, ctx, { tier: beast() ? 't2' : solver === 'gemini' ? 't0' : 't1', cap: 2500, effort: 'low', purpose: 'check' }), P.verify, conv2, call)
    .then((x) => verdict(x.text)).catch(() => null)));
  if (call.cancelled) throw new ai.Cancelled();
  const found = [], ok = [], issues = [];
  let fin = '';
  vs.forEach((v, i) => {
    if (!v) return;
    const is = Array.isArray(v.issues) ? v.issues : [];
    if (String(v.severity).toLowerCase() === 'major' && is.length) {
      found.push(who[i]);
      for (const x of is) issues.push(aiName(who[i]) + ': ' + x);
      if (!fin && v.final) fin = String(v.final).trim();
    } else ok.push(who[i]);
  });
  if (!found.length) return ok.length ? { r, tag: 'ok:' + ok.join('+') } : null;
  const tag = found.join('+');
  let redo = solver;
  if (store.paidAllowed()) { if (store.has('claude')) redo = 'claude'; else if (store.has('openai')) redo = 'openai'; }
  else redo = store.has('gemini') ? 'gemini' : solver;
  const redoSize = beast() ? 3 : 2;   // Claude Sonnet / ChatGPT Sol; Beast and ↻ Try again: Opus
  route(id, '✏️ A mistake was found — ' + aiName(redo) + ' is writing it again carefully…');
  let note = '\n\n[A STRICT EXAMINER CHECKED A FIRST DRAFT OF THIS ANSWER AND FOUND POSSIBLE MISTAKES:\n';
  for (const i of issues.slice(0, 8)) note += '- ' + i + '\n';
  if (fin) note += "The examiner's own final answer: " + fin + '\n';
  note += 'Check each point yourself (the examiner can also be wrong), then write the complete, correct answer from the start in the usual parts, following the board rules. Do not mention the draft or the examiner.]';
  try {
    const sys = teacher(lang, paid(redo) && cheapest().length > 0) + note;
    const r2 = await ai.ask(redo, store, Object.assign({}, ctx, { tier: 't' + redoSize, cap: 12000, effort: saver.effort(redoSize), purpose: 'rewrite after check' }), sys, conv, call, onText);
    return { r: r2, tag: 'fixed:' + tag };
  } catch (e) {
    if (e instanceof ai.Cancelled) throw e;
    let w = r.text + '\n\n> ⚠️ **Check:** ' + names(found) + ' found possible mistakes:';
    for (const i of issues.slice(0, 8)) w += '\n> - ' + i;
    onText(w);
    return { r: Object.assign({}, r, { text: w }), tag: 'warn:' + tag };
  }
}
function verdict(reply) {
  const a = String(reply || '').indexOf('{'), b = String(reply || '').lastIndexOf('}');
  if (a < 0 || b <= a) return null;
  try { const o = JSON.parse(reply.slice(a, b + 1)); return o.severity ? o : null; } catch (e) { return null; }
}

/** Job 2: the solver only describes each diagram; the cheapest AI draws it as SVG. */
async function drawDiagrams(text, question, call, onText, id, steps, ctx) {
  const re = /```\s*draw\s*\n([\s\S]*?)```/g;
  if (!re.test(text)) return text;
  re.lastIndex = 0;
  const artists = cheapest();
  let out = '', last = 0, drawn = 0, who = null, m;
  while ((m = re.exec(text))) {
    const desc = m[1].trim();
    let svg = null;
    for (const a of artists) {
      route(id, '✏️ ' + aiName(a) + ' is drawing the diagram' + (a === 'gemini' ? ' (free)…' : '…'));
      try {
        const r = await ai.ask(a, store, Object.assign({}, ctx, { tier: 't0', cap: 4000, effort: 'low', purpose: 'draw diagram' }), P.artist[SUBJECT],
          [{ role: 'user', parts: [{ text: 'The question: ' + question + '\n\nDraw this diagram:\n' + desc }] }], call);
        const x = r.text.indexOf('<svg'), y = r.text.lastIndexOf('</svg>');
        if (x >= 0 && y > x) { svg = r.text.slice(x, y + 6); who = a; break; }
      } catch (e) {
        if (e instanceof ai.Cancelled) throw e;
      }
    }
    out += text.slice(last, m.index);
    if (svg) { out += '```svg\n' + svg + '\n```'; drawn++; } else out += '> 🖼️ **Diagram to draw:** ' + desc.replace(/\n/g, ' ');
    last = re.lastIndex;
    onText(out + text.slice(last));
  }
  out += text.slice(last);
  if (drawn) steps.push(aiName(who) + ' drew ' + (drawn === 1 ? 'the diagram' : drawn + ' diagrams'));
  return out;
}

// ------------------------------------------------------------------ one answer, made by three AIs

/** A short follow-up to an earlier answer ("didn't understand", "why step 3?", the buttons under an answer). */
function followUp(chat) {
  const u = lastUser(chat), prev = previousAnswer(chat);
  return !!(prev && !Chats.imgs(u).length && (u.text || '').trim().length < 140 && prev.level);
}
function joinParts(teach, board) {
  const k = teach.indexOf('===AFTER===');
  const before = (k < 0 ? teach : teach.slice(0, k)).trim(), after = k < 0 ? '' : teach.slice(k + 11).trim();
  return (before ? before + '\n\n' : '') + board.trim() + (after ? '\n\n' + after : '');
}

/**
 * One problem, each part by the AI that does it cheapest: free Gemini reads the photo, ChatGPT's small model solves
 * it (the board answer), free Gemini checks the working, Claude Haiku writes the explanation around it, free Gemini
 * draws the pictures. Throws if ChatGPT cannot solve it; then the usual way answers.
 */
async function team(chat, call, id, level, onText, steps, question, verify) {
  await readPhoto(chat, call, id, steps);
  const lang = store.get('lang');
  const conv = contents(chat, true);
  const sys = teacher(lang, store.has('gemini'));
  const ctx = { spent: [0], bill: [] };
  const bs = level === router.HARD ? 1 : 0;   // ChatGPT Terra for hard, Luna for medium
  route(id, '✍️ ChatGPT is solving it (the board answer)…');
  let b = await ai.ask('openai', store, Object.assign({}, ctx, { tier: 't' + bs, cap: level === router.HARD ? 9000 : 6000, effort: level === router.HARD ? 'medium' : 'low', purpose: 'solve' }), sys + P.boardOnly, conv, call, onText);
  let tag = '';
  if (verify && store.has('gemini')) {
    route(id, "🔎 Gemini is checking ChatGPT's working against the board rules (free)…");
    let v = null;
    try {
      const c2 = JSON.parse(JSON.stringify(conv));
      c2.push({ role: 'model', parts: [{ text: b.text }] });
      c2.push({ role: 'user', parts: [{ text: 'Check the answer above as the strict examiner described. JSON only.' }] });
      v = verdict((await ai.ask('gemini', store, Object.assign({}, ctx, { purpose: 'check' }), P.verify, c2, call)).text);
    } catch (e) { if (e instanceof ai.Cancelled) throw e; }
    const issues = v && Array.isArray(v.issues) ? v.issues : [];
    if (v && String(v.severity).toLowerCase() === 'major' && issues.length) {
      route(id, '✏️ Gemini found a mistake — ChatGPT is writing the board answer again carefully…');
      let note = '\n\n[A STRICT EXAMINER CHECKED A FIRST DRAFT OF THIS ANSWER AND FOUND POSSIBLE MISTAKES:\n';
      for (const i of issues.slice(0, 8)) note += '- ' + i + '\n';
      if (v.final) note += "The examiner's own final answer: " + String(v.final).trim() + '\n';
      note += 'Check each point yourself (the examiner can also be wrong), then write the complete, correct answer from the start in the usual parts, following the board rules. Do not mention the draft or the examiner.]';
      b = await ai.ask('openai', store, Object.assign({}, ctx, { tier: 't' + (bs + 1), cap: 9000, effort: 'medium', purpose: 'fix board answer' }), sys + P.boardOnly + note, conv, call, onText);
      tag = 'fixed:gemini';
    } else if (v) tag = 'ok:gemini';
  }
  route(id, '🧑‍🏫 Claude is writing the explanation around it…');
  let text = b.text, teachModel = '';
  try {
    const t = await ai.ask('claude', store, Object.assign({}, ctx, { tier: 't0', cap: 5000, purpose: 'teach' }), sys + P.teachAround + b.text, conv, call, (so) => onText(joinParts(so, b.text)));
    text = joinParts(t.text, b.text);
    teachModel = t.model;
  } catch (e) {
    if (e instanceof ai.Cancelled) throw e;
    steps.push('Claude could not write the explanation (' + ai.friendly('claude', e) + ')');
  }
  text = await drawDiagrams(text, question, call, onText, id, steps, ctx);
  const reply = { role: 'model', text, ai: 'team', model: b.model + (teachModel ? '+' + teachModel : ''), level: levelName(level),
    cost: Math.round(ctx.spent[0] * 1e7) / 1e7, inr: store.inr(), bill: ctx.bill };
  if (tag) reply.checked = tag;
  if (steps.length) reply.steps = steps;
  return reply;
}

function finish(chat, reply, call) {
  if (reply && Object.keys(reply).length) { reply.time = Date.now(); chat.messages.push(reply); }
  chat.time = Date.now();
  chats.save(chat);
  if (current === call) current = null;
  js('App.onDone(' + q(chat.id) + ',' + q(chats.toScreen(chat)) + ')');
}

/** Answers the newest message: easy → small model, medium → Sonnet / Sol, hard → Opus / Astra, checked by a second AI. */
async function answer(chat) {
  const id = chat.id;
  const call = ai.newCall();
  current = call;
  const u = lastUser(chat);
  const beastMode = beast();
  const level = beastMode ? router.HARD : levelOf(chat);
  const boost = u.boost || 0;
  const size = beastMode ? 3 : Math.min(3, (level === router.EASY ? 0 : level === router.MEDIUM ? 2 : 3) + boost);
  const verify = store.get('verify') === 'on' && level !== router.EASY;
  let order = store.order(level);
  if (beastMode) order = ['claude', 'openai', 'gemini'].filter((a) => store.has(a));   // Beast: the strongest model solves
  if (boost > 0) order = ['claude', 'openai'].filter((a) => order.includes(a)).concat(order.filter((a) => !paid(a)));
  if (!store.paidAllowed()) {
    if (!store.has('gemini')) {
      js('App.onStart(' + q(id) + ')');
      return finish(chat, { role: 'model', error: true, text: "Today's spending limit for Claude and ChatGPT (" + store.rupees(store.budget()) + ') is used up, so nothing was sent. It resets tomorrow. Raise the limit in Settings, or add a free Gemini key.' }, call);
    }
    toast("Today's paid limit is used up — the free Gemini key is answering.");
    order = ['gemini'];
  }
  // a follow-up to a three-AI answer: Claude Haiku explains again (cheap, and a good teacher)
  const prevA = previousAnswer(chat);
  const cheapFollow = !boost && followUp(chat) && prevA && prevA.ai === 'team';
  if (cheapFollow && store.has('claude') && store.paidAllowed()) order = ['claude'].concat(order.filter((a) => a !== 'claude'));
  js('App.onStart(' + q(id) + ')');
  if (order.length) route(id, (level === router.EASY ? 'Easy doubt' : level === router.HARD ? 'Hard problem' : 'Problem') + ' → ' + aiName(order[0]) + ' is solving it…');
  let partial = '', lastPush = 0, reply = {};
  const onText = (soFar) => {
    partial = soFar;
    const now = Date.now();
    if (now - lastPush > 90) { lastPush = now; js('App.onDelta(' + q(id) + ',' + q(soFar) + ')'); }
  };
  const notes = [];
  try {
    const steps = [];
    const split = !beastMode && level !== router.EASY && !boost && !followUp(chat) && store.get('ai') === 'auto' && store.has('claude') && store.has('openai') && store.paidAllowed();
    if (split) {
      try {
        reply = await team(chat, call, id, level, onText, steps, (u.text || '') + '\n' + (u.read || ''), verify);
      } catch (e) {
        if (e instanceof ai.Cancelled) throw e;
        notes.push('ChatGPT could not solve it (' + ai.friendly('openai', e) + '), so it was answered the usual way.');
        reply = {}; partial = ''; steps.length = 0;
      }
    }
    if (!beastMode && order.length && paid(order[0]) && !Object.keys(reply).length) await readPhoto(chat, call, id, steps);
    let question = u.text || '';
    if (u.read) question += '\n' + u.read;
    for (let i = 0; i < order.length && !Object.keys(reply).length; i++) {
      const who = order[i];
      const share = paid(who) && cheapest().length > 0;
      const conv = contents(chat, paid(who) && !beastMode);
      const sys = teacher(store.get('lang'), share);
      if (i > 0 || steps.length) route(id, aiName(who) + ' is solving it…');
      const ctx = { tier: 't' + (cheapFollow ? 0 : size), cap: beastMode ? 16000 : level === router.EASY ? 4000 : level === router.HARD ? 10000 : 7000, effort: saver.effort(size),
        purpose: levelName(level) + (boost ? ' (try again)' : ''), spent: [0], bill: [] };
      try {
        let r = await ai.ask(who, store, ctx, sys, conv, call, onText);
        if (r.text.includes('got cut off')) r = await ai.ask(who, store, Object.assign({}, ctx, { cap: 16000 }), sys, conv, call, onText);
        let checked = '';
        if (verify && r.text.length >= 200 && /Board answer|Exam answer|Full solution/.test(r.text)) {
          const dc = await doubleCheck(who, level, store.get('lang'), conv, r, call, onText, id, ctx);
          if (dc) { r = dc.r; checked = dc.tag; }
        }
        if (paid(r.ai) && cheapest().length) r = Object.assign({}, r, { text: await drawDiagrams(r.text, question, call, onText, id, steps, ctx) });
        reply = { role: 'model', text: r.text, model: r.model, ai: r.ai, level: levelName(level) };
        reply.cost = Math.round(ctx.spent[0] * 1e7) / 1e7;
        reply.inr = store.inr();
        if (ctx.bill.length) reply.bill = ctx.bill;
        if (checked) reply.checked = checked;
        if (notes.length) reply.note = notes.join(' ');
        if (steps.length) reply.steps = steps;
        break;
      } catch (e) {
        if (e instanceof ai.Cancelled) throw e;
        const why = ai.friendly(who, e);
        if (i === order.length - 1 || partial || call.cancelled) {
          reply = { role: 'model', error: true, ai: who, text: call.cancelled ? 'Stopped.' : (notes.length ? notes.join(' ') + '\n' : '') + aiName(who) + ': ' + why };
          break;
        }
        notes.push(aiName(who) + ' could not answer (' + why + '), so ' + aiName(order[i + 1]) + ' answered.');
        route(id, aiName(who) + ' could not answer → ' + aiName(order[i + 1]) + ' is solving it…');
      }
    }
  } catch (e) {
    reply = e instanceof ai.Cancelled || call.cancelled
      ? (partial ? { role: 'model', text: partial + '\n\n*(Stopped)*' } : {})
      : { role: 'model', error: true, text: ai.friendly('gemini', e) };
  }
  finish(chat, reply, call);
}

// ------------------------------------------------------------------ the bridge used by app.js (window.PA)

const bridge = {
  init() {
    const st = {};
    for (const n of ['lang', 'theme', 'size', 'ai', 'easy', 'medium', 'hard', 'verify', 'vlang', 'budget', 'exam', 'kbd']) st[n] = store.get(n);
    return JSON.stringify({ inr: store.inr(), hasKey: store.ready(), hasGemini: store.has('gemini'), hasClaude: store.has('claude'), hasOpenai: store.has('openai'), settings: st });
  },
  usageInfo() { return store.usage(); },
  setDark(dark) { if (win) win.setBackgroundColor(dark ? '#11121A' : '#F4F5FB'); },
  setSetting(n, v) { store.set(n, v); },
  getKeyInfo() {
    return JSON.stringify({ hasKey: store.has('gemini'), masked: Store.mask(store.key()), hasClaude: store.has('claude'), maskedClaude: Store.mask(store.claudeKey()),
      hasOpenai: store.has('openai'), maskedOpenai: Store.mask(store.openaiKey()), ready: store.ready(), version: app.getVersion() + (MAC ? ' for Mac' : ' for Windows') });
  },
  saveKey(which, k) {
    store.setKey(which, k);
    const have = store.keyed();
    if (have.length >= 2) store.set('ai', 'auto'); else if (have.length === 1) store.set('ai', have[0]);
  },
  pasteKey() { return Store.clean(clipboard.readText()); },
  testKey(which, k) {
    const w = which === 'claude' || which === 'openai' ? which : 'gemini';
    const key = Store.clean(k) || (w === 'claude' ? store.claudeKey() : w === 'openai' ? store.openaiKey() : store.key());
    const cb = 'App.onKeyTest(' + q(w) + ',';
    if (!key) { js(cb + 'false,' + q('Paste a key first.') + ')'); return; }
    ai.test(w, store, key).then((m) => js(cb + 'true,' + q('The key works ✓ (AI model: ' + m + '). Now tap Save.') + ')'))
      .catch((e) => js(cb + 'false,' + q(ai.friendly(w, e)) + ')'));
  },
  setNextLevel(lv) { nextLevel = /^(easy|medium|hard)$/.test(lv || '') ? lv : ''; },
  send(chatId, text) {
    if (current) return false;
    if (!store.ready()) {
      toast(store.keyCount() === 0 ? 'Add a Claude, ChatGPT or Gemini key in Settings first.' : 'Add your ' + aiName(store.get('ai')) + ' key in Settings, or pick Auto there.');
      return false;
    }
    let chat = Chats.validId(chatId) ? chats.load(chatId) : null;
    if (!chat) chat = chats.create();
    const t = String(text || '').trim().slice(0, 8000);
    const m = { role: 'user', text: t, time: Date.now() };
    if (nextLevel) m.hard = nextLevel;
    nextLevel = '';
    if (pending) {
      const name = 'p' + Date.now() + '.jpg';
      const dir = chats.imageDir(chat.id);
      fs.writeFileSync(path.join(dir, name), pending.photo);
      fs.writeFileSync(path.join(dir, name.replace('.jpg', '_t.jpg')), pending.thumb);
      m.img = name;
      pending = null;
    }
    if (!t && !m.img) return false;
    chat.messages.push(m);
    if (!chat.title) chat.title = t ? Chats.title(t) : 'Photo question';
    chat.time = Date.now();
    chats.save(chat);
    js('App.onChat(' + q(chats.toScreen(chat)) + ')');
    setImmediate(() => answer(chat));
    return true;
  },
  retry(chatId) {
    if (current) return;
    const chat = chats.load(chatId);
    if (!chat) return;
    while (chat.messages.length && chat.messages[chat.messages.length - 1].role === 'model') chat.messages.pop();
    if (!chat.messages.length) return;
    const u = lastUser(chat);
    u.boost = Math.min(2, (u.boost || 0) + 1);
    chats.save(chat);
    js('App.onChat(' + q(chats.toScreen(chat)) + ')');
    setImmediate(() => answer(chat));
  },
  stop() { if (current) current.cancel(); },
  openChat(id) { const c = chats.load(id); return c ? chats.toScreen(c) : null; },
  listChats() { return chats.list(); },
  deleteChat(id) { chats.delete(id); },
  deleteAll() { chats.deleteAll(); },
  attach(source) {
    if (source === 'camera') {
      toast(MAC ? 'Take a screenshot with Cmd + Ctrl + Shift + 4 (drag over the question), then press Cmd + V here.'
        : 'Take a screenshot with Windows + Shift + S, then press Ctrl + V here.');
      return;
    }
    dialog.showOpenDialog(win, { title: 'Choose a photo of the question', properties: ['openFile'],
      filters: [{ name: 'Pictures', extensions: ['jpg', 'jpeg', 'png', 'webp', 'bmp', 'gif'] }] })
      .then((r) => { if (!r.canceled && r.filePaths[0]) attachImage(nativeImage.createFromPath(r.filePaths[0])); });
  },
  attachData(dataUrl) { attachImage(nativeImage.createFromDataURL(String(dataUrl || ''))); },
  clearAttach() { pending = null; },
  voiceStart() {
    if (!store.has('gemini') && !store.has('openai')) return 'google';
    if (MAC && systemPreferences.getMediaAccessStatus('microphone') !== 'granted') {
      systemPreferences.askForMediaAccess('microphone').then((ok) => {
        if (ok && win) win.webContents.send('voice', 'start');
        else js('App.onVoiceErr(' + q('The app may not use the microphone. Allow it in System Settings → Privacy & Security → Microphone.') + ')');
      });
      return 'on';
    }
    if (win) win.webContents.send('voice', 'start');
    return 'on';
  },
  voice() {
    js('App.onVoiceEnd()');
    toast('Voice typing needs a Gemini (free) or ChatGPT key. Add one in ⚙ Settings.');
  },
  voiceStop() { if (win) win.webContents.send('voice', 'stop'); },
  voiceCancel() { if (win) win.webContents.send('voice', 'cancel'); },
  viewPhoto(chatId, index) {
    const c = chats.load(chatId);
    const m = c && c.messages[index];
    const names = m ? Chats.imgs(m) : [];
    const f = names.length && chats.image(chatId, names[0]);
    if (f && win) win.webContents.send('show-image', 'data:image/jpeg;base64,' + fs.readFileSync(f).toString('base64'));
  },
  copy(text) { clipboard.writeText(String(text || '')); },
  share(text) { clipboard.writeText(String(text || '')); toast('Answer copied — paste it anywhere with ' + (MAC ? 'Cmd' : 'Ctrl') + ' + V.'); },
  openUrl(url) { if (/^https:\/\//.test(url || '')) shell.openExternal(url); }
};

ipcMain.on('pa', (e, name, args) => {
  const fn = bridge[name];
  try { e.returnValue = fn ? (fn.apply(null, args || []) ?? null) : null; } catch (err) { e.returnValue = null; toast(err.message); }
});

// the app's own voice typing: the screen records, the app writes it down
let voiceBusy = false;
ipcMain.on('voice-event', (e, kind, msg) => {
  if (kind === 'ready') js('App.onVoiceReady()');
  else js('App.onVoiceErr(' + q(msg || '') + ')');
});
ipcMain.on('voice-level', (e, l) => js('App.onVoiceLevel(' + (+l || 0).toFixed(3) + ')'));
ipcMain.on('voice-wav', async (e, buf) => {
  if (voiceBusy) return;
  voiceBusy = true;
  js('App.onVoiceBusy()');
  try {
    const text = await listen.transcribe(store, Buffer.from(buf), store.get('vlang') === 'en', SUBJECT === 'math' ? 'Math' : SUBJECT === 'physics' ? 'Physics' : 'Chemistry');
    js('App.onVoice(' + q(text) + ')');
    if (!text) toast("I couldn't make out any words. Try again a little closer to the microphone.");
  } catch (err) {
    js('App.onVoiceErr(' + q('Voice typing failed: ' + ai.friendly(store.has('gemini') ? 'gemini' : 'openai', err)) + ')');
  } finally {
    voiceBusy = false;
  }
});
ipcMain.on('back', () => js('App.back()'));

/** Right-click: cut, copy, paste (a copied picture goes in as the question's photo), select all, spelling. */
function contextMenu(e, p) {
  const t = [];
  if (p.misspelledWord && p.dictionarySuggestions && p.dictionarySuggestions.length) {
    for (const w of p.dictionarySuggestions.slice(0, 4)) t.push({ label: w, click: () => win.webContents.replaceMisspelling(w) });
    t.push({ type: 'separator' });
  }
  const img = clipboard.readImage();
  const hasImage = img && !img.isEmpty();
  if (p.isEditable) {
    t.push({ label: 'Cut', role: 'cut', enabled: p.editFlags.canCut });
    t.push({ label: 'Copy', role: 'copy', enabled: p.editFlags.canCopy });
    t.push({ label: hasImage && !clipboard.readText() ? 'Paste picture as the question' : 'Paste', enabled: p.editFlags.canPaste || hasImage,
      click: () => { if (hasImage && !clipboard.readText()) attachImage(img); else win.webContents.paste(); } });
    t.push({ type: 'separator' }, { label: 'Select all', role: 'selectAll' });
  } else {
    t.push({ label: 'Copy', role: 'copy', enabled: !!p.selectionText });
    if (p.mediaType === 'image') t.push({ label: 'Copy picture', click: () => win.webContents.copyImageAt(p.x, p.y) });
    if (hasImage) t.push({ label: 'Paste picture as the question', click: () => attachImage(img) });
    t.push({ type: 'separator' }, { label: 'Select all', role: 'selectAll' });
  }
  Menu.buildFromTemplate(t).popup({ window: win });
}

// ------------------------------------------------------------------ window

function createWindow() {
  const dark = store.get('theme') === 'dark';
  win = new BrowserWindow({
    width: 1000, height: 820, minWidth: 380, minHeight: 560, title: APP,
    backgroundColor: dark ? '#11121A' : '#F4F5FB', autoHideMenuBar: true, icon: path.join(__dirname, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, spellcheck: true }
  });
  // Windows: no menu bar. Mac: the usual menus, which also make Cmd + C / Cmd + V / Cmd + A work.
  Menu.setApplicationMenu(MAC ? Menu.buildFromTemplate([{ role: 'appMenu' }, { role: 'editMenu' },
    { label: 'View', submenu: [{ role: 'resetZoom' }, { role: 'zoomIn' }, { role: 'zoomOut' }, { type: 'separator' }, { role: 'togglefullscreen' }] },
    { role: 'windowMenu' }]) : null);
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https:\/\//.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('file:')) { e.preventDefault(); if (/^https:\/\//.test(url)) shell.openExternal(url); } });
  win.webContents.on('did-finish-load', () => { pageReady = true; for (const c of queued.splice(0)) js(c); });
  win.webContents.on('context-menu', contextMenu);
  win.on('closed', () => { win = null; if (current) current.cancel(); });
  win.loadFile(path.join(__dirname, 'web', 'index.html'));
}

app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.whenReady().then(() => {
  app.setAppUserModelId('com.shivarghya.physics.desktop');
  const dir = app.getPath('userData');
  store = new Store(dir, safeStorage);
  chats = new Chats(dir);
  store.refreshRate();
  // the microphone (for voice typing) and the clipboard are the only things the screen may ask for
  const allow = (perm) => perm === 'media' || perm === 'clipboard-read' || perm === 'clipboard-sanitized-write';
  session.defaultSession.setPermissionRequestHandler((wc, perm, cb) => cb(allow(perm)));
  session.defaultSession.setPermissionCheckHandler((wc, perm) => allow(perm));
  createWindow();
});
app.on('window-all-closed', () => app.quit());
app.on('activate', () => { if (!win && store) createWindow(); });
