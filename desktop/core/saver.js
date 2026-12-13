'use strict';
/** Prices (USD per million tokens, Dec 2026) to show what was spent; the same table as the phone app. */
const SPLIT = '\n\n⁣⁣\n';

function join(system) { return String(system || '').split(SPLIT).join('\n\n'); }

/** {input, cached input, cache write, output} */
function price(model) {
  const m = String(model || '').toLowerCase();
  if (m.includes('haiku')) return [0.10, 0.01, 0.125, 0.50];
  if (m.includes('sonnet')) return [2, 0.10, 2.50, 10];
  if (m.includes('opus')) return [4, 0.20, 5, 20];
  if (m.includes('luna')) return [0.10, 0.01, 0.10, 0.50];
  if (m.includes('terra')) return [1, 0.05, 1, 5];
  if (m.includes('astra')) return [8, 0.40, 8, 40];
  if (m.startsWith('gpt') || m.includes('sol')) return [2, 0.10, 2, 10];
  return [0, 0, 0, 0];   // Gemini, free plan
}

function cost(model, t) {
  const p = price(model);
  t = t || [0, 0, 0, 0];
  return (t[0] * p[0] + t[1] * p[1] + t[2] * p[2] + t[3] * p[3]) / 1e6;
}

/** ChatGPT's thinking effort for a model size. */
function effort(size) { return size <= 1 ? 'low' : size === 2 ? 'medium' : 'high'; }

module.exports = { SPLIT, join, price, cost, effort };
