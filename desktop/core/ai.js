'use strict';
/**
 * Claude, ChatGPT (OpenAI) and Gemini, streaming. The same requests as the phone app: Claude caches the long teacher
 * instructions, ChatGPT gets a thinking effort by question size, Gemini tries the newest free Flash model first.
 * Every function takes ctx = {tier, cap, effort, spent:[usd], purpose} for one request.
 */
const saver = require('./saver');

class ApiError extends Error {
  constructor(code, type, message) { super(message || ('HTTP ' + code)); this.code = code; this.type = type || ''; }
}
class Cancelled extends Error { constructor() { super('Stopped'); this.cancelled = true; } }

/** Lets the Stop button cut every open connection. */
function newCall() {
  const call = { cancelled: false, ctrls: new Set() };
  call.cancel = () => { call.cancelled = true; for (const c of call.ctrls) try { c.abort(); } catch (e) { /* */ } };
  return call;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function post(url, headers, body, call, timeoutMs) {
  const ctrl = new AbortController();
  call.ctrls.add(ctrl);
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 300000);
  try {
    const res = await fetch(url, { method: 'POST', headers, body: JSON.stringify(body), signal: ctrl.signal });
    return { res, done: () => { clearTimeout(t); call.ctrls.delete(ctrl); } };
  } catch (e) {
    clearTimeout(t); call.ctrls.delete(ctrl);
    if (call.cancelled) throw new Cancelled();
    throw e;
  }
}

/** Reads a server-sent-events stream, calling onData(json) for each "data:" line. */
async function sse(res, call, onData) {
  const reader = res.body.getReader();
  const dec = new TextDecoder();
  let buf = '';
  try {
    for (;;) {
      if (call.cancelled) throw new Cancelled();
      const { value, done } = await reader.read();
      if (done) break;
      buf += dec.decode(value, { stream: true });
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i).replace(/\r$/, '');
        buf = buf.slice(i + 1);
        if (!line.startsWith('data:')) continue;
        const json = line.slice(5).trim();
        if (!json || json === '[DONE]') continue;
        let ev;
        try { ev = JSON.parse(json); } catch (e) { continue; }
        onData(ev);
      }
    }
  } catch (e) {
    if (call.cancelled) throw new Cancelled();
    throw e;
  }
}

async function errorOf(res) {
  let txt = '';
  try { txt = await res.text(); } catch (e) { /* */ }
  let msg = 'HTTP ' + res.status, type = '', code = res.status;
  try {
    const e = JSON.parse(txt).error || {};
    msg = e.message || msg;
    type = e.code && typeof e.code === 'string' ? e.code : (e.type || e.status || '');
    if (Array.isArray(e.details)) for (const d of e.details) if (d && d.reason === 'API_KEY_INVALID') type = 'API_KEY_INVALID';
  } catch (e) { /* not JSON */ }
  const err = new ApiError(code, type, msg);
  err.retryAfter = parseInt(res.headers.get('retry-after') || '10', 10) || 10;
  return err;
}

/** 429 / 529 / 503 before any text arrived: wait as asked (up to a minute) and try again, at most twice. */
async function withRetry(fn, call, outRef, body, capKey) {
  for (let attempt = 0; ; attempt++) {
    try { return await fn(); } catch (e) {
      if (!(e instanceof ApiError) || attempt >= 2 || outRef.text.length > 0 || ![429, 529, 503].includes(e.code)) throw e;
      if (/output tokens/i.test(e.message) && body[capKey] > 6000) body[capKey] = Math.max(6000, Math.floor(body[capKey] / 2));
      const wait = Math.min(60, Math.max(3, e.retryAfter || 10)) * 1000;
      for (let t = 0; t < wait; t += 100) { if (call.cancelled) throw new Cancelled(); await sleep(100); }
    }
  }
}

// ------------------------------------------------------------------ conversation format

