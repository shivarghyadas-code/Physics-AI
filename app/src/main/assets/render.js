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

  // ---- diagrams: LaTeX in SVG text becomes plain symbols, labels get a white halo, the picture is framed to fit
  const TEX = {
    Delta: 'Δ', delta: 'δ', alpha: 'α', beta: 'β', gamma: 'γ', Gamma: 'Γ', lambda: 'λ', mu: 'μ', nu: 'ν', pi: 'π',
    theta: 'θ', omega: 'ω', Omega: 'Ω', rho: 'ρ', sigma: 'σ', Sigma: 'Σ', epsilon: 'ε', varepsilon: 'ε', phi: 'φ',
    Phi: 'Φ', psi: 'ψ', eta: 'η', tau: 'τ', chi: 'χ', kappa: 'κ', times: '×', cdot: '·', to: '→', rightarrow: '→',
    leftarrow: '←', Rightarrow: '⇒', leftrightarrow: '↔', rightleftharpoons: '⇌', propto: '∝', infty: '∞', le: '≤',
    leq: '≤', ge: '≥', geq: '≥', neq: '≠', ne: '≠', approx: '≈', pm: '±', circ: '°', degree: '°', partial: '∂',
    nabla: '∇', int: '∫', sum: 'Σ', sqrt: '√', angle: '∠', perp: '⊥', parallel: '∥', hbar: 'ħ', ell: 'ℓ', AA: 'Å'
  };
  const DSUB = { 0: '₀', 1: '₁', 2: '₂', 3: '₃', 4: '₄', 5: '₅', 6: '₆', 7: '₇', 8: '₈', 9: '₉', '+': '₊', '-': '₋', '=': '₌', '(': '₍', ')': '₎',
    a: 'ₐ', e: 'ₑ', o: 'ₒ', x: 'ₓ', h: 'ₕ', k: 'ₖ', l: 'ₗ', m: 'ₘ', n: 'ₙ', p: 'ₚ', s: 'ₛ', t: 'ₜ', i: 'ᵢ', r: 'ᵣ', u: 'ᵤ', v: 'ᵥ', j: 'ⱼ' };
  const DSUP = { 0: '⁰', 1: '¹', 2: '²', 3: '³', 4: '⁴', 5: '⁵', 6: '⁶', 7: '⁷', 8: '⁸', 9: '⁹', '+': '⁺', '-': '⁻', '−': '⁻', '=': '⁼', '(': '⁽', ')': '⁾', n: 'ⁿ', i: 'ⁱ', x: 'ˣ', o: '°' };
  const script = (s, map) => [...s].map((c) => map[c] || c).join('');
  function texToText(t) {
    let s = t.replace(/\\(?:mathrm|text|textbf|mathbf|operatorname|ce|rm|bf|it|mathit)\s*\{([^{}]*)\}/g, '$1');
    s = s.replace(/\\frac\s*\{([^{}]*)\}\s*\{([^{}]*)\}/g, '($1)/($2)');
    s = s.replace(/\\([A-Za-z]+)/g, (m, w) => TEX[w] != null ? TEX[w] : w);
    s = s.replace(/_\{([^{}]*)\}/g, (m, x) => script(x, DSUB)).replace(/_([A-Za-z0-9+\-])/g, (m, x) => script(x, DSUB));
    s = s.replace(/\^\{([^{}]*)\}/g, (m, x) => script(x, DSUP)).replace(/\^([A-Za-z0-9+\-−])/g, (m, x) => script(x, DSUP));
    return s.replace(/[{}]/g, '').replace(/\\,|\;|\\!|~/g, ' ').replace(/\\+(?=[^A-Za-z]|$)/g, '');
  }
  function svgText(s) {
    // only inside <text>/<tspan> content: $…$, \( … \) and bare \commands
    return s.replace(/(<(text|tspan)\b[^>]*>)([^<]*)/g, (m, open, tag, body) => {
      let b = body.replace(/\$\$?([^$]{1,80})\$\$?/g, (x, t) => texToText(t)).replace(/\\\((.{1,80}?)\\\)/g, (x, t) => texToText(t));
      if (/\\[A-Za-z]/.test(b)) b = texToText(b);
      return open + b;
    });
  }
  function haloSvg(s) {
    // a white outline behind every label keeps it readable where it crosses a line or a shape
    return s.replace(/<svg\b/, '<svg data-dgm="1"')
      .replace(/<text\b(?![^>]*\sstroke=)/g, '<text paint-order="stroke" stroke="#ffffff" stroke-width="3" stroke-linejoin="round"');
  }
  /** Frames each drawn diagram so nothing is cut off and no big empty band is left. */
  function fitSvgs(root) {
    (root || document).querySelectorAll('svg[data-dgm]:not([data-fit])').forEach((svg) => {
      if (!svg.isConnected || !svg.getBoundingClientRect().width) return;
      let bb;
      try { bb = svg.getBBox(); } catch (e) { return; }
      if (!bb || bb.width < 10 || bb.height < 10) return;
      svg.setAttribute('data-fit', '1');
      const vb = (svg.getAttribute('viewBox') || '').split(/[\s,]+/).map(Number);
      const pad = 8;
      const nx = bb.x - pad, ny = bb.y - pad, nw = bb.width + 2 * pad, nh = bb.height + 2 * pad;
      if (vb.length === 4 && vb.every((v) => !isNaN(v))) {
        const out = nx < vb[0] - 1 || ny < vb[1] - 1 || nx + nw > vb[0] + vb[2] + 1 || ny + nh > vb[1] + vb[3] + 1;
        const empty = nw * nh < vb[2] * vb[3] * 0.7;
        if (!out && !empty) return;
      }
      svg.setAttribute('viewBox', [nx, ny, nw, nh].map((v) => Math.round(v * 10) / 10).join(' '));
    });
  }
  let fitQueued = false;
  try {
    new MutationObserver(() => {
      if (fitQueued) return;
      fitQueued = true;
      requestAnimationFrame(() => { fitQueued = false; fitSvgs(document); });
    }).observe(document.documentElement, { childList: true, subtree: true });
  } catch (e) { /* no observer: diagrams keep their own frame */ }

  function cleanSvg(src) {
    let s = src.trim();
    const a = s.indexOf('<svg'), b = s.lastIndexOf('</svg>');
    if (a < 0 || b < a) return '';
    s = svgText(s.slice(a, b + 6));
    const safe = DOMPurify.sanitize(s, {
      USE_PROFILES: { svg: true, svgFilters: true },
      FORBID_TAGS: ['foreignObject', 'image', 'use', 'a', 'animate', 'set'],
      FORBID_ATTR: ['href', 'xlink:href', 'style']
    });
    if (!safe || safe.indexOf('<svg') < 0) return '';
    // make it scale with the screen
    return haloSvg(safe.replace(/<svg([^>]*?)\swidth="[^"]*"/, '<svg$1').replace(/<svg([^>]*?)\sheight="[^"]*"/, '<svg$1'));
  }

  /**
   * @param {string} md       the answer text so far
   * @param {boolean} partial true while the answer is still arriving
   */
  function splitNumbered(text) {
    const L = text.split('\n');
    const item = /^ {0,3}\d{1,3}[.)][ \t]/, listLine = /^\s*(\d{1,3}[.)]|[-*+])[ \t]/;
    let fence = /^\s*```/.test(L[0] || '');
    for (let i = 1; i < L.length; i++) {
      if (/^\s*```/.test(L[i])) { fence = !fence; continue; }
      if (fence) continue;
      const prev = L[i - 1];
      if (item.test(L[i]) && prev.trim() && !listLine.test(prev) && !/^\s*\|/.test(prev)) L[i] = '\n' + L[i];
    }
    return L.join('\n');
  }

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

    // 3b. A numbered question right after a plain line (e.g. "[5] (NCERT Ex 4.6 type)" below a displayed equation,
    // which ends the list) would be glued onto that line by Markdown ("… type) 2. ★★★ If A = …"): start it afresh.
    text = splitNumbered(text);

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
