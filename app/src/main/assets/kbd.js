/* The app's own keyboard: letters, numbers, powers and subscripts, and every maths symbol (calculus, algebra, sets,
 * vectors, matrices, Greek), plus the subject's own keys. On the phone it replaces the phone's keyboard (one tap
 * switches back, e.g. for Bengali); on the computer it opens with the Σ button next to the typing box. */
(function () {
  'use strict';
  const $ = (s) => document.querySelector(s);
  const SUBJECT = (document.documentElement.dataset.subject || 'math');
  const DESKTOP = /Electron/.test(navigator.userAgent);

  // ------------------------------------------------------------------ the keys
  // A key is "text" (| marks where the cursor goes), or [label, text], or [label, action].
  const SUP = { 0: '⁰', 1: '¹', 2: '²', 3: '³', 4: '⁴', 5: '⁵', 6: '⁶', 7: '⁷', 8: '⁸', 9: '⁹', '+': '⁺', '-': '⁻', '−': '⁻', '=': '⁼', '(': '⁽', ')': '⁾',
    a: 'ᵃ', b: 'ᵇ', c: 'ᶜ', d: 'ᵈ', e: 'ᵉ', f: 'ᶠ', g: 'ᵍ', h: 'ʰ', i: 'ⁱ', j: 'ʲ', k: 'ᵏ', l: 'ˡ', m: 'ᵐ', n: 'ⁿ', o: 'ᵒ', p: 'ᵖ', r: 'ʳ', s: 'ˢ', t: 'ᵗ', u: 'ᵘ', v: 'ᵛ', w: 'ʷ', x: 'ˣ', y: 'ʸ', z: 'ᶻ', T: 'ᵀ', 'θ': 'ᶿ' };
  const SUB = { 0: '₀', 1: '₁', 2: '₂', 3: '₃', 4: '₄', 5: '₅', 6: '₆', 7: '₇', 8: '₈', 9: '₉', '+': '₊', '-': '₋', '−': '₋', '=': '₌', '(': '₍', ')': '₎',
    a: 'ₐ', e: 'ₑ', h: 'ₕ', i: 'ᵢ', j: 'ⱼ', k: 'ₖ', l: 'ₗ', m: 'ₘ', n: 'ₙ', o: 'ₒ', p: 'ₚ', r: 'ᵣ', s: 'ₛ', t: 'ₜ', u: 'ᵤ', v: 'ᵥ', x: 'ₓ' };

  const QUICK = ['x²', ['xⁿ', 'sup'], '√(|)', '∫ | dx', 'd/dx(|)', 'π', 'θ', '∞', '≤', '≥', '±', '→', '(|)', '=', '/'];

  const TABS = {
    abc: { label: 'abc', rows: [
      ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'],
      ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
      ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'],
      [['⇧', 'shift'], 'z', 'x', 'c', 'v', 'b', 'n', 'm', ',', '.'],
      ['?', '!', "'", '"', ':', ';', '-', '%', '@', '&']] },
    num: { label: '123', rows: [
      ['7', '8', '9', '÷', '(|)', ')', '%'],
      ['4', '5', '6', '×', '[|]', ']', '!'],
      ['1', '2', '3', '−', '{|}', '}', '|'],
      ['0', '.', ',', '+', '=', [ 'a/b', '(|)/()' ], ':']] },
    pow: { label: 'xʸ f(x)', rows: [
      ['x²', 'x³', ['xⁿ', 'sup'], ['x₂', 'sub'], '⁻¹', ['eˣ', 'e^(|)'], ['10ˣ', '10^(|)'], ['aᵇ', '^(|)']],
      [['√', '√(|)'], ['∛', '∛(|)'], ['ⁿ√', 'ⁿ√(|)'], ['|x|', '|‸|'], ['a/b', '(|)/()'], ['log', 'log(|)'], ['ln', 'ln(|)'], ['logₐ', 'log_(|)()']],
      [['sin', 'sin(|)'], ['cos', 'cos(|)'], ['tan', 'tan(|)'], ['cot', 'cot(|)'], ['sec', 'sec(|)'], ['cosec', 'cosec(|)'], ['n!', '!'], ['ⁿCᵣ', 'C(|, )']],
      [['sin⁻¹', 'sin⁻¹(|)'], ['cos⁻¹', 'cos⁻¹(|)'], ['tan⁻¹', 'tan⁻¹(|)'], ['f(x)', 'f(|)'], ['[x]', '[|]'], ['{x}', '{|}'], 'π', 'e']] },
    calc: { label: '∫ d/dx', rows: [
      [['∫', '∫ | dx'], ['∫ₐᵇ', '∫[| → ] ( ) dx'], ['∬', '∬ | dA'], ['∮', '∮'], ['dx', ' dx'], ['dy', ' dy'], ['dt', ' dt'], ['dθ', ' dθ']],
      [['d/dx', 'd/dx(|)'], ['dy/dx', 'dy/dx'], ['d²y/dx²', 'd²y/dx²'], ['dⁿ/dxⁿ', 'dⁿ/dxⁿ(|)'], ['f′(x)', 'f′(|)'], ['f″(x)', 'f″(|)'], ['∂/∂x', '∂/∂x(|)'], '∂'],
      [['lim', 'lim(x→|) '], ['x→0', 'x→0'], ['x→∞', 'x→∞'], ['h→0', 'h→0'], ['Σ', 'Σ(r=1 to |) '], ['Π', 'Π(r=1 to |) '], 'Δ', '∇'],
      [['y′', 'y′'], ['y″', 'y″'], ['ẋ', 'ẋ'], '∞', '→', '⇒', ['e^(x)', 'e^(|)'], ['∫₀^∞', '∫[0 → ∞] | dx']]] },
    rel: { label: '≤ ∈ →', rows: [
      ['≠', '≈', '≡', '∝', '≤', '≥', '<', '>', '±', '∓'],
      ['∈', '∉', '⊂', '⊆', '⊃', '∪', '∩', '∅', '∀', '∃'],
      ['ℝ', 'ℕ', 'ℤ', 'ℚ', 'ℂ', '⇒', '⇔', '∴', '∵', '¬'],
      ['⊥', '∥', '∠', '△', '°', '′', '·', '×', ['a⃗', '⃗'], ['î ĵ k̂', 'î + ĵ + k̂']],
      [['[matrix]', '[| , ; , ]'], ['det', 'det(|)'], ['Aᵀ', 'ᵀ'], ['A⁻¹', '⁻¹'], ['|A|', '|‸|'], ['(a,b)', '(|, )'], ['{x : }', '{x : |}'], ['P(A|B)', 'P(|)'], ['x̄', 'x̄'], ['σ²', 'σ²']]] },
    greek: { label: 'αβγ', rows: [
      ['α', 'β', 'γ', 'δ', 'ε', 'ζ', 'η', 'θ', 'ι', 'κ'],
      ['λ', 'μ', 'ν', 'ξ', 'π', 'ρ', 'σ', 'τ', 'φ', 'ω'],
      ['χ', 'ψ', 'Γ', 'Δ', 'Θ', 'Λ', 'Ξ', 'Π', 'Σ', 'Ω'],
      ['Φ', 'Ψ', 'ϕ', 'ϑ', 'ℓ', 'ħ', '∞', '∂', '∇', '℃']] },
    phys: { label: '⚛ Phys', rows: [
      ['Ω', 'μ', 'λ', ['ε₀', 'ε₀'], ['μ₀', 'μ₀'], 'ħ', 'ν', 'ρ', 'ω', 'φ'],
      [['m s⁻¹', ' m s⁻¹'], ['m s⁻²', ' m s⁻²'], ['N', ' N'], ['J', ' J'], ['W', ' W'], ['V', ' V'], ['A', ' A'], ['C', ' C'], ['T', ' T'], ['Ω', ' Ω']],
      [['×10ⁿ', ' × 10^(|)'], ['eV', ' eV'], ['°C', ' °C'], ['K', ' K'], ['Å', ' Å'], ['Hz', ' Hz'], ['Pa', ' Pa'], ['Wb', ' Wb'], ['F', ' F'], ['H', ' H']],
      [['a⃗', '⃗'], ['î ĵ k̂', 'î + ĵ + k̂'], '⊙', '⊗', '∠', '°', '∝', '≈', 'Δ', '→']] },
    chem: { label: '⚗ Chem', rows: [
      ['→', '⇌', '⟶', '↑', '↓', 'Δ', 'hν', '°C', '≡', '='],
      [['X₂', '₂'], ['X₃', '₃'], ['X₄', '₄'], ['X₅', '₅'], ['X₆', '₆'], ['X⁺', '⁺'], ['X⁻', '⁻'], ['X²⁺', '²⁺'], ['X³⁺', '³⁺'], ['X²⁻', '²⁻']],
      [['H₂O', 'H₂O'], ['CO₂', 'CO₂'], ['NH₃', 'NH₃'], ['H⁺', 'H⁺'], ['OH⁻', 'OH⁻'], ['e⁻', 'e⁻'], ['CH₃', 'CH₃'], ['C₂H₅', 'C₂H₅'], ['C₆H₅', 'C₆H₅'], ['–COOH', '–COOH']],
      [['(aq)', '(aq)'], ['(s)', '(s)'], ['(l)', '(l)'], ['(g)', '(g)'], ['E°', 'E°'], ['ΔH', 'ΔH'], ['ΔG', 'ΔG'], ['Kₐ', 'Kₐ'], ['pH', 'pH'], ['L⁻¹', ' mol L⁻¹']]] }
  };
  const ORDER = ['abc', 'num', 'pow', 'calc', 'rel', 'greek'].concat(SUBJECT === 'physics' ? ['phys'] : SUBJECT === 'chemistry' ? ['chem'] : []);

  const K = { el: null, tab: DESKTOP ? 'pow' : 'abc', shift: false, sup: false, sub: false, open: false, mode: 'app', input: null };

  // ------------------------------------------------------------------ typing
  function map(ch) {
    if (K.sup && SUP[ch] !== undefined) return SUP[ch];
    if (K.sub && SUB[ch] !== undefined) return SUB[ch];
    return ch;
  }
  function insert(text) {
    const i = K.input;
    if (!i) return;
    let t = text.length === 1 ? map(K.shift ? text.toUpperCase() : text) : text;
    let caret = t.indexOf('|');
    if (t === '|‸|') { t = '||'; caret = 1; }           // |x|: cursor between the bars
    else if (caret >= 0 && t.length > 1) t = t.replace('|', '');
    else caret = -1;
    const a = i.selectionStart ?? i.value.length, b = i.selectionEnd ?? a;
    i.value = i.value.slice(0, a) + t + i.value.slice(b);
    const pos = a + (caret >= 0 ? caret : t.length);
    i.setSelectionRange(pos, pos);
    i.dispatchEvent(new Event('input', { bubbles: true }));
    if (K.shift && text.length === 1) { K.shift = false; draw(); }
  }
  function action(a) {
    const i = K.input;
    if (a === 'shift') { K.shift = !K.shift; draw(); return; }
    if (a === 'sup') { K.sup = !K.sup; K.sub = false; draw(); return; }
    if (a === 'sub') { K.sub = !K.sub; K.sup = false; draw(); return; }
    if (a === 'bksp') {
      const s = i.selectionStart, e = i.selectionEnd;
      if (s !== e) { i.value = i.value.slice(0, s) + i.value.slice(e); i.setSelectionRange(s, s); }
      else if (s > 0) {
        const cp = i.value.codePointAt(s - 2) > 0xffff ? 2 : 1;   // whole emoji / symbol
        i.value = i.value.slice(0, s - cp) + i.value.slice(s);
        i.setSelectionRange(s - cp, s - cp);
      }
      i.dispatchEvent(new Event('input', { bubbles: true }));
      return;
    }
    if (a === 'left' || a === 'right') {
      const p = Math.max(0, Math.min(i.value.length, i.selectionStart + (a === 'left' ? -1 : 1)));
      i.setSelectionRange(p, p);
      return;
    }
    if (a === 'space') { insert(' '); return; }
    if (a === 'enter') { insert('\n'); return; }
    if (a === 'phone') { setMode('phone'); return; }
    if (a === 'hide') { hide(); return; }
    if (a.startsWith('tab:')) { K.tab = a.slice(4); draw(); }
  }

  // ------------------------------------------------------------------ drawing
  function keyEl(k, cls) {
    const label = Array.isArray(k) ? k[0] : k.length === 1 ? k : k.replace('|', '').replace('‸', '');
    const what = Array.isArray(k) ? k[1] : k;
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'kk' + (cls ? ' ' + cls : '');
    b.textContent = K.shift && label.length === 1 ? label.toUpperCase() : label;
    const isAction = ['shift', 'sup', 'sub', 'bksp', 'left', 'right', 'space', 'enter', 'phone', 'hide'].includes(what) || /^tab:/.test(what);
    if ((what === 'shift' && K.shift) || (what === 'sup' && K.sup) || (what === 'sub' && K.sub) || what === 'tab:' + K.tab) b.classList.add('on');
    let rep = null;
    b.addEventListener('pointerdown', (e) => {
      e.preventDefault();            // keep the typing box focused
      if (isAction) action(what); else insert(what);
      if (what === 'bksp' || what === 'left' || what === 'right') {
        rep = setTimeout(function again() { action(what); rep = setTimeout(again, 60); }, 420);
      }
    });
    const stop = () => { clearTimeout(rep); rep = null; };
    b.addEventListener('pointerup', stop);
    b.addEventListener('pointerleave', stop);
    b.addEventListener('pointercancel', stop);
    return b;
  }
  function draw() {
    const el = K.el;
    el.innerHTML = '';
    const tabs = document.createElement('div');
    tabs.className = 'kb-tabs';
    for (const t of ORDER) tabs.appendChild(keyEl([TABS[t].label, 'tab:' + t], 'tab'));
    el.appendChild(tabs);
    const quick = document.createElement('div');
    quick.className = 'kb-quick';
    for (const k of QUICK) quick.appendChild(keyEl(k, 'q'));
    el.appendChild(quick);
    const body = document.createElement('div');
    body.className = 'kb-body';
    for (const row of TABS[K.tab].rows) {
      const r = document.createElement('div');
      r.className = 'kb-row';
      for (const k of row) r.appendChild(keyEl(k, Array.isArray(k) && k[0].length > 3 ? 'wide' : ''));
      body.appendChild(r);
    }
    el.appendChild(body);
    const bottom = document.createElement('div');
    bottom.className = 'kb-row kb-bottom';
    [DESKTOP ? ['✕', 'hide', 'sw'] : ['⌨', 'phone', 'sw'], ['xʸ', 'sup', 'mode'], ['x₂', 'sub', 'mode'], ['◀', 'left'], ['space', 'space', 'space'], ['▶', 'right'], ['⌫', 'bksp', 'wide'], ['↵', 'enter']]
      .forEach(([l, a, c]) => bottom.appendChild(keyEl([l, a], c || '')));
    el.appendChild(bottom);
    const hint = document.createElement('div');
    hint.className = 'kb-hint';
    hint.textContent = K.sup ? 'Power mode: what you type now goes up (x²ⁿ⁺¹). Tap xʸ again to come down.'
      : K.sub ? 'Subscript mode: what you type now goes down (H₂O, a₁). Tap x₂ again to come back.' : '';
    hint.hidden = !hint.textContent;
    el.appendChild(hint);
  }

  // ------------------------------------------------------------------ open / close
  function show() {
    if (!K.el) return;
    K.open = true;
    K.el.hidden = false;
    document.body.classList.add('kb-open');
    if (!DESKTOP) K.input.setAttribute('inputmode', 'none');   // the phone's own keyboard stays away
    draw();
    setTimeout(() => { const f = $('#feed'); if (f) f.scrollTop = f.scrollHeight; }, 60);
  }
  function hide() {
    if (!K.el) return;
    K.open = false;
    K.el.hidden = true;
    document.body.classList.remove('kb-open');
  }
  function setMode(m) {
    K.mode = m;
    try { window.PA && window.PA.setSetting('kbd', m); } catch (e) { /* */ }
    const t = $('#kbdBtn');
    if (t) t.classList.toggle('on', m === 'app');
    if (m === 'phone') {
      hide();
      K.input.removeAttribute('inputmode');
      K.input.blur();
      setTimeout(() => K.input.focus(), 80);   // the phone's keyboard opens
    } else {
      K.input.setAttribute('inputmode', 'none');
      K.input.focus();
      show();
    }
  }

  function init() {
    K.input = $('#input');
    if (!K.input) return;
    try {
      const st = JSON.parse(window.PA.init() || '{}');
      if (st.settings && st.settings.kbd) K.mode = st.settings.kbd;
    } catch (e) { /* */ }
    if (DESKTOP) K.mode = 'phone';   // the computer has its own keyboard; Σ opens the symbols
    K.el = document.createElement('div');
    K.el.id = 'mathkbd';
    K.el.hidden = true;
    const app = $('#app');
    app.appendChild(K.el);
    // the switch next to the typing box: the app's keyboard ⇄ the phone's keyboard
    const btn = document.createElement('button');
    btn.id = 'kbdBtn';
    btn.className = 'icon round';
    btn.type = 'button';
    btn.title = DESKTOP ? 'Maths keyboard' : 'Maths keyboard ⇄ phone keyboard';
    btn.textContent = 'Σ';
    btn.addEventListener('pointerdown', (e) => e.preventDefault());
    btn.addEventListener('click', () => {
      if (DESKTOP) { if (K.open) hide(); else { K.input.focus(); show(); } return; }
      setMode(K.mode === 'app' && K.open ? 'phone' : 'app');
    });
    K.input.parentNode.insertBefore(btn, K.input.nextSibling);
    btn.classList.toggle('on', K.mode === 'app' && !DESKTOP);
    if (!DESKTOP && K.mode === 'app') K.input.setAttribute('inputmode', 'none');
    K.input.addEventListener('focus', () => { if (!DESKTOP && K.mode === 'app') show(); });
    K.input.addEventListener('blur', () => {
      setTimeout(() => { if (!DESKTOP && document.activeElement !== K.input) hide(); }, 120);
    });
  }

  window.MathKbd = { isOpen: () => K.open, close: hide };
  document.addEventListener('DOMContentLoaded', init);
})();
