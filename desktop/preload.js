'use strict';
/**
 * Gives the app's screen the same window.PA bridge the phone app has, plus the computer's own comforts:
 * the app's own voice typing (microphone → Gemini), pasting or dropping pictures, and a zoomable picture viewer.
 */
const { contextBridge, ipcRenderer } = require('electron');
const MAC = process.platform === 'darwin';

const NAMES = ['init', 'usageInfo', 'setDark', 'setSetting', 'setBalance', 'getKeyInfo', 'saveKey', 'pasteKey', 'testKey',
  'setNextLevel', 'send', 'retry', 'stop', 'openChat', 'listChats', 'deleteChat', 'deleteAll', 'attach', 'attachData',
  'clearAttach', 'voiceStart', 'voice', 'voiceStop', 'voiceCancel', 'viewPhoto', 'copy', 'share', 'openUrl'];
const PA = {};
for (const n of NAMES) PA[n] = (...args) => ipcRenderer.sendSync('pa', n, args);
contextBridge.exposeInMainWorld('PA', PA);

// ------------------------------------------------------------------ pictures in: paste, drop

function imageFrom(items) {
  for (const it of items || []) {
    const f = it.kind === 'file' ? it.getAsFile() : it;
    if (f && /^image\//.test(f.type)) return f;
  }
  return null;
}
function attachFile(f) {
  const r = new FileReader();
  r.onload = () => PA.attachData(r.result);
  r.readAsDataURL(f);
}
window.addEventListener('paste', (e) => {
  const f = imageFrom(e.clipboardData && e.clipboardData.items);
  if (f) { e.preventDefault(); attachFile(f); }
});
window.addEventListener('dragover', (e) => e.preventDefault());
window.addEventListener('drop', (e) => {
  e.preventDefault();
  const f = imageFrom(e.dataTransfer && e.dataTransfer.files);
  if (f) attachFile(f);
});

// ------------------------------------------------------------------ the app's own voice typing

/** Records the microphone and stops by itself after a pause, like the phone app; sends a 16 kHz WAV to the app. */
const V = { on: false, st: null };
async function voiceStart() {
  if (V.on) return;
  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
  } catch (e) {
    ipcRenderer.send('voice-event', 'error', e && e.name === 'NotAllowedError'
      ? (MAC ? 'The app may not use the microphone. Allow it in System Settings → Privacy & Security → Microphone.'
        : 'The app may not use the microphone. Turn it on in Windows Settings → Privacy & security → Microphone (and "Let desktop apps access your microphone").')
      : 'No microphone was found. Plug one in (or check the headset) and try again.');
    return;
  }
  const ctx = new AudioContext();
  const src = ctx.createMediaStreamSource(stream);
  const node = ctx.createScriptProcessor(4096, 1, 1);
  const st = { stream, ctx, src, node, chunks: [], rate: ctx.sampleRate, started: Date.now(), spoke: false, lastLoud: 0, floor: -1, n: 0, lastLevel: 0 };
  node.onaudioprocess = (e) => {
    if (!V.on || V.st !== st) return;
    const d = e.inputBuffer.getChannelData(0);
    st.chunks.push(new Float32Array(d));
    let sum = 0;
    for (let i = 0; i < d.length; i++) sum += d[i] * d[i];
    const rms = Math.sqrt(sum / d.length) * 32768;
    st.n++;
    if (st.n <= 5) st.floor = st.floor < 0 ? rms : (st.floor * (st.n - 1) + rms) / st.n;
    else if (rms < st.floor * 1.5) st.floor = st.floor * 0.98 + rms * 0.02;   // follow a changing room
    const now = Date.now();
    if (rms > Math.max(450, st.floor * 3.2)) { st.spoke = true; st.lastLoud = now; }
    if (now - st.lastLevel > 60) {
      st.lastLevel = now;
      ipcRenderer.send('voice-level', Math.max(0, Math.min(1, (20 * Math.log10(Math.max(rms, 1)) - 30) / 50)));
    }
    if (st.spoke && now - st.lastLoud > 2200) voiceFinish(true);        // a pause after speaking
    else if (!st.spoke && now - st.started > 9000) voiceFinish(true);   // nothing said
    else if (now - st.started > 180000) voiceFinish(true);
  };
  src.connect(node);
  node.connect(ctx.destination);
  V.on = true;
  V.st = st;
  ipcRenderer.send('voice-event', 'ready');
}

