/*
 * Question-paper booklet in the WBCHSE model-paper style: cover page with the serial number on top, Q.B. Sl. No.,
 * subject, semester, year, paper number, time and marks, the instructions in Bengali, English and Hindi, the
 * versions table and the notice boxes; the serial number and centre number as a light watermark down every page;
 * the subject code box, "SECTION - A  [ 2 Marks Questions ]  5 × 2 = 10" headings, numbered questions with
 * A)/B) parts, marks on the right; paper code and "x of N" at the foot of every page; the answer key on new
 * pages. Each page is drawn to a picture and handed to the app, which saves them as one PDF.
 */
window.Booklet = (() => {
  const W = 794, H = 1123;                 // A4 at 96 dpi (CSS px)
  const TOP = 52, BOTTOM = 70;             // page margins (the foot line sits in the bottom margin)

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
  const frame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r, 40)));
  function el(tag, cls, html) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }


  /** cover line, practice note and (for non-board exams) the English instructions, by paper code */
  const UNI = ['Candidates are required to give their answers in their own words as far as practicable.',
    'Figures in the margin indicate full marks.', 'Answer the questions as directed at the head of each group.',
    'Symbols and notations have their usual meanings.'];
  const COVER = {
    'SEM-I': ['CLASS XI · SEMESTER-I ( New System )', 'WBCHSE Class XI Semester-I pattern (OMR)', null],
    'SEM-II': ['CLASS XI · SEMESTER-II ( New System )', 'WBCHSE Class XI Semester-II pattern', null],
    'SEM-III': ['SEMESTER-III ( New System )', 'WBCHSE Semester-III pattern (OMR)', null],
    'SEM-IV': ['SEMESTER-IV ( New System )', 'WBCHSE Semester-IV pattern', null],
    'XI-FULL': ['CLASS XI · FULL SYLLABUS', 'WBCHSE Class XI pattern', null],
    'FULL': ['FULL SYLLABUS', 'WBCHSE Higher Secondary pattern', null],
    'XI-PRAC': ['CLASS XI · PRACTICE PAPER', 'WBCHSE Class XI pattern', null],
    'PRAC': ['PRACTICE PAPER', 'WBCHSE Higher Secondary pattern', null],
    'JEE-MAIN': ['JEE (MAIN) PATTERN · PAPER 1', 'JEE (Main) pattern', ['Section A has multiple choice questions with only one correct option: +4 for a correct answer, −1 for a wrong answer, 0 if not answered.',
      'Section B has numerical value questions: +4 for a correct answer, −1 for a wrong answer.', 'All questions are compulsory.', 'Use only the answer sheet for marking answers; rough work in the space given.']],
    'JEE-PRAC': ['JEE PATTERN · PRACTICE', 'JEE pattern', ['Marking scheme is given at the head of each section.', 'Do the rough work in the space given.']],
    'JEE-ADV': ['JEE (ADVANCED) PATTERN', 'JEE (Advanced) pattern', ['Section 1: one correct option. +3 correct, −1 wrong.',
      'Section 2: one or more correct options. +4 if all correct options are chosen, partial marks for some correct options with no wrong one, −2 otherwise.',
      'Section 3: numerical value answer. +4 correct, 0 otherwise.', 'Section 4: match the lists; one correct option. +3 correct, −1 wrong.']],
    'WBJEE': ['WBJEE PATTERN', 'WBJEE pattern (OMR)', ['Category I: one correct option, +1, −¼ for a wrong answer.', 'Category II: one correct option, +2, −½ for a wrong answer.',
      'Category III: one or more correct options, +2 if all correct options are marked, partial marks otherwise if no wrong option is marked; no negative marking.', 'Darken the bubbles on the OMR sheet with a black/blue ball-point pen only.']],
    'NEET': ['NEET (UG) PATTERN', 'NEET (UG) pattern (OMR)', ['Each question has four options with only one correct answer.', '+4 for a correct answer, −1 for a wrong answer, 0 if not answered.',
      'All questions are compulsory.', 'Use a blue/black ball-point pen only to darken the circles on the OMR sheet.']],
    'BSC': ['B.Sc. SEMESTER EXAMINATION', 'University semester (CCF) pattern', UNI],
    'BTECH': ['B.Tech. END-SEMESTER EXAMINATION', 'MAKAUT end-semester pattern', UNI],
    'MSC': ['M.Sc. SEMESTER EXAMINATION', 'University M.Sc. semester pattern', UNI],
    'JAM': ['IIT JAM PATTERN', 'IIT JAM pattern', ['Section A: MCQs, one correct. Wrong answer: −1/3 for 1-mark and −2/3 for 2-mark questions.', 'Section B: MSQs, one or more correct; marks only if all correct options are chosen. No negative marking.',
      'Section C: numerical answer type. No negative marking.']],
    'CSIR-NET': ['CSIR-NET PATTERN', 'CSIR-NET pattern', ['Answer only the allowed number of questions in each part; extra answers are not evaluated.', 'Negative marking is as stated at the head of each part.', 'Part A tests general aptitude; Parts B and C the subject.']],
    'GATE': ['GATE PATTERN', 'GATE pattern', ['Question types: MCQ (one correct), MSQ (one or more correct), NAT (numerical answer).', 'MCQ wrong answer: −1/3 for 1-mark and −2/3 for 2-mark questions. No negative marking for MSQ and NAT.',
      'General Aptitude carries 15 marks; the subject carries 85 marks.']]
  };
  function englishRules(list) {
    return '<div class="bk-nh en">INSTRUCTIONS</div>'
      + list.map((r) => '<div class="bk-sq"><i></i><div>' + esc(r) + '</div></div>').join('')
      + '<div class="bk-sq"><i></i><div>This question booklet has <span class="np">6</span> pages.</div></div>';
  }

  /** Facts from the paper's own header lines. */
  function meta(text) {
    const fm = (text.match(/Full\s*Marks\s*[:\-–]?\s*(\d+)/i) || [])[1] || '';
    const time = ((text.match(/Time\s*(?:Allowed)?\s*[:\-–]\s*([^·|\n*]+)/i) || [])[1] || '').trim().replace(/\s+/g, ' ');
    return { fm, time };
  }

  /** "[2]" at the end of a line → right-hand margin */
  function marksRight(root) {
    root.querySelectorAll('p, li').forEach((p) => {
      const h = p.innerHTML;
      const mm = h.match(/\s*\[(\d+(?:\.5|½)?(?:\s*[×x]\s*\d+\s*=\s*\d+)?)\]\s*$/);
      if (mm) p.innerHTML = h.slice(0, mm.index) + ' <span class="qm">' + mm[1] + '</span>';
    });
  }

  const isHead = (x) => /^H[1-6]$/.test(x.tagName);
  const QNUM = /^\s*(\d{1,2})\s*[.)]\s*/;
  const SUB = /^\s*\(?((?:[a-h])|(?:i{1,3}|iv|vi{0,3}|ix|x)|[A-H])\)\s*/;

  /** the number at the start of a question paragraph, or null */
  function qnum(p) {
    if (!p || p.tagName !== 'P') return null;
    const f = p.firstChild;
    const t = (f && f.nodeType === 1 && f.tagName === 'STRONG' ? f.textContent : p.textContent.slice(0, 6));
    const m = t.match(QNUM);
    return m ? m[1] : null;
  }
  /** remove the leading "1." from a question paragraph */
  function stripNum(p) {
    const f = p.firstChild;
    if (f && f.nodeType === 1 && f.tagName === 'STRONG' && QNUM.test(f.textContent)) {
      const rest = f.textContent.replace(QNUM, '');
      if (rest.trim()) f.textContent = rest; else p.removeChild(f);
    } else if (f && f.nodeType === 3) {
      f.textContent = f.textContent.replace(QNUM, '');
    }
    while (p.firstChild && p.firstChild.nodeType === 3 && !p.firstChild.textContent.trim()) p.removeChild(p.firstChild);
    return p;
  }
  /** a sub-part paragraph "(a) …" / "(i) …" / "A) …": returns its label, else null */
  function subLabel(p) {
    if (!p || p.tagName !== 'P') return null;
    const m = p.textContent.match(SUB);
    return m ? m[1] : null;
  }
  function stripLabel(p) {
    const walk = (n) => {
      if (!n) return false;
      if (n.nodeType === 3) {
        if (!n.textContent.trim()) return walk(n.nextSibling);
        n.textContent = n.textContent.replace(SUB, '');
        return true;
      }
      if (n.nodeType === 1 && SUB.test(n.textContent)) {
        if (n.textContent.replace(SUB, '').trim() === '') { const nx = n.nextSibling; n.remove(); return walk(nx); }
        return walk(n.firstChild);
      }
      return false;
    };
    walk(p.firstChild);
    return p;
  }
  function sub(label, p) {
    const d = el('div', 'bk-sub');
    d.appendChild(el('span', 'bk-sl', /^[A-H]$/.test(label) ? esc(label) + ')' : '(' + esc(label) + ')'));
    const t = el('div', 'bk-st');
    while (p.firstChild) t.appendChild(p.firstChild);
    d.appendChild(t);
    return d;
  }
  function question(n) {
    const q = el('div', 'bk-q');
    q.appendChild(el('span', 'bk-qn', esc(n) + '.'));
    q.appendChild(el('div', 'bk-qt'));
    return q;
  }
  function blockMarks(q) {
    return Array.from(q.querySelectorAll('.qm')).map((x) => parseFloat(String(x.textContent).replace('½', '.5')) || 0);
  }

  /**
   * Turns the rendered paper into booklet blocks: section headings, questions (with their parts and OR choices
   * folded in), and the answer key (which starts on a new page).
   */
  function structure(src) {
    const out = [];
    const kids = Array.from(src.children);
    let i = kids.findIndex((x) => isHead(x) && /^(section|group|part|category)\b/i.test(x.textContent.trim()));
    if (i < 0) i = kids.findIndex((x) => qnum(x));
    if (i < 0) i = 0;
    let sec = null, cur = null, inKey = false;
    for (; i < kids.length; i++) {
      const x = kids[i];
      const txt = x.textContent.trim();
      if (x.tagName === 'HR') continue;
      if (x.tagName === 'P' && /^marks\s*check/i.test(txt)) continue;
      if (isHead(x)) {
        if (/answer\s*key/i.test(txt)) {
          inKey = true;
          out.push({ el: el('div', 'bk-sec bk-key', '<div class="bk-st1">ANSWER KEY &amp; MARKING SCHEME</div>'), brk: true });
          cur = null; sec = null;
          continue;
        }
        const letter = (txt.match(/^(?:section|group|part|category)\s*[-–—:]?\s*([A-Z]|[IVX]+|\d+)\b/i) || [])[1];
        const word = /^group/i.test(txt) ? 'GROUP' : /^part/i.test(txt) ? 'PART' : /^category/i.test(txt) ? 'CATEGORY' : 'SECTION';
        const s = el('div', 'bk-sec');
        s.innerHTML = '<div class="bk-st1">' + (letter ? word + ' - ' + esc(letter.toUpperCase()) : esc(txt.toUpperCase()))
          + '</div><div class="bk-st2"><span class="c"></span><span class="r"></span></div>';
        sec = { el: s, qs: [] };
        out.push({ el: s, sec });
        cur = null;
        continue;
      }
      // the section's own "Answer all questions. 2 × 5 = 10" line
      if (sec && !sec.qs.length && x.tagName === 'P' && x.querySelector('em') && txt.length < 140 && !qnum(x)) {
        sec.note = txt;
        continue;
      }
      if (x.tagName === 'P' && /^\**\s*OR\s*\**$/.test(txt)) {
        const nx = kids[i + 1];
        if (cur && nx && qnum(nx) && qnum(nx) === cur.n) {
          // fold "n. … OR n. …" into "n. Answer any one question out of two : A) … B) …"
          const alt = stripNum(nx);
          i++;
          const qt = cur.q.querySelector('.bk-qt');
          if (!cur.choice) {
            const first = el('div', 'bk-sub');
            first.appendChild(el('span', 'bk-sl', 'A)'));
            const ft = el('div', 'bk-st');
            while (qt.firstChild) ft.appendChild(qt.firstChild);
            first.appendChild(ft);
            qt.appendChild(el('div', 'bk-any', 'Answer any <b>one</b> question out of two :'));
            qt.appendChild(first);
            cur.choice = 1;
          }
          cur.choice++;
          qt.appendChild(sub(String.fromCharCode(64 + cur.choice), alt));
          cur.last = qt.lastElementChild.querySelector('.bk-st');
        } else {
          out.push({ el: el('div', 'bk-or', 'OR') });
        }
        continue;
      }
      const n = qnum(x);
      if (n) {
        const q = question(n);
        const qt = q.querySelector('.bk-qt');
        stripNum(x);
        const lab0 = subLabel(x);   // "7. (a) …": the question starts with its first part
        if (lab0) qt.appendChild(sub(lab0, stripLabel(x))); else qt.appendChild(x);
        cur = { n, q, last: qt };
        out.push({ el: q });
        if (sec && !inKey) sec.qs.push(q);
        continue;
      }
      const lab = subLabel(x);
      if (cur && lab) {
        cur.last.appendChild(sub(lab, stripLabel(x)));
        continue;
      }
      if (cur && (x.tagName === 'P' || /^(UL|OL|TABLE|DIV|FIGURE|PRE)$/.test(x.tagName))) {
        cur.last.appendChild(x);   // options, a figure or a table that belongs to the question
        continue;
      }
      out.push({ el: x });
    }
    // section lines: "[ 2 Marks Questions ]" and "5 × 2 = 10"
    for (const blk of out) {
      if (!blk.sec) continue;
      const s = blk.sec;
      const marks = s.qs.map((q) => {
        const ms = blockMarks(q);
        if (!ms.length) return 0;
        // a question with A)/B) choices counts once; with parts, the parts add up
        return q.querySelector('.bk-any') ? Math.max(...ms) : ms.reduce((a, c) => a + c, 0);
      });
      const count = (v) => marks.filter((x) => x === v).length;
      const per = marks.length ? marks.slice().sort((a, c) => count(c) - count(a))[0] : 0;
      const total = marks.reduce((a, c) => a + c, 0);
      const same = marks.every((v) => v === per);
      const c = s.el.querySelector('.c'), r = s.el.querySelector('.r');
      if (per) c.textContent = '[ ' + per + (per === 1 ? ' Mark' : ' Marks') + ' Questions ]';
      else if (s.note) c.textContent = s.note;
      if (same && per && s.qs.length) r.textContent = s.qs.length + ' × ' + per + ' = ' + total;
      else if (total) r.textContent = String(total);
    }
    return out;
  }

  function watermark(page, serial, centre) {
    const wm = el('div', 'bk-wm');
    for (let y = 170; y < H - 170; y += 300) {
      const a = el('div', 'bk-wv', esc(serial)); a.style.cssText = 'top:' + y + 'px;left:' + (W / 2 - 92) + 'px';
      const b = el('div', 'bk-wv', esc(serial)); b.style.cssText = 'top:' + y + 'px;left:' + (W / 2 + 54) + 'px';
      const c = el('div', 'bk-wc', esc(centre)); c.style.cssText = 'top:' + (y + 30) + 'px;left:' + (W / 2 - 18) + 'px';
      wm.appendChild(a); wm.appendChild(b); wm.appendChild(c);
    }
    page.appendChild(wm);
  }

  /**
   * @param m  the paper message: text, booklet {qb, serial, code, centre}
   * @param o  {render(text) -> html, fit(el)?, subject, short, app, send(i, total, base64) -> bool, done(total), progress(text)}
   */
  async function make(m, o) {
    await loadH2C();
    const b = m.booklet || {};
    const info = meta(m.text || '');
    const code = b.code || '';
    const sem = (code.match(/MQP\/([A-Z0-9-]+)\//) || [])[1] || '';
    const year = '20' + ((code.match(/\/(\d{2})\d+\(/) || [])[1] || '27');
    const paperNo = parseInt(b.qb, 10) || 1;
    const cv = COVER[sem] || COVER.PRAC;
    const semLine = cv[0], semWords = cv[1], rules = cv[2];
    const serial = b.serial || '';
    const centre = b.centre || '118';
    const short = o.short || o.subject.slice(0, 4).toUpperCase();

    const host = el('div', 'bk-host');
    document.body.appendChild(host);
    try {
      // 1. the paper as booklet blocks
      const text = String(m.text || '')
        .replace(/\n[ \t]*(\((?:[a-h]|i{1,3}|iv|v|vi{1,3}|ix|x)\)\s)/g, '\n\n$1')
        .replace(/\n[ \t]*((?:\*\*)?OR(?:\*\*)?)[ \t]*\n/g, '\n\n$1\n\n');
      const src = el('div', 'bk-src md', o.render(text));
      host.appendChild(src);
      if (o.fit) o.fit(src);
      marksRight(src);
      const blocks = structure(src);

      // 2. pages
      const pages = [];
      const foot = () => el('div', 'bk-foot', '<span class="code">' + esc(code) + '</span><span class="pn"></span>');
      function newPage() {
        const p = el('div', 'bk-page');
        watermark(p, serial, centre);
        p.appendChild(el('div', 'bk-tag', esc(short)));
        const bd = el('div', 'bk-body');
        p.appendChild(bd);
        p.appendChild(foot());
        host.appendChild(p);
        pages.push(p);
        return bd;
      }
      const room = H - TOP - BOTTOM - 56;   // body height under the subject box

      // cover
      const cover = el('div', 'bk-page bk-cover');
      watermark(cover, serial, centre);
      const WB_RULES = ''
        + '<div class="bk-di"><i>◈</i><div class="bn">পরিমিত এবং যথাযথ উত্তরের জন্য বিশেষ মূল্য দেওয়া হবে। বর্ণাশুদ্ধি, অপরিচ্ছন্নতা এবং অপরিষ্কার হস্তাক্ষরের ক্ষেত্রে নম্বর কেটে নেওয়া হবে। উপান্তে প্রশ্নের পূর্ণমান সূচিত আছে।</div></div>'
        + '<div class="bk-di"><i>◈</i><div class="en"><b><em>Special credit will be given for answers which are brief and to the point. Marks will be deducted for spelling mistakes, untidiness and bad handwriting. Figures in the margin indicate full marks for the questions.</em></b></div></div>'
        + '<div class="bk-di"><i>◈</i><div class="hi">संक्षिप्त तथा बिंदुवार (सटीक) उत्तर के लिए विशेष अंक दिया जायेगा। वर्तनी अशुद्धि, अव्यवस्थित तथा खराब लिखावट के मामले में अंक काटा जायेगा। उपांत के अंक पूर्णांक के द्योतक हैं।</div></div>'
        + '<div class="bk-nh">নির্দেশাবলি</div>'
        + '<div class="bk-sq"><i></i><div>এই প্রশ্নপুস্তিকাটির পৃষ্ঠা সংখ্যা <span class="np">6</span>।</div></div>'
        + '<div class="bk-sq"><i></i><div>এই প্রশ্নপুস্তিকাটি ইংরেজি ভাষায় মুদ্রিত (English Version)।</div></div>'
        + '<div class="bk-sq"><i></i><div>প্রদত্ত নির্দেশ অনুসারে প্রশ্নের উত্তর দাও। মূল উত্তরপত্রেই কেবল প্রশ্নের উত্তর দিতে হবে, অন্যত্র নয়।</div></div>'
        + '<div class="bk-sq"><i></i><div>প্রয়োজন অনুযায়ী মূল উত্তরপত্রে রাফ / খসড়া কার্য করা যাবে এবং শেষে কোনাকুনি ভাবে কেটে দেবে।</div></div>'
        + '<table class="bk-ver"><tr><th>ভাষান্তর/Versions/भाषा</th><th>পৃষ্ঠা থেকে/From Page/पृष्ठ से</th><th>পৃষ্ঠা পর্যন্ত/To Page/पृष्ठ तक</th></tr>'
        + '<tr><td>ইংরেজী/English/अंग्रेजी</td><td>2</td><td class="np">6</td></tr></table>'
      ;
      cover.insertAdjacentHTML('beforeend', '<div class="bk-serial">' + esc(serial) + '</div>'
        + '<div class="bk-qb">Q.B. Sl. No. : ' + esc(String(paperNo).padStart(2, '0')) + '</div>'
        + '<div class="bk-subj">' + esc(o.subject.toUpperCase()) + '</div>'
        + '<div class="bk-semline">' + esc(semLine) + '</div>'
        + '<div class="bk-year"><span>' + esc(year) + '</span></div>'
        + '<div class="bk-mqp">MODEL QUESTION PAPER – ' + paperNo + '</div>'
        + '<div class="bk-setby">Prepared by : ' + esc(o.app) + '</div>'
        + '<div class="bk-tm"><span>Total Time : ' + esc(info.time || '2 Hours') + ' ]</span><span>[ Total Marks : '
        + esc(info.fm || '') + '</span></div>'
        + (rules ? englishRules(rules) : WB_RULES)
        + '<div class="bk-box1">This is a Model Question Paper prepared for practice in the ' + esc(semWords) + '. Attempt it in one sitting of '
        + esc((info.time || '2 hours').toLowerCase()) + ' and answer only in your answer script.</div>'
        + '<div class="bk-box2"><div class="bn">প্রশ্নপুস্তিকাটি খোলার আগে নির্দেশাবলি ভালোভাবে পড়ো।</div>'
        + '<div>Read the instructions carefully before opening this Question Booklet.</div>'
        + '<div class="hi">प्रश्न पुस्तिका खोलने से पहले निर्देशों को ध्यान से पढ़ें।</div></div>');
      cover.appendChild(foot());
      host.appendChild(cover);
      pages.push(cover);

      let cur = newPage();
      for (const blk of blocks) {
        const x = blk.el;
        if (blk.brk && cur.children.length) cur = newPage();
        cur.appendChild(x);
        if (cur.scrollHeight > room + 1) {
          if (cur.children.length > 1) {
            cur.removeChild(x);
            const carry = [];
            const last = cur.lastElementChild;
            if (last && last.classList.contains('bk-sec') && cur.children.length > 1) { carry.push(last); cur.removeChild(last); }
            cur = newPage();
            carry.forEach((c) => cur.appendChild(c));
            cur.appendChild(x);
          }
          if (cur.scrollHeight > room + 1) {   // one very tall block: shrink it to fit
            const k = Math.max(0.45, (room - (cur.scrollHeight - x.offsetHeight)) / x.offsetHeight);
            x.style.zoom = String(k);
          }
        }
      }
      const lastBody = pages[pages.length - 1].querySelector('.bk-body');
      if (pages.length > 2 && lastBody && !lastBody.children.length) host.removeChild(pages.pop());
      pages.forEach((p, i) => { p.querySelector('.pn').textContent = (i + 1) + ' of ' + pages.length; });
      cover.querySelectorAll('.np').forEach((x) => { x.textContent = String(pages.length); });
      host.removeChild(src);

      // 3. pictures
      await frame();
      for (let i = 0; i < pages.length; i++) {
        if (o.progress) o.progress('Making the PDF… page ' + (i + 1) + ' of ' + pages.length);
        if (window.DocPdf && DocPdf.prepare) await DocPdf.prepare(pages[i]);   // √, matrices, determinants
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