/** Gemini {role:user|model, parts:[{text}|{inlineData}]} -> Claude messages, last block cached. */
function toClaude(contents) {
  const out = [];
  for (const c of contents) {
    const blocks = [];
    for (const p of c.parts) {
      if (p.inlineData) blocks.push({ type: 'image', source: { type: 'base64', media_type: p.inlineData.mimeType || 'image/jpeg', data: p.inlineData.data } });
      else if ((p.text || '').trim()) blocks.push({ type: 'text', text: p.text });
    }
    if (blocks.length) out.push({ role: c.role === 'model' ? 'assistant' : 'user', content: blocks });
  }
  if (out.length) { const last = out[out.length - 1].content; last[last.length - 1].cache_control = { type: 'ephemeral' }; }
  return out;
}

function toOpenAI(contents) {
  const out = [];
  for (const c of contents) {
    const user = c.role !== 'model';
    const blocks = []; let plain = '';
    for (const p of c.parts) {
      if (p.inlineData) {
        if (!user) continue;
        blocks.push({ type: 'image_url', image_url: { url: 'data:' + (p.inlineData.mimeType || 'image/jpeg') + ';base64,' + p.inlineData.data, detail: 'high' } });
      } else if ((p.text || '').trim()) {
        blocks.push({ type: 'text', text: p.text });
        plain += (plain ? '\n\n' : '') + p.text;
      }
    }
    if (blocks.length) out.push({ role: user ? 'user' : 'assistant', content: user ? blocks : plain });
  }
  return out;
}

// ------------------------------------------------------------------ Claude