function voiceFinish(send) {
  if (!V.on) return;
  V.on = false;
  const st = V.st;
  V.st = null;
  try { st.node.disconnect(); st.src.disconnect(); } catch (e) { /* */ }
  st.stream.getTracks().forEach((t) => t.stop());
  st.ctx.close().catch(() => {});
  if (!send) return;
  if (!st.spoke) { ipcRenderer.send('voice-event', 'error', "I didn't hear anything. Click the mic and speak."); return; }
  ipcRenderer.send('voice-wav', wav(st.chunks, st.rate));
}

/** Float samples at the microphone's rate → 16 kHz, 16-bit mono WAV. */
function wav(chunks, rate) {
  let len = 0;
  for (const c of chunks) len += c.length;
  const all = new Float32Array(len);
  let o = 0;
  for (const c of chunks) { all.set(c, o); o += c.length; }
  const ratio = rate / 16000, n = Math.floor(len / ratio);
  const buf = new ArrayBuffer(44 + n * 2), v = new DataView(buf);
  const str = (p, s) => { for (let i = 0; i < s.length; i++) v.setUint8(p + i, s.charCodeAt(i)); };
  str(0, 'RIFF'); v.setUint32(4, 36 + n * 2, true); str(8, 'WAVE'); str(12, 'fmt ');
  v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, 16000, true);
  v.setUint32(28, 32000, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); str(36, 'data'); v.setUint32(40, n * 2, true);
  for (let i = 0; i < n; i++) {
    const a = Math.floor(i * ratio), b = Math.min(len, Math.floor((i + 1) * ratio));
    let s = 0;
    for (let j = a; j < b; j++) s += all[j];
    const x = Math.max(-1, Math.min(1, s / Math.max(1, b - a)));
    v.setInt16(44 + i * 2, x < 0 ? x * 0x8000 : x * 0x7fff, true);
  }
  return buf;
}

ipcRenderer.on('voice', (e, what) => {
  if (what === 'start') voiceStart();
  else if (what === 'stop') voiceFinish(true);
  else voiceFinish(false);
});

// ------------------------------------------------------------------ picture viewer: zoom with the mouse

const Z = { el: null, stage: null, pct: null, s: 1, x: 0, y: 0, drag: null };
function applyZ() { Z.stage.style.transform = 'translate(' + Z.x + 'px,' + Z.y + 'px) scale(' + Z.s + ')'; Z.pct.textContent = Math.round(Z.s * 100) + '%'; }
/** Zoom by f, keeping the point under the mouse still. */
function zoomAt(f, cx, cy) {
  const ns = Math.max(0.2, Math.min(12, Z.s * f));
  const r = Z.stage.parentNode.getBoundingClientRect();
  const ox = r.left + r.width / 2, oy = r.top + r.height / 2;
  const px = (cx === undefined ? ox : cx) - ox, py = (cy === undefined ? oy : cy) - oy;
  Z.x = px - (px - Z.x) * (ns / Z.s);
  Z.y = py - (py - Z.y) * (ns / Z.s);
  Z.s = ns;
  applyZ();
}
function fitZ() { Z.s = 1; Z.x = 0; Z.y = 0; applyZ(); }
function closeViewer() { if (Z.el) { Z.el.remove(); Z.el = null; } }

