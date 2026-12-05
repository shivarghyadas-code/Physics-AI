/*
 * Any answer as a PDF: the answer is laid out on A4 pages (title, the full answer with its equations, structures and
 * diagrams, page numbers), each page drawn as a picture with html2canvas and handed to the app, which joins the
 * pages into a PDF, saves it in Downloads and opens it.
 */
window.DocPdf = (() => {
  const W = 794, H = 1123;                  // A4 at 96 dpi (CSS px)
  const PAD_X = 64, TOP = 92, BOTTOM = 70;   // the header sits in the top margin, the page number in the bottom one
  const ROOM = H - TOP - BOTTOM;

  function loadH2C() {
    return new Promise((res, rej) => {
      if (window.html2canvas) { res(); return; }
      const s = document.createElement('script');
      s.src = 'lib/html2canvas.min.js';
      s.onload = () => res();
      s.onerror = () => rej(new Error('could not load the page drawer'));
      document.head.appendChild(s);
    });
  }
  const esc = (t) => String(t == null ? '' : t).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const frame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r, 30)));
  function el(tag, cls, html) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }

  /**
   * html2canvas mis-draws KaTeX's own little SVGs — the √ sign, the tall | | of a determinant, the [ ] of a matrix,
   * long arrows and wide hats — because they are sized in em and sit in clipped boxes (on the phone the √ vanished,
   * matrices came out scrambled). Just before a page is drawn, each one is swapped for a picture of exactly its
   * visible size, which html2canvas draws faithfully.
   */
  async function prepare(root) {
    const imgs = [];
    root.querySelectorAll('.katex svg').forEach((svg) => {
      const par = svg.parentElement;
      const r = svg.getBoundingClientRect();
      if (!par || !r.width || !r.height) return;
      // rectangles come back zoomed (booklet pages may use CSS zoom); the picture needs plain CSS pixels
      const pr = par.getBoundingClientRect();
      const k = par.offsetHeight > 0 && pr.height > 0 ? pr.height / par.offsetHeight : 1;
      let w = r.width, h = r.height;
      if (getComputedStyle(par).overflow === 'hidden' && pr.width > 0 && pr.width < w) w = pr.width;
      w /= k; h /= k;
      const c = svg.cloneNode(true);
      c.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
      c.setAttribute('width', w.toFixed(2));
      c.setAttribute('height', h.toFixed(2));
      c.setAttribute('fill', getComputedStyle(svg).color || '#000');
      c.removeAttribute('style');
      const img = new Image();
      img.alt = '';
      img.style.cssText = 'display:block;width:' + w.toFixed(2) + 'px;height:' + h.toFixed(2) + 'px;max-width:none;margin:0;padding:0;border:0';
      img.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(c));
      svg.replaceWith(img);
      imgs.push(img);
    });
    await Promise.all(imgs.map((i) => (i.complete ? null : new Promise((res) => { i.onload = i.onerror = res; }))));
  }

  /** A short title for the PDF from the question (or the answer's first heading). */
  function titleOf(question, text) {
    let t = String(question || '').replace(/\s+/g, ' ').trim()
      .replace(/\b(as|in|into)\s+(a\s+)?pdf\b/gi, ' ')
      .replace(/\b(please|pls|plz)\b/gi, ' ')
      .replace(/\b(make|give|create|send|generate|prepare|share|export|convert|download)(\s+me)?\b/gi, ' ')
      .replace(/\b(a|an|the)?\s*pdf(\s+(of|for|on|about|file|format|copy|version))?\b/gi, ' ')
      .replace(/\b(banao|banai|bana|dao|dio|chai|chahiye|korbe|kore|koro|de)\b/gi, ' ')
      .replace(/পিডিএফ|पीडीएफ/g, ' ')
      .replace(/\s+/g, ' ').trim()
      .replace(/^(of|for|on|about|with)\s+/i, '').replace(/^(the|this|my|a|an)\s+/i, '').replace(/^[\s:,.-]+|[\s:,.-]+$/g, '');
    if (t.length < 4) {
      const h = String(text || '').match(/^#{1,3}\s+(.+)$/m);
      t = h ? h[1].replace(/[*_`#]/g, '') : 'Answer';
    }
    t = t.charAt(0).toUpperCase() + t.slice(1);
    return t.length > 90 ? t.slice(0, 87) + '…' : t;
  }

  async function make(text, o) {
    await loadH2C();
    const host = el('div', 'dp-host');
    document.body.appendChild(host);
    try {
      const clean = String(text || '').replace(/```(learn|marks)[\s\S]*?(```|$)/g, '').trim();
      const src = el('div', 'dp-src md', o.render(clean));
      host.appendChild(src);
      if (o.fit) o.fit(src);
      await frame();

      const title = titleOf(o.question, clean);
      const when = new Date().toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
      const pages = [];
      function newPage() {
        const p = el('div', 'dp-page');
        p.appendChild(el('div', 'dp-head', '<b>' + esc(o.app) + '</b><span>' + esc(title) + '</span>'));
        const body = el('div', 'dp-body md');
        p.appendChild(body);
        p.appendChild(el('div', 'dp-foot', '<span>' + esc(when) + '</span><span class="pn"></span>'));
        host.appendChild(p);
        pages.push(p);
        return body;
      }
      let body = newPage();
      body.appendChild(el('h1', 'dp-title', esc(title)));

      const fits = () => body.scrollHeight <= ROOM + 1;
      // keep a heading with what follows it
      function moveHeadingAlong(next) {
        const last = body.lastElementChild;
        if (last && /^H[1-6]$/.test(last.tagName) && body.children.length > 1) next.appendChild(last);
      }
      function place(node) {
        body.appendChild(node);
        if (fits()) return;
        body.removeChild(node);
        // a list or table too long for the rest of the page: split it item by item
        const splittable = /^(OL|UL)$/.test(node.tagName) ? 'li' : node.tagName === 'TABLE' ? 'tr' : null;
        if (splittable && node.querySelectorAll(':scope > ' + (splittable === 'tr' ? 'tbody > tr' : 'li')).length > 1) {
          splitInto(node, splittable);
          return;
        }
        if (body.children.length > 0) {
          const nb = newPage();
          moveHeadingAlong(nb);
          body = nb;
        }
        body.appendChild(node);
        if (!fits()) {
          // one block taller than a page (a big diagram or structure): shrink it to fit
          const h = node.getBoundingClientRect().height || 1;
          const room = ROOM - (body.scrollHeight - h) - 4;
          const k = Math.max(0.35, Math.min(1, room / h));
          node.style.transformOrigin = 'top left';
          node.style.transform = 'scale(' + k.toFixed(3) + ')';
          node.style.height = Math.floor(h * k) + 'px';
          node.style.width = (100 / k).toFixed(1) + '%';
        }
      }
      function splitInto(node, kind) {
        const isTable = kind === 'tr';
        const items = isTable ? [...node.querySelectorAll(':scope > tbody > tr')] : [...node.children];
        const head = isTable ? node.querySelector(':scope > thead') : null;
        const shell = () => {
          const s = node.cloneNode(false);
          if (isTable) {
            if (head) s.appendChild(head.cloneNode(true));
            s.appendChild(document.createElement('tbody'));
          }
          return s;
        };
        let part = shell();
        const box = () => (isTable ? part.querySelector('tbody') : part);
        body.appendChild(part);
        let start = node.getAttribute('start') ? parseInt(node.getAttribute('start'), 10) : 1;
        let count = 0;
        items.forEach((it) => {
          box().appendChild(it);
          if (!fits() && count > 0) {
            box().removeChild(it);
            const nb = newPage();
            body = nb;
            part = shell();
            if (node.tagName === 'OL') part.setAttribute('start', String(start + count));
            body.appendChild(part);
            box().appendChild(it);
          }
          count++;
        });
        if (!fits()) { /* a single huge item: leave it, it is clipped at the page foot */ }
      }
      const blocks = [...src.children];
      for (const b of blocks) place(b);

      pages.forEach((p, i) => { p.querySelector('.pn').textContent = 'Page ' + (i + 1) + ' of ' + pages.length; });
      src.remove();
      await frame();

      for (let i = 0; i < pages.length; i++) {
        if (o.progress) o.progress('Making the PDF… page ' + (i + 1) + ' of ' + pages.length);
        await prepare(pages[i]);
        const c = await window.html2canvas(pages[i], { scale: 2, backgroundColor: '#ffffff', logging: false, width: W, height: H });
        const b64 = c.toDataURL('image/jpeg', 0.86).split(',')[1];
        if (o.send(i, pages.length, b64) === false) throw new Error('could not save page ' + (i + 1));
      }
      o.done(pages.length, title);
    } finally {
      host.remove();
    }
  }

  /** Does the student's message ask for a PDF? */
  function wants(text) {
    const t = String(text || '');
    return /পিডিএফ|पीडीएफ/.test(t)
      || /\b(make|give|create|send|generate|prepare|export|download|want|need|convert|save|share)\b[^.?!\n]{0,40}\bpdf\b/i.test(t)
      || /\bpdf\b[^.?!\n]{0,24}\b(banao|banai|bana|dao|dio|de|chai|chahiye|korbe|kore|koro|format|file|form|version|copy)\b/i.test(t)
      || /\b(as|in|into)\s+(a\s+)?pdf\b/i.test(t);
  }

  return { make, wants, titleOf, prepare };
})();