const claude = {
  modelFor(choice) { return choice === 'haiku' ? 'claude-haiku-5-5' : choice === 'opus' ? 'claude-opus-5-5' : 'claude-sonnet-5-5'; },
  headers(key) { return { 'x-api-key': key, 'anthropic-version': '2023-06-01', 'content-type': 'application/json' }; },

  async answer(store, ctx, system, contents, call, onText) {
    const sp = String(system || '').split(saver.SPLIT);
    const sys = [{ type: 'text', text: sp[0], cache_control: { type: 'ephemeral' } }];
    if (sp[1] && sp[1].trim()) sys.push({ type: 'text', text: sp[1] });
    const body = { max_tokens: ctx.cap || 16000, system: sys, messages: toClaude(contents), stream: true };
    const family = store.get('cmodel', ctx);
    let model = claude.modelFor(family);
    const key = store.claudeKey();
    const out = { text: '' };
    let usage = null;
    const once = async () => {
      body.model = model;
      const { res, done } = await post('https://api.anthropic.com/v1/messages', claude.headers(key), body, call);
      try {
        if (res.status !== 200) throw await errorOf(res);
        let stop = '';
        await sse(res, call, (ev) => {
          if (ev.type === 'message_start' && ev.message && ev.message.usage) {
            const u = ev.message.usage;
            usage = [u.input_tokens || 0, u.cache_read_input_tokens || 0, u.cache_creation_input_tokens || 0, u.output_tokens || 0];
          } else if (ev.type === 'message_delta') {
            if (ev.usage && usage) usage[3] = Math.max(usage[3], ev.usage.output_tokens || 0);
            if (ev.delta && ev.delta.stop_reason) stop = ev.delta.stop_reason;
          } else if (ev.type === 'content_block_delta' && ev.delta && ev.delta.type === 'text_delta') {
            out.text += ev.delta.text; onText(out.text);
          } else if (ev.type === 'error') {
            const et = (ev.error || {}).type || '';
            throw new ApiError(et === 'overloaded_error' ? 529 : 500, et, (ev.error || {}).message || 'Claude stopped with an error.');
          }
        });
        if (!out.text) throw new ApiError(200, 'empty', stop === 'refusal' ? 'Claude would not answer this. Try asking in a different way.' : 'Claude sent an empty answer. Please try again.');
        if (stop === 'max_tokens') out.text += '\n\n*(The answer was too long and got cut off. Ask "continue".)*';
      } finally { done(); }
    };
    try {
      try { await withRetry(once, call, out, body, 'max_tokens'); } catch (e) {
        if (!(e instanceof ApiError) || out.text || !(e.code === 404 || e.type === 'not_found_error')) throw e;
        const newer = await claude.newest(key, family);
        if (!newer || newer === model) throw e;
        model = newer;
        await withRetry(once, call, out, body, 'max_tokens');
      }
    } catch (e) {
      charge(store, ctx, 'claude', model, usage, out.text);
      if (call.cancelled) throw new Cancelled();
      throw e;
    }
    store.addUsage('claude', model, usage, ctx);
    return { text: out.text, model };
  },

  async test(store, key) {
    let model = claude.modelFor('sonnet');
    for (let a = 0; a < 2; a++) {
      const res = await fetch('https://api.anthropic.com/v1/messages', { method: 'POST', headers: claude.headers(key),
        body: JSON.stringify({ model, max_tokens: 5, messages: [{ role: 'user', content: 'Reply with just: OK' }] }) });
      if (res.status === 200) return model;
      const e = await errorOf(res);
      if (a === 0 && (e.code === 404 || e.type === 'not_found_error')) { const n = await claude.newest(key, 'sonnet'); if (n && n !== model) { model = n; continue; } }
      throw e;
    }
    throw new Error('Claude did not answer.');
  },

  async newest(key, family) {
    try {
      const res = await fetch('https://api.anthropic.com/v1/models?limit=100', { headers: claude.headers(key) });
      if (res.status !== 200) return null;
      const data = (await res.json()).data || [];
      const ids = data.filter((m) => m.line === family || String(m.id).includes('-' + family)).map((m) => m.id);
      return ids[0] || null;
    } catch (e) { return null; }
  },

  friendly(e) {
    if (e instanceof ApiError) {
      if (/credit balance|billing/i.test(e.message)) return 'Your Claude account has no credit left. Add credit at console.anthropic.com → Billing, or switch to Gemini (free) in ⚙ Settings.';
      if (e.code === 401) return 'Your Claude key is not correct. Open ⚙ Settings and paste the key again.';
      if (e.code === 403) return 'This Claude key is not allowed to do this (' + e.message + ').';
      if (e.code === 429) return 'Too many questions too fast for your Claude key. Wait a minute and try again.';
      if (e.code === 529 || e.code >= 500) return "Claude's servers are busy. Please try again in a few seconds.";
      return e.message;
    }
    return netFriendly(e);
  }
};

// ------------------------------------------------------------------ ChatGPT

const OPENAI_MODELS = { lite: 'gpt-6-luna', fast: 'gpt-6.1-terra', best: 'gpt-6.2-astra', smart: 'gpt-6.2-sol' };
const OPENAI_FAMILY = { lite: 'luna', fast: 'terra', best: 'astra', smart: 'sol' };

