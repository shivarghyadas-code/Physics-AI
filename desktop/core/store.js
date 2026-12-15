'use strict';
/** Settings and the three AI keys, kept only on this computer (keys encrypted with Windows' own protection). */
const fs = require('fs');
const path = require('path');
const saver = require('./saver');
const router = require('./router');

class Store {
  /** crypt = Electron's safeStorage (or null, then keys are kept as plain text in the app's own folder). */
  constructor(dir, crypt) {
    this.file = path.join(dir, 'settings.json');
    this.crypt = crypt && crypt.isEncryptionAvailable() ? crypt : null;
    this.noEffort = false;
    try { this.p = JSON.parse(fs.readFileSync(this.file, 'utf8')); } catch (e) { this.p = {}; }
    if (!this.p.lowcost1) {   // the lowest-cost plan: Gemini solves, Claude and ChatGPT check
      delete this.p.s_easy; delete this.p.s_medium; delete this.p.s_hard;
      this.p.lowcost1 = true;
      this.save();
    }
  }
  save() {
    try { fs.mkdirSync(path.dirname(this.file), { recursive: true }); fs.writeFileSync(this.file, JSON.stringify(this.p)); } catch (e) { /* */ }
  }
  static clean(k) { return String(k || '').replace(/\s+/g, ''); }

  readKey(name) {
    const v = this.p['k_' + name];
    if (!v) return '';
    if (v.startsWith('enc:') && this.crypt) {
      try { return this.crypt.decryptString(Buffer.from(v.slice(4), 'base64')); } catch (e) { return ''; }
    }
    return v.startsWith('raw:') ? v.slice(4) : '';
  }
  writeKey(name, k) {
    k = Store.clean(k);
    if (!k) delete this.p['k_' + name];
    else this.p['k_' + name] = this.crypt ? 'enc:' + this.crypt.encryptString(k).toString('base64') : 'raw:' + k;
    this.save();
  }
  key() { return this.readKey('gemini'); }
  claudeKey() { return this.readKey('claude'); }
  openaiKey() { return this.readKey('openai'); }
  setKey(which, k) { this.writeKey(which === 'claude' || which === 'openai' ? which : 'gemini', k); }

  has(ai) { return !!(ai === 'claude' ? this.claudeKey() : ai === 'openai' ? this.openaiKey() : this.key()); }
  keyed() { return ['claude', 'openai', 'gemini'].filter((a) => this.has(a)); }
  keyCount() { return this.keyed().length; }

  /** Auto: the AI chosen in Settings for this hardness first, then the others. */
  forLevel(level) {
    const chosen = this.get(level === router.EASY ? 'easy' : level === router.HARD ? 'hard' : 'medium');
    const rest = level === router.EASY ? ['gemini', 'claude', 'openai'] : level === router.HARD ? ['claude', 'openai', 'gemini'] : ['claude', 'gemini', 'openai'];
    const o = [chosen];
    for (const a of rest) if (!o.includes(a)) o.push(a);
    return o.filter((a) => this.has(a));
  }
  order(level) {
    const ai = this.get('ai');
    if (ai === 'auto') return this.forLevel(level);
    return this.has(ai) ? [ai] : [];
  }
  ready() { return this.order(router.MEDIUM).length > 0; }

  static mask(k) { return k.length < 10 ? (k ? '••••' : '') : k.slice(0, 4) + '…' + k.slice(-4); }

  openaiModel(choice) { return this.p['om_' + choice] || ({ lite: 'gpt-6-luna', fast: 'gpt-6.1-terra', best: 'gpt-6.2-astra' }[choice] || 'gpt-6.2-sol'); }
  setOpenaiModel(choice, model) { if (/^[a-z]{1,8}$/.test(choice || '')) { this.p['om_' + choice] = model; this.save(); } }
  model() { return this.p.model || null; }
  setModel(m) { if (m) this.p.model = m; else delete this.p.model; this.save(); }

