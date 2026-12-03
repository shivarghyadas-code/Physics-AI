/*
 * Question-paper booklet: lays an AI-written model paper out on A4 pages like a board question booklet
 * (cover page with booklet numbers, instructions and marks cage; the booklet numbers on every page; page numbers;
 * the answer key on new pages), draws each page to a picture, and hands the pictures to the app, which saves them
 * as one PDF.
 */
window.Booklet = (() => {
  const W = 794, H = 1123;            // A4 at 96 dpi (CSS px)
  const PAD_X = 64, PAD_Y = 46, HEAD = 40, FOOT = 34;
  const BODY_H = H - 2 * PAD_Y - HEAD - FOOT;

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
  const esc = (t) => String(t).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const frame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r, 30)));

  /** Facts from the paper's own header lines. */
  function meta(text) {
    const fm = (text.match(/Full\s*Marks\s*[:\-–]?\s*(\d+)/i) || [])[1] || '';
    const time = ((text.match(/Time\s*(?:Allowed)?\s*[:\-–]\s*([^·|\n*]+)/i) || [])[1] || '').trim();
    const cls = ((text.match(/^[^\n]*Class\s+X[I]{1,2}[^\n]*$/im) || [])[0] || '').replace(/[*_#]/g, '').trim();
    return { fm, time, cls };
  }

  function el(tag, cls, html) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }

  /** right-aligned [marks] at the end of each question */
  function marksRight(root) {
    root.querySelectorAll('p, li').forEach((p) => {
      const h = p.innerHTML;
      const mm = h.match(/\s*\[(\d+(?:\.5|½)?(?:\s*[×x]\s*\d+\s*=\s*\d+)?)\]\s*$/);
      if (mm) p.innerHTML = h.slice(0, mm.index) + ' <span class="qm">[' + mm[1] + ']</span>';
    });
  }

  /**
   * @param m     the paper message: text, booklet {qb, serial, code, centre}
   * @param o     {render(text) -> html, fit(el)?, subject, app, send(i, total, base64) -> bool, done(total), progress(text)}
   */
  async function make(m, o) {
    await loadH2C();
    const b = m.booklet || {};
    const info = meta(m.text || '');
    const host = el('div', 'bk-host');
    document.body.appendChild(host);
    try {
      // 1. the paper as HTML, split into the instructions (cover) and the body (questions, then answer key)
      // sub-parts (a), (b) / (i), (ii) and OR lines on their own lines, as in the board booklet
      const text = String(m.text || '')
        .replace(/\n[ \t]*(\((?:[a-h]|i{1,3}|iv|v|vi{1,3}|ix|x)\)\s)/g, '\n\n$1')
        .replace(/\n[ \t]*(\**OR\**)[ \t]*\n/g, '\n\n$1\n\n');
      const src = el('div', 'bk-src md', o.render(text));
      host.appendChild(src);
      if (o.fit) o.fit(src);
      marksRight(src);
      src.querySelectorAll('p').forEach((p) => { if (/^\s*OR\s*$/.test(p.textContent)) p.classList.add('bk-or'); });
      const blocks = Array.from(src.children);
      const firstSection = blocks.findIndex((x) => /^H[1-4]$/.test(x.tagName) && /^(section|group|part)\b/i.test(x.textContent.trim()));
      const start = firstSection < 0 ? 0 : firstSection;
      let instr = null;
      for (let i = 0; i < start; i++) {
        if (/^H[1-4]$/.test(blocks[i].tagName) && /instruction/i.test(blocks[i].textContent)) {
          const n = blocks[i + 1];
          if (n && /^(UL|OL)$/.test(n.tagName)) instr = n;
        }
      }
      const body = blocks.slice(start).filter((x) => !(x.tagName === 'P' && /^\s*marks\s*check/i.test(x.textContent)));

      // question numbers for the marks cage (before the answer key)
      const qnos = [];
      for (const x of body) {
        if (/^H[1-4]$/.test(x.tagName) && /answer\s*key/i.test(x.textContent)) break;
        const mm = x.textContent.trim().match(/^(\d{1,2})\s*[.)]/);
        if (mm && !qnos.includes(mm[1])) qnos.push(mm[1]);
      }

      // 2. pages
      const pages = [];
      const idLine = (b.code ? 'Paper Code: ' + esc(b.code) + ' &nbsp;·&nbsp; ' : '') + 'Q.B. Sl. No. ' + esc(b.qb || '—')
        + ' &nbsp;·&nbsp; Serial No. ' + esc(b.serial || '—');
      function newPage() {
        const p = el('div', 'bk-page');
        p.appendChild(el('div', 'bk-head', '<span>' + esc(o.subject) + '</span><span>' + idLine + '</span>'));
        const bd = el('div', 'bk-body md');
        p.appendChild(bd);
        p.appendChild(el('div', 'bk-foot', '<span>' + esc(o.app) + ' · model paper for practice</span><span class="pn"></span>'));
        host.appendChild(p);
        pages.push(p);
        return bd;
      }

      // cover page
      const cover = el('div', 'bk-page bk-cover');
      const cage = qnos.length && qnos.length <= 40
        ? '<table class="bk-cage"><tr><th>Q. No.</th>' + qnos.map((q) => '<th>' + esc(q) + '</th>').join('')
          + '<th>Total</th></tr><tr><td>Marks</td>' + qnos.map(() => '<td></td>').join('') + '<td></td></tr></table>'
        : '';
      cover.innerHTML = '<div class="bk-ids"><div><b>Q.B. Sl. No.</b><span>' + esc(b.qb || '—') + '</span></div>'
        + '<div><b>Serial No.</b><span>' + esc(b.serial || '—') + '</span></div></div>'
        + '<div class="bk-title">HIGHER SECONDARY<br>MODEL QUESTION PAPER</div>'
        + '<div class="bk-sub">' + esc(info.cls || 'Class XII') + '</div>'
        + '<div class="bk-subject">' + esc(o.subject.toUpperCase()) + '</div>'
        + '<div class="bk-row"><span>Paper Code: <b>' + esc(b.code || '—') + '</b></span><span>Centre No.: <b>'
        + esc(b.centre || '—') + '</b></span></div>'
        + '<div class="bk-row big"><span>Full Marks: <b>' + esc(info.fm || '—') + '</b></span><span>Time: <b>'
        + esc(info.time || '—') + '</b></span></div>'
        + '<div class="bk-box"><b>Candidate\'s name:</b> ______________________________ &nbsp; <b>Roll No.:</b> ____________</div>'
        + '<div class="bk-box bk-instr"><b>General Instructions</b><div class="md"></div></div>'
        + (cage ? '<div class="bk-box"><b>For the examiner only</b>' + cage + '</div>' : '')
        + '<div class="bk-note">Write the Serial No. above on your answer script, so the app can check it against this paper.</div>';
      if (instr) cover.querySelector('.bk-instr .md').appendChild(instr);
      else cover.querySelector('.bk-instr .md').innerHTML = '<ul><li>Figures in the right-hand margin indicate full marks.</li>'
        + '<li>Answer in your own words as far as practicable.</li><li>Draw neat diagrams wherever necessary.</li></ul>';
      cover.appendChild(el('div', 'bk-foot', '<span>' + esc(o.app) + ' · model paper for practice</span><span class="pn"></span>'));
      host.appendChild(cover);
      pages.push(cover);

      let cur = newPage();
      for (const x of body) {
        const brk = /^H[1-4]$/.test(x.tagName) && /answer\s*key/i.test(x.textContent);
        if (x.tagName === 'HR') continue;
        if (brk && cur.children.length) cur = newPage();
        cur.appendChild(x);
        if (cur.scrollHeight > BODY_H + 1) {
          if (cur.children.length > 1) {
            cur.removeChild(x);
            // keep a heading or a section line with what follows it
            const carry = [];
            let last = cur.lastElementChild;
            while (last && (/^H[1-4]$/.test(last.tagName) || (last.tagName === 'P' && last.children.length === 1
                && last.firstElementChild.tagName === 'EM' && last.textContent.length < 120)) && cur.children.length > 1) {
              carry.unshift(last);
              cur.removeChild(last);
              last = cur.lastElementChild;
            }
            cur = newPage();
            carry.forEach((c) => cur.appendChild(c));
            cur.appendChild(x);
          }
          if (cur.scrollHeight > BODY_H + 1) {   // a single very tall block: shrink it to fit
            const k = Math.max(0.4, (BODY_H - (cur.scrollHeight - x.offsetHeight)) / x.offsetHeight);
            x.style.zoom = String(k);
          }
        }
      }
      if (!pages[pages.length - 1].querySelector('.bk-body').children.length) {
        host.removeChild(pages.pop());
      }
      // cover first
      pages.splice(pages.indexOf(cover), 1);
      pages.unshift(cover);
      pages.forEach((p, i) => { p.querySelector('.pn').textContent = 'Page ' + (i + 1) + ' of ' + pages.length; });
      host.removeChild(src);

      // 3. pictures
      await frame();
      for (let i = 0; i < pages.length; i++) {
        if (o.progress) o.progress('Making the PDF… page ' + (i + 1) + ' of ' + pages.length);
        host.style.top = '0';
        const c = await window.html2canvas(pages[i], { scale: 2, backgroundColor: '#ffffff', logging: false, width: W, height: H });
        const b64 = c.toDataURL('image/jpeg', 0.84).split(',')[1];
        if (o.send(i, pages.length, b64) === false) throw new Error('could not save page ' + (i + 1));
      }
      o.done(pages.length);
    } finally {
      host.remove();
    }
  }

  return { make, W, H };
})();