const openai = {
  modelFor(choice) { return OPENAI_MODELS[choice] || OPENAI_MODELS.smart; },
  headers(key) { return { Authorization: 'Bearer ' + key, 'Content-Type': 'application/json' }; },

  async answer(store, ctx, system, contents, call, onText) {
    const think = ctx.effort === 'low' ? 3000 : ctx.effort === 'medium' ? 8000 : 16000;
    const body = {
      messages: [{ role: 'system', content: saver.join(system) }].concat(toOpenAI(contents)),
      max_completion_tokens: ctx.cap ? Math.min(32000, ctx.cap + think) : 16000,
      stream: true, stream_options: { include_usage: true }
    };
    if (ctx.effort && !store.noEffort) body.reasoning_effort = ctx.effort;
    const choice = store.get('omodel', ctx);
    const key = store.openaiKey();
    let model = store.openaiModel(choice);
    const out = { text: '' };
    let usage = null;
    const once = async () => {
      body.model = model;
      const { res, done } = await post('https://api.openai.com/v1/chat/completions', openai.headers(key), body, call);
      try {
        if (res.status !== 200) throw await errorOf(res);
        let finish = '', refusal = '';
        await sse(res, call, (ev) => {
          if (ev.error) throw new ApiError(500, ev.error.type || ev.error.code, ev.error.message || 'ChatGPT stopped with an error.');
          if (ev.usage) {
            const cached = (ev.usage.prompt_tokens_details || {}).cached_tokens || 0;
            usage = [Math.max(0, (ev.usage.prompt_tokens || 0) - cached), cached, 0, ev.usage.completion_tokens || 0];
          }
          const ch = (ev.choices || [])[0];
          if (!ch) return;
          if (ch.delta) {
            if (ch.delta.content) { out.text += ch.delta.content; onText(out.text); }
            if (ch.delta.refusal) refusal += ch.delta.refusal;
          }
          if (ch.finish_reason) finish = ch.finish_reason;
        });
        if (!out.text) throw new ApiError(200, 'empty', refusal || finish === 'content_filter' ? 'ChatGPT would not answer this. Try asking in a different way.'
          : finish === 'length' ? 'ChatGPT used up its thinking time before writing an answer. Ask again.' : 'ChatGPT sent an empty answer. Please try again.');
        if (finish === 'length') out.text += '\n\n*(The answer was too long and got cut off. Ask "continue".)*';
      } finally { done(); }
    };
    const missing = (e) => e.code === 404 || e.type === 'model_not_found' || /does not exist/i.test(e.message);
    try {
      try {
        try { await withRetry(once, call, out, body, 'max_completion_tokens'); } catch (e) {
          if (!(e instanceof ApiError) || out.text || e.code !== 400 || !/reasoning/.test(e.message)) throw e;
          store.noEffort = true; delete body.reasoning_effort;
          await withRetry(once, call, out, body, 'max_completion_tokens');
        }
      } catch (e) {
        if (!(e instanceof ApiError) || out.text || !missing(e)) throw e;
        const newer = await openai.newest(key, choice);
        if (!newer || newer === model) throw e;
        model = newer; store.setOpenaiModel(choice, newer);
        await withRetry(once, call, out, body, 'max_completion_tokens');
      }
    } catch (e) {
      charge(store, ctx, 'openai', model, usage, out.text);
      if (call.cancelled) throw new Cancelled();
      throw e;
    }
    store.addUsage('openai', model, usage, ctx);
    return { text: out.text, model };
  },

  async test(store, key) {
    let model = store.openaiModel('smart');
    for (let a = 0; a < 2; a++) {
      const res = await fetch('https://api.openai.com/v1/chat/completions', { method: 'POST', headers: openai.headers(key),
        body: JSON.stringify({ model, max_completion_tokens: 400, messages: [{ role: 'user', content: 'Reply with just: OK' }] }) });
      if (res.status === 200) { store.setOpenaiModel('smart', model); return model; }
      const e = await errorOf(res);
      if (a === 0 && (e.code === 404 || /does not exist/i.test(e.message))) { const n = await openai.newest(key, 'smart'); if (n && n !== model) { model = n; continue; } }
      throw e;
    }
    throw new Error('ChatGPT did not answer.');
  },

  async newest(key, choice) {
    try {
      const res = await fetch('https://api.openai.com/v1/models', { headers: openai.headers(key) });
      if (res.status !== 200) return null;
      const want = new RegExp('^gpt-[0-9]+(\\.[0-9]+)?-' + (OPENAI_FAMILY[choice] || 'sol') + '$'), anyMain = /^gpt-[0-9]+(\.[0-9]+)?$/;
      let best = null, bestT = -1, main = null, mainT = -1;
      for (const m of (await res.json()).data || []) {
        if (want.test(m.id) && m.created > bestT) { best = m.id; bestT = m.created; }
        if (anyMain.test(m.id) && m.created > mainT) { main = m.id; mainT = m.created; }
      }
      return best || main;
    } catch (e) { return null; }
  },

  friendly(e) {
    if (e instanceof ApiError) {
      if (e.type === 'insufficient_quota') return 'Your ChatGPT (OpenAI) account has no credit left. Add credit at platform.openai.com → Billing, or switch to Gemini (free) in ⚙ Settings.';
      if (e.code === 401) return 'Your ChatGPT key is not correct. Open ⚙ Settings and paste the key again.';
      if (e.code === 403) return 'This ChatGPT key is not allowed to do this (' + e.message + ').';
      if (e.code === 429) return 'Too many questions too fast for your ChatGPT key. Wait a minute and try again.';
      if (e.code >= 500) return "ChatGPT's servers are busy. Please try again in a few seconds.";
      return e.message;
    }
    return netFriendly(e);
  }
};

