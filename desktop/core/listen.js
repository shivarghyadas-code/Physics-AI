'use strict';
/**
 * Writes down what the student said (a 16 kHz WAV recorded by the app). Gemini (free key) listens to the audio
 * itself, so English, Bengali and Hindi mixed in one sentence work, and science words come out right (H₂O, x², ΔH).
 * Without a Gemini key, OpenAI's transcription model does it. The same as the phone app.
 */
const ai = require('./ai');

function system(english, subject) {
  return "You are the speech-to-text engine of a student's " + subject + ' study app (West Bengal, India). Write down '
    + 'exactly what the student says in the recording — nothing else: no answer, no comment, no quotation '
    + 'marks, no labels.\n'
    + (english
      ? 'The student may speak English, Bengali or Hindi, or mix them: write it all in clear, grammatically correct '
        + 'English with the same meaning (translate the Bengali or Hindi parts).\n'
      : 'The student may speak English, Bengali or Hindi, or mix them: write English words in English, Bengali speech '
        + 'in Bengali script (বাংলা) and Hindi in Devanagari, exactly as spoken.\n')
    + 'Write subject words, names, symbols, formulas and numbers in standard English notation, as in a textbook: '
    + '"H two O" → H₂O, "x square" → x², "root two" → √2, "delta H" → ΔH, "ten to the power minus three" → '
    + '10⁻³, "k equals" → k =, "sin theta" → sin θ, "d y by d x" → dy/dx. Correct obvious mishearings of '
    + 'subject terms (e.g. "lanthanide contraction", "Nernst equation"). Add normal punctuation and a question '
    + 'mark for questions. If nobody speaks, reply with nothing.';
}

function clean(s) {
  let t = String(s || '').trim().replace(/^```[a-z]*\s*|\s*```$/g, '').trim();
  t = t.replace(/^(transcript(ion)?|text|student)\s*:\s*/i, '');
  if (t.length > 1 && ((t.startsWith('"') && t.endsWith('"')) || (t.startsWith('“') && t.endsWith('”')))) t = t.slice(1, -1).trim();
  return t;
}

async function openai(store, wav, english, subject) {
  const models = english ? ['whisper-1'] : ['gpt-4o-mini-transcribe', 'whisper-1'];
  const url = english ? 'https://api.openai.com/v1/audio/translations' : 'https://api.openai.com/v1/audio/transcriptions';
  let last = null;
  for (const model of models) {
    const fd = new FormData();
    fd.append('model', model);
    fd.append('response_format', 'text');
    fd.append('prompt', subject + ' class. Formulas like H₂O, x², ΔH, 10⁻³. English, Bengali or Hindi.');
    fd.append('file', new Blob([wav], { type: 'audio/wav' }), 'speech.wav');
    const res = await fetch(url, { method: 'POST', headers: { Authorization: 'Bearer ' + store.openaiKey() }, body: fd });
    if (res.status === 200) return res.text();
    let msg = 'HTTP ' + res.status;
    try { msg = (JSON.parse(await res.text()).error || {}).message || msg; } catch (e) { /* */ }
    last = new ai.ApiError(res.status, '', msg);
    if (res.status !== 400 && res.status !== 404) throw last;
  }
  throw last || new Error('Voice typing is not available.');
}

async function transcribe(store, wav, english, subject) {
  if (store.has('gemini')) {
    const conv = [{ role: 'user', parts: [{ inlineData: { mimeType: 'audio/wav', data: Buffer.from(wav).toString('base64') } },
      { text: 'Write down what is said in this recording.' }] }];
    try {
      const r = await ai.ask('gemini', store, { purpose: 'voice', spent: [0] }, system(english, subject), conv, ai.newCall());
      return clean(r.text);
    } catch (e) {
      if (/empty/i.test(String(e.message))) return '';
      if (!store.has('openai')) throw e;
    }
  }
  if (store.has('openai')) return clean(await openai(store, wav, english, subject));
  throw new Error('Add a Gemini (free) or ChatGPT key for voice typing.');
}

module.exports = { transcribe };