function openViewer(node) {
  closeViewer();
  const el = document.createElement('div');
  el.id = 'pa-viewer';
  el.innerHTML = '<div class="pv-area"><div class="pv-stage"></div></div><div class="pv-bar"><button data-z="out" title="Zoom out (−)">−</button><span class="pv-pct">100%</span>'
    + '<button data-z="in" title="Zoom in (+)">+</button><button data-z="fit" title="Fit to window (0)">Fit</button><button data-z="close" title="Close (Esc)">✕</button></div>'
    + '<div class="pv-hint">Mouse wheel = zoom in / out · drag = move · double-click = 2× / fit · Esc = close</div>';
  const stage = el.querySelector('.pv-stage');
  stage.appendChild(node);
  document.body.appendChild(el);
  if (node.tagName.toLowerCase() === 'svg') {   // a white page exactly the diagram's shape, as big as fits
    const vb = (node.getAttribute('viewBox') || '0 0 320 220').split(/[\s,]+/).map(Number);
    const r = el.querySelector('.pv-area').getBoundingClientRect();
    const k = Math.min(r.width / (vb[2] || 320), r.height / (vb[3] || 220));
    node.style.width = Math.round((vb[2] || 320) * k) + 'px';
    node.style.height = Math.round((vb[3] || 220) * k) + 'px';
  }
  Object.assign(Z, { el, stage, pct: el.querySelector('.pv-pct') });
  fitZ();
  el.addEventListener('wheel', (e) => { e.preventDefault(); zoomAt(Math.pow(1.0015, -e.deltaY), e.clientX, e.clientY); }, { passive: false });
  el.addEventListener('mousedown', (e) => { if (e.button === 0 && !e.target.closest('.pv-bar')) { e.preventDefault(); Z.drag = { x: e.clientX - Z.x, y: e.clientY - Z.y }; el.classList.add('grab'); } });
  el.addEventListener('mousemove', (e) => { if (Z.drag) { Z.x = e.clientX - Z.drag.x; Z.y = e.clientY - Z.drag.y; applyZ(); } });
  const up = () => { Z.drag = null; el.classList.remove('grab'); };
  el.addEventListener('mouseup', up);
  el.addEventListener('mouseleave', up);
  el.addEventListener('dblclick', (e) => { if (e.target.closest('.pv-bar')) return; if (Z.s > 1.05) fitZ(); else zoomAt(2 / Z.s, e.clientX, e.clientY); });
  el.querySelector('.pv-bar').addEventListener('click', (e) => {
    const z = e.target.dataset.z;
    if (z === 'in') zoomAt(1.25); else if (z === 'out') zoomAt(0.8); else if (z === 'fit') fitZ(); else if (z === 'close') closeViewer();
  });
}

/** A copy of a diagram, structure or photo for the viewer. */
function viewCopy(src) {
  const canvas = src.tagName === 'CANVAS' ? src : src.querySelector('canvas');
  const svg = src.tagName.toLowerCase() === 'svg' ? src : src.querySelector('svg');
  if (src.tagName === 'IMG' || (canvas && !svg)) {
    const img = document.createElement('img');
    img.src = src.tagName === 'IMG' ? src.src : canvas.toDataURL('image/png');
    return img;
  }
  if (svg) {
    const c = svg.cloneNode(true);
    if (!c.getAttribute('viewBox')) {
      const b = svg.getBoundingClientRect();
      c.setAttribute('viewBox', '0 0 ' + Math.max(1, b.width) + ' ' + Math.max(1, b.height));
    }
    c.removeAttribute('width'); c.removeAttribute('height'); c.removeAttribute('style');
    c.setAttribute('preserveAspectRatio', 'xMidYMid meet');
    return c;
  }
  return null;
}

const PICTURES = '.md .diagram, .md .mol, .md .mols canvas, .md .mols svg';
document.addEventListener('click', (e) => {
  if (Z.el || e.button !== 0) return;
  const t = e.target.closest && e.target.closest(PICTURES);
  if (!t) return;
  const node = viewCopy(t);
  if (node) { e.preventDefault(); e.stopPropagation(); openViewer(node); }
}, true);