// ------------------------------------------------------------------ Gemini

const GEMINI_MODELS = ['gemini-flash-latest', 'gemini-3.8-flash', 'gemini-3.6-flash', 'gemini-3.5-flash', 'gemini-2.5-flash',
  'gemini-3.5-flash-lite', 'gemini-flash-lite-latest', 'gemini-2.5-flash-lite'];
const GBASE = 'https://generativelanguage.googleapis.com/v1beta/';
const badKey = (e) => (e.code === 400 && (/api key/i.test(e.message) || e.type === 'API_KEY_INVALID')) || e.code === 401 || /api_key_invalid/i.test(e.message);
const modelProblem = (e) => e.code === 404 || e.type === 'NOT_FOUND' || (e.code === 400 && /not found|not supported|is not available|deprecated/i.test(e.message));
const tryAnother = (e) => modelProblem(e) || e.code === 429 || e.code === 403 || e.code >= 500;

const gemini = {
  async answer(store, ctx, system, contents, call, onText) {
    const body = { systemInstruction: { parts: [{ text: saver.join(system) }] }, contents, generationConfig: { temperature: 0.4 } };
    const saved = store.model();
    const models = [];
    if (saved) models.push(saved);
    for (const m of GEMINI_MODELS) if (!models.includes(m)) models.push(m);
    let last = null, discovered = false;
    for (let i = 0; i < models.length; i++) {
      if (call.cancelled) throw new Cancelled();
      const m = models[i];
      const out = { text: '' };
      let usage = null;
      try {
        const { res, done } = await post(GBASE + 'models/' + m + ':streamGenerateContent?alt=sse',
          { 'Content-Type': 'application/json', 'x-goog-api-key': store.key() }, body, call);
        try {
          if (res.status !== 200) throw await errorOf(res);
          let finish = '';
          await sse(res, call, (ev) => {
            if (ev.error) throw new ApiError(ev.error.code || 500, ev.error.status, ev.error.message);
            if (ev.usageMetadata) usage = [ev.usageMetadata.promptTokenCount || 0, 0, 0, (ev.usageMetadata.candidatesTokenCount || 0) + (ev.usageMetadata.thoughtsTokenCount || 0)];
            const cand = (ev.candidates || [])[0];
            if (!cand) return;
            const parts = (cand.content || {}).parts || [];
            const piece = parts.filter((p) => !p.thought).map((p) => p.text || '').join('');
            if (cand.finishReason) finish = cand.finishReason;
            if (piece) { out.text += piece; onText(out.text); }
          });
          if (!out.text) throw new ApiError(200, 'EMPTY', finish === 'SAFETY' || finish === 'PROHIBITED_CONTENT' ? 'The AI would not answer this. Try asking in a different way.' : 'The AI sent an empty answer. Please try again.');
          if (finish === 'MAX_TOKENS') out.text += '\n\n*(The answer was too long and got cut off. Ask "continue".)*';
        } finally { done(); }
        store.setModel(m);
        store.addUsage('gemini', m, usage, ctx);
        return { text: out.text, model: m };
      } catch (e) {
        if (call.cancelled || e instanceof Cancelled) throw new Cancelled();
        if (!(e instanceof ApiError)) throw e;
        last = e;
        if (out.text || badKey(e) || !tryAnother(e)) throw e;
        if (modelProblem(e) && m === saved) store.setModel(null);
      }
      if (i === models.length - 1 && !discovered) {
        discovered = true;
        for (const d of await gemini.discover(store.key())) if (!models.includes(d)) models.push(d);
      }
    }
    throw last || new Error('No AI model is available right now.');
  },

  async test(store, key) {
    let last = null;
    for (const m of GEMINI_MODELS) {
      const res = await fetch(GBASE + 'models/' + m + ':generateContent', { method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': key },
        body: JSON.stringify({ contents: [{ role: 'user', parts: [{ text: 'Reply with just: OK' }] }] }) });
      if (res.status === 200) { store.setModel(m); return m; }
      const e = await errorOf(res);
      last = e;
      if (badKey(e) || !tryAnother(e)) throw e;
    }
    throw last || new Error('No AI model answered.');
  },

  async discover(key) {
    try {
      const res = await fetch(GBASE + 'models?pageSize=1000', { headers: { 'x-goog-api-key': key } });
      if (res.status !== 200) return [];
      const found = [];
      for (const m of (await res.json()).models || []) {
        const name = String(m.name || '').replace('models/', ''), low = name.toLowerCase();
        if (!(m.supportedGenerationMethods || []).includes('generateContent') || !low.includes('flash')) continue;
        if (/tts|live|image|embed|audio|transcribe|translate|robotics|computer/.test(low)) continue;
        const v = parseFloat((low.match(/gemini-(\d+(?:\.\d+)?)/) || [])[1] || '0');
        found.push([name, (low.includes('lite') ? 1000 : 0) + (/preview|exp/.test(low) ? 500 : 0) - v * 10]);
      }
      return found.sort((a, b) => a[1] - b[1]).map((f) => f[0]);
    } catch (e) { return []; }
  },

  friendly(e) {
    if (e instanceof ApiError) {
      if (badKey(e)) return 'Your Gemini key is not correct. Open ⚙ Settings and paste the key again.';
      if (e.code === 429) return 'The free limit is used up for now. Wait a minute and try again (the free key allows only a certain number of questions per minute and per day).';
      if (e.code === 403) return 'Google blocked this key (' + e.message + '). Make a new key at aistudio.google.com and paste it in ⚙ Settings.';
      if (e.code >= 500) return "Google's AI server is busy. Please try again in a few seconds.";
      return e.message;
    }
    return netFriendly(e);
  }
};

