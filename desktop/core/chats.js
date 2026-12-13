'use strict';
/** Chats and their photos, kept only on this computer, in the same format as the phone app. */
const fs = require('fs');
const path = require('path');

class Chats {
  constructor(dir) {
    this.dir = path.join(dir, 'chats');
    this.imgRoot = path.join(dir, 'chat_images');
    fs.mkdirSync(this.dir, { recursive: true });
    fs.mkdirSync(this.imgRoot, { recursive: true });
  }
  static validId(id) { return typeof id === 'string' && /^c[0-9]{6,20}$/.test(id); }
  static title(text) { const t = String(text || '').replace(/\s+/g, ' ').trim(); return t.length > 70 ? t.slice(0, 68) + '…' : t; }
  static imgs(m) {
    const out = Array.isArray(m.imgs) ? m.imgs.filter(Boolean) : [];
    if (m.img && !out.includes(m.img)) out.unshift(m.img);
    return out;
  }
  create() {
    let now = Date.now();
    while (fs.existsSync(path.join(this.dir, 'c' + now + '.json'))) now++;
    return { id: 'c' + now, title: '', time: now, messages: [] };
  }
  load(id) {
    if (!Chats.validId(id)) return null;
    try { return JSON.parse(fs.readFileSync(path.join(this.dir, id + '.json'), 'utf8')); } catch (e) { return null; }
  }
  save(chat) {
    const f = path.join(this.dir, chat.id + '.json');
    fs.writeFileSync(f + '.tmp', JSON.stringify(chat));
    fs.renameSync(f + '.tmp', f);
  }
  list() {
    const out = [];
    for (const n of fs.readdirSync(this.dir)) {
      if (!n.endsWith('.json')) continue;
      const c = this.load(n.slice(0, -5));
      if (c) out.push({ id: c.id, title: c.title, time: c.time, count: (c.messages || []).length });
    }
    return JSON.stringify(out.sort((a, b) => b.time - a.time));
  }
  delete(id) {
    if (!Chats.validId(id)) return;
    fs.rmSync(path.join(this.dir, id + '.json'), { force: true });
    fs.rmSync(path.join(this.imgRoot, id), { recursive: true, force: true });
  }
  deleteAll() {
    fs.rmSync(this.dir, { recursive: true, force: true });
    fs.rmSync(this.imgRoot, { recursive: true, force: true });
    fs.mkdirSync(this.dir, { recursive: true });
    fs.mkdirSync(this.imgRoot, { recursive: true });
  }
  imageDir(id) { const d = path.join(this.imgRoot, id); fs.mkdirSync(d, { recursive: true }); return d; }
  image(id, name) {
    if (!Chats.validId(id) || !/^p[0-9]+(_[0-9]+)?\.jpg$/.test(name || '')) return null;
    const f = path.join(this.imgRoot, id, name);
    return fs.existsSync(f) ? f : null;
  }
  /** The chat for the screen: photos as small thumbnails. */
  toScreen(chat) {
    const c = JSON.parse(JSON.stringify(chat));
    for (const m of c.messages || []) {
      const names = Chats.imgs(m);
      delete m.img;
      if (!names.length) continue;
      m.imgs = names.map((n) => {
        const f = this.image(c.id, n);
        const t = f && f.replace(/\.jpg$/, '_t.jpg');
        return t && fs.existsSync(t) ? 'data:image/jpeg;base64,' + fs.readFileSync(t).toString('base64') : '';
      });
    }
    return JSON.stringify(c);
  }
}
module.exports = Chats;
