'use strict';
/** Gives the app's screen the same window.PA bridge the phone app has, plus a few computer comforts. */
const { contextBridge, ipcRenderer } = require('electron');

const NAMES = ['init', 'usageInfo', 'setDark', 'setSetting', 'getKeyInfo', 'saveKey', 'pasteKey', 'testKey', 'setNextLevel',
  'send', 'retry', 'stop', 'openChat', 'listChats', 'deleteChat', 'deleteAll', 'attach', 'attachData', 'clearAttach',
  'voiceStart', 'voice', 'voiceStop', 'voiceCancel', 'viewPhoto', 'copy', 'share', 'openUrl'];
const PA = {};
for (const n of NAMES) PA[n] = (...args) => ipcRenderer.sendSync('pa', n, args);
contextBridge.exposeInMainWorld('PA', PA);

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

window.addEventListener('DOMContentLoaded', () => {
  // A wider window: keep the reading column comfortable, like a book page.
  const st = document.createElement('style');
  st.textContent = '@media (min-width: 760px) { #top, #feed > *, #composer { max-width: 860px; margin-left: auto; margin-right: auto; width: 100%; box-sizing: border-box; } .md .diagram, .md .mols { max-width: 560px; margin-left: auto; margin-right: auto; } }';
  document.head.appendChild(st);
  const take = document.getElementById('takePhoto');
  if (take) take.textContent = '📋 Paste a screenshot (Windows + Shift + S, then Ctrl + V)';
  const pick = document.getElementById('pickPhoto');
  if (pick) pick.textContent = '🖼️ Choose a picture file';
  const input = document.getElementById('input');
  if (input) input.placeholder += '  (Enter = send, Shift + Enter = new line)';
});

// Paste or drop a picture of the question straight into the app.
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

window.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && !e.shiftKey && e.target && e.target.id === 'input') {
    e.preventDefault();
    const b = document.getElementById('sendBtn');
    if (b && !document.getElementById('app').classList.contains('busy')) b.click();
  }
});