function netFriendly(e) {
  const c = e && (e.cause && e.cause.code || e.code);
  if (['ENOTFOUND', 'EAI_AGAIN', 'ECONNREFUSED', 'ENETUNREACH', 'ECONNRESET'].includes(c)) return 'No internet. Check your Wi-Fi and try again.';
  if (e && e.name === 'AbortError') return 'The AI took too long. Please try again.';
  if (e && /fetch failed/i.test(e.message)) return 'No internet, or the connection dropped. Check your Wi-Fi and try again.';
  return (e && e.message) || 'Something went wrong. Please try again.';
}

/** A request that failed after the AI started writing is still billed: count it (output estimated from the text). */
function charge(store, ctx, ai, model, usage, text) {
  if (!usage && !text) return;
  const t = usage || [0, 0, 0, 0];
  t[3] = Math.max(t[3], Math.floor((text || '').length / 3));
  store.addUsage(ai, model, t, ctx, false);
}

const CLIENTS = { claude, openai, gemini };
async function ask(ai, store, ctx, system, contents, call, onText) {
  return Object.assign(await CLIENTS[ai].answer(store, ctx, system, contents, call, onText || (() => {})), { ai });
}
function friendly(ai, e) { return (CLIENTS[ai] || gemini).friendly(e); }
async function test(ai, store, key) { return CLIENTS[ai].test(store, key); }

module.exports = { ask, friendly, test, newCall, Cancelled, ApiError };