  /** ctx.tier = t0..t3 picks the model size for one request. */
  get(name, ctx) {
    const tr = ctx && ctx.tier;
    if (tr && /^t[0-3]$/.test(tr)) {
      const n = +tr[1];
      if (name === 'cmodel') return ['haiku', 'haiku', 'sonnet', 'opus'][n];
      if (name === 'omodel') return ['lite', 'fast', 'smart', 'best'][n];
    }
    const d = { lang: 'en', theme: 'light', size: 'm', ai: 'auto', omodel: 'smart', cmodel: 'sonnet', easy: 'gemini',
      medium: 'gemini', hard: 'gemini', verify: 'on', vlang: 'auto', budget: '0.25', exam: 'board', kbd: 'phone' };
    if (name === 'ai') { const v = this.p.ai; return ['claude', 'openai', 'gemini'].includes(v) ? v : 'auto'; }
    if (name === 'omodel' || name === 'cmodel') return d[name];
    return this.p['s_' + name] || d[name] || '';
  }
  set(name, value) {
    if (!/^(lang|theme|size|ai|easy|medium|hard|verify|vlang|budget|exam|kbd)$/.test(name) || !/^[a-z0-9.]{1,8}$/.test(value || '')) return;
    if (name === 'ai') this.p.ai = value; else this.p['s_' + name] = value;
    this.save();
  }

  // ------------------------------------------------------------------ spending

  addUsage(ai, model, t, ctx, finished) {
    const c = saver.cost(model, t);
    const month = new Date().toISOString().slice(0, 7).replace('-', '');
    const m = this.p['use_' + month] || {};
    const a = m[ai] || { n: 0, cost: 0 };
    a.n += 1; a.cost += c; m[ai] = a;
    this.p['use_' + month] = m;
    if (ctx && ctx.spent) ctx.spent[0] += c;
    if (ctx && ctx.bill) ctx.bill.push({ ai, model: model || '', what: ctx.purpose || '', usd: c, tok: (t || [0, 0, 0, 0]).slice(0, 4) });
    if (ai !== 'gemini') {
      const log = this.p.uselog || [];
      log.push({ at: Date.now(), ai, model: model || '', cost: c, ok: finished !== false });
      this.p.uselog = log.slice(-60);
    }
    this.save();
    return c;
  }
  todaySpent() {
    const today = new Date().toDateString();
    return (this.p.uselog || []).filter((e) => new Date(e.at).toDateString() === today).reduce((s, e) => s + (e.cost || 0), 0);
  }
  usage() {
    const now = new Date();
    const m = Object.assign({}, this.p['use_' + now.toISOString().slice(0, 7).replace('-', '')] || {});
    m.month = now.toLocaleString('en', { month: 'long', year: 'numeric' });
    m.today = this.todaySpent();
    m.inr = this.inr();
    return JSON.stringify(m);
  }
  /** Rupees per US dollar: today's market rate, fetched at most every 6 hours, else the last one. */
  inr() { const r = parseFloat(this.p.inr); return r > 40 ? r : 93; }
  async refreshRate() {
    if (Date.now() - (this.p.inr_at || 0) < 6 * 3600e3) return;
    for (const u of ['https://open.er-api.com/v6/latest/USD', 'https://api.frankfurter.app/latest?from=USD&to=INR']) {
      try {
        const res = await fetch(u, { signal: AbortSignal.timeout(10000) });
        if (res.status !== 200) continue;
        const r = (await res.json()).rates.INR;
        if (r > 40 && r < 300) { this.p.inr = r; this.p.inr_at = Date.now(); this.save(); return; }
      } catch (e) { /* the next source; the last rate stays */ }
    }
  }
  rupees(usd) { const r = usd * this.inr(); return r >= 100 ? '₹' + Math.round(r) : '₹' + r.toFixed(2); }
  budget() { const b = this.get('budget'); if (b === 'off') return -1; const n = parseFloat(b); return isNaN(n) ? 0.25 : n; }
  paidAllowed() { const b = this.budget(); return b < 0 || this.todaySpent() < b; }
}

module.exports = Store;
