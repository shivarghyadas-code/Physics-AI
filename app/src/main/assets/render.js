/* Turns the AI's answer (Markdown + LaTeX + ```svg diagrams) into safe HTML. */
(function () {
  'use strict';

  marked.setOptions({ gfm: true, breaks: false });

  // Placeholders use "§" so Markdown leaves them alone.
  const PH = (k, i) => '§' + k + i + '§';

  function renderTex(tex, display) {
    try {
      return katex.renderToString(tex, {
        displayMode: display, throwOnError: false, strict: 'ignore', trust: false,
        output: 'html', maxExpand: 500,
        macros: { '\\degree': '^\\circ', '\\ohm': '\\Omega', '\\micro': '\\mu' }
      });
    } catch (e) {
      const s = document.createElement('span');
      s.className = 'math-err';
      s.textContent = tex;
      return s.outerHTML;
    }
  }

  function cleanSvg(src) {
    let s = src.trim();
    const a = s.indexOf('<svg'), b = s.lastIndexOf('</svg>');
    if (a < 0 || b < a) return '';
    s = s.slice(a, b + 6);
    const safe = DOMPurify.sanitize(s, {
      USE_PROFILES: { svg: true, svgFilters: true },
      FORBID_TAGS: ['foreignObject', 'image', 'use', 'a', 'animate', 'set'],
      FORBID_ATTR: ['href', 'xlink:href', 'style']
    });
    if (!safe || safe.indexOf('<svg') < 0) return '';
    // make it scale with the screen
    return safe.replace(/<svg([^>]*?)\swidth="[^"]*"/, '<svg$1').replace(/<svg([^>]*?)\sheight="[^"]*"/, '<svg$1');
  }

  /**
   * @param {string} md       the answer text so far
   * @param {boolean} partial true while the answer is still arriving
   */
  function render(md, partial) {
    let text = String(md || '');
    const svgs = [], maths = [];

    // 0. the hidden ```marks block (positions for the red-ink marking) is for the app, not for reading
    text = text.replace(/```marks[\s\S]*?(```|$)/g, '');
    text = text.replace(/```learn[\s\S]*?(```|$)/g, '');   // the hidden topic tag

    // 1. ```svg diagrams (a half-written one at the end is shown as "drawing…")
    text = text.replace(/```\s*(?:svg|xml|html)?\s*\n?(\s*<svg[\s\S]*?<\/svg>)\s*```/gi, (_, s) => {
      svgs.push(s);
      return '\n\n' + PH('S', svgs.length - 1) + '\n\n';
    });
    text = text.replace(/(^|\n)(<svg[\s\S]*?<\/svg>)/g, (_, pre, s) => {
      svgs.push(s);
      return pre + '\n' + PH('S', svgs.length - 1) + '\n';
    });
    let drawing = false;
    if (partial) {
      const open = text.search(/```\s*(?:svg|xml|html)?\s*\n?\s*<svg|(^|\n)<svg/i);
      if (open >= 0) { text = text.slice(0, open); drawing = true; }
    }

    // 2. Protect code blocks from math parsing
    const codes = [];
    text = text.replace(/```[\s\S]*?```|`[^`\n]+`/g, (m) => { codes.push(m); return PH('C', codes.length - 1); });

    // 3. Math: $$..$$, \[..\], \(..\), $..$
    const keep = (tex, disp) => { maths.push([tex, disp]); return PH(disp ? 'D' : 'M', maths.length - 1); };
    text = text.replace(/\$\$([\s\S]+?)\$\$/g, (_, t) => '\n\n' + keep(t.trim(), true) + '\n\n');
    text = text.replace(/\\\[([\s\S]+?)\\\]/g, (_, t) => '\n\n' + keep(t.trim(), true) + '\n\n');
    text = text.replace(/\\\(([\s\S]+?)\\\)/g, (_, t) => keep(t.trim(), false));
    text = text.replace(/(^|[^\\$])\$(?!\s)([^$\n]+?)(?<!\s)\$(?!\d)/g, (_, pre, t) => pre + keep(t, false));
    if (partial) {
      // hide an unfinished $$ block at the very end so raw LaTeX does not flash
      const k = text.lastIndexOf('$$');
      if (k >= 0) text = text.slice(0, k);
    }

    text = text.replace(/§C(\d+)§/g, (_, i) => codes[+i]);

    // 4. Markdown -> HTML -> sanitise
    let html = marked.parse(text);
    html = DOMPurify.sanitize(html, { FORBID_TAGS: ['style', 'form', 'input', 'img', 'iframe'], FORBID_ATTR: ['style'] });

    // 5. Put math and diagrams back
    html = html.replace(/<p>\s*§D(\d+)§\s*<\/p>/g, (_, i) => renderTex(maths[+i][0], true));
    html = html.replace(/§([DM])(\d+)§/g, (_, k, i) => renderTex(maths[+i][0], k === 'D'));
    html = html.replace(/<p>\s*§S(\d+)§\s*<\/p>|§S(\d+)§/g, (_, a, b) => {
      const svg = cleanSvg(svgs[+(a || b)]);
      return svg ? '<div class="diagram">' + svg + '</div>' : '';
    });
    if (drawing) html += '<p class="drawing">✏️ Drawing the diagram…</p>';
    return html;
  }

  window.PhysicsRender = { render };
})();