/** A photo of a question, at full size, sent by the app. */
ipcRenderer.on('show-image', (e, url) => { const img = document.createElement('img'); img.src = url; openViewer(img); });

// ------------------------------------------------------------------ keys and layout

window.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    e.preventDefault();
    if (Z.el) closeViewer(); else ipcRenderer.send('back');
    return;
  }
  if (Z.el) {
    if (e.key === '+' || e.key === '=') zoomAt(1.25);
    else if (e.key === '-') zoomAt(0.8);
    else if (e.key === '0') fitZ();
    return;
  }
  if (e.key === 'Enter' && !e.shiftKey && e.target && e.target.id === 'input') {
    e.preventDefault();
    const b = document.getElementById('sendBtn');
    if (b && !document.getElementById('app').classList.contains('busy')) b.click();
  }
});

window.addEventListener('DOMContentLoaded', () => {
  const st = document.createElement('style');
  st.textContent = [
    // a wider window: keep the reading column comfortable, like a book page
    '@media (min-width: 760px) { #top, #feed > *, #composer { max-width: 860px; margin-left: auto; margin-right: auto; width: 100%; box-sizing: border-box; }',
    '  .md .diagram, .md .mols { max-width: 560px; margin-left: auto; margin-right: auto; } }',
    '.md .diagram, .md .mol, .md .mols canvas, .md .mols svg, .msg.user img { cursor: zoom-in; }',
    '#pa-viewer { position: fixed; inset: 0; z-index: 9999; background: rgba(10,12,20,.92); overflow: hidden; cursor: grab; user-select: none; }',
    '#pa-viewer.grab { cursor: grabbing; }',
    '#pa-viewer .pv-area { position: absolute; inset: 60px 24px 44px; }',
    '#pa-viewer .pv-stage { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; transform-origin: center center; will-change: transform; }',
    '#pa-viewer .pv-stage > svg { background: #fff; border-radius: 10px; flex: none; }',
    '#pa-viewer .pv-stage > img { max-width: 100%; max-height: 100%; background: #fff; border-radius: 10px; -webkit-user-drag: none; }',
    '#pa-viewer .pv-bar { position: absolute; top: 12px; left: 50%; transform: translateX(-50%); display: flex; gap: 6px; align-items: center; background: rgba(20,22,32,.88); box-shadow: 0 2px 12px rgba(0,0,0,.4); padding: 6px 8px; border-radius: 999px; cursor: default; z-index: 2; }',
    '#pa-viewer .pv-bar button { border: 0; background: rgba(255,255,255,.18); color: #fff; font: 600 15px system-ui; min-width: 36px; height: 32px; border-radius: 999px; cursor: pointer; padding: 0 10px; }',
    '#pa-viewer .pv-bar button:hover { background: rgba(255,255,255,.3); }',
    '#pa-viewer .pv-pct { color: #fff; font: 13px system-ui; min-width: 48px; text-align: center; }',
    '#pa-viewer .pv-hint { position: absolute; bottom: 10px; left: 50%; transform: translateX(-50%); background: rgba(20,22,32,.88); padding: 5px 12px; border-radius: 999px; color: rgba(255,255,255,.85); font: 12.5px system-ui; pointer-events: none; white-space: nowrap; z-index: 2; }'
  ].join('\n');
  document.head.appendChild(st);
  const take = document.getElementById('takePhoto');
  if (take) take.textContent = MAC ? '📋 Paste a screenshot (Cmd + Ctrl + Shift + 4, then Cmd + V)' : '📋 Paste a screenshot (Windows + Shift + S, then Ctrl + V)';
  const pick = document.getElementById('pickPhoto');
  if (pick) pick.textContent = '🖼️ Choose a picture file';
  const input = document.getElementById('input');
  if (input) input.placeholder += '  (Enter = send, Shift + Enter = new line)';
});
