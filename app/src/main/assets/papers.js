/*
 * Question-paper builder: level (Class 11, Class 12, JEE / entrance, BSc, BTech, MSc / PG) → exam or semester →
 * the exam's own pattern (sections, number of questions, marks, time, negative marking), shown before the paper is
 * made and sent to the AI as an exact blueprint.
 *
 * Sources (checked Dec 2026):
 *  - WBCHSE Class XII Sem III (MCQ, OMR) and Sem IV (written) unit-wise marks: WBCHSE official question pattern.
 *  - WBCHSE Class XI Sem I / Sem II unit marks: board syllabus as published by coaching sites (PW, chatrasangi);
 *    Class XI Sem II question split for Mathematics and the 2+5 split of Chemistry Thermodynamics from the board;
 *    the other Sem II splits follow the Sem IV pattern (2-, 3- and 5-mark questions).
 *  - JEE Main 2027 (NTA): per subject 20 MCQ + 5 numerical, +4 / −1, all compulsory.
 *  - JEE Advanced (latest, Paper 1): per subject 4 single-correct (+3/−1), 3 multiple-correct (+4, partial, −2),
 *    6 numerical (+4), 4 match-the-list (+3/−1). The pattern changes every year.
 *  - WBJEE 2026: Mathematics 75 Q / 100 (50×1, 15×2, 10×2), Physics and Chemistry 40 Q / 50 (30×1, 5×2, 5×2);
 *    Category I −¼, Category II −½, Category III (one or more correct) no negative marking.
 *  - NEET (UG) 2026: Physics 45, Chemistry 45, +4 / −1.
 *  - MAKAUT B.Tech end-semester: 70 marks, 3 h; 10 of 12 × 1, 3 of 5 × 5, 3 of 5 × 15.
 *  - University of Calcutta CCF (B.Sc. major theory, e.g. Chemistry CC2): 75 marks, 3 h; 10 × 2, 3 × 5, 4 × 10.
 *  - IIT JAM: 60 Q / 100, 3 h; A 30 MCQ (10×1, 20×2, −⅓/−⅔), B 10 MSQ × 2, C 20 NAT (10×1, 10×2).
 *  - CSIR-NET (CSIR HRDG): Mathematical 20/40/60 (attempt 15/25/20; 2/3/4.75); Physical 20/25/30 (15/20/20;
 *    2/3.5/5); Chemical 20/40/60 (15/35/25; 2/2/4); 200 marks, 3 h.
 *  - GATE: 65 Q / 100, 3 h; General Aptitude 15 + subject 85; MCQ −⅓/−⅔, MSQ and NAT no negative.
 */
window.Papers = (() => {
  const NAME = { math: 'Mathematics', phys: 'Physics', chem: 'Chemistry' };
  const PAPER = { math: 'MA', phys: 'PH', chem: 'CY' };
  const LEVELS = [['xi', 'Class 11'], ['xii', 'Class 12'], ['ent', 'JEE / Entrance'], ['bsc', 'BSc'], ['btech', 'BTech'], ['msc', 'MSc / PG']];
  const LEVEL_WORD = { xi: 'Class XI', xii: 'Class XII', ent: 'entrance exam', bsc: 'B.Sc.', btech: 'B.Tech.', msc: 'M.Sc.' };

  // ---- WBCHSE unit-wise marks
  const MCQ_UNITS = {
    'xi-1': {
      math: [['Sets', 4], ['Relations & Functions', 4], ['Trigonometric Functions', 7], ['Complex Numbers & Quadratic Equations', 6],
        ['Linear Inequalities', 4], ['Permutations & Combinations', 5], ['Limits & Derivatives', 10]],
      phys: [['Physical World & Measurement', 3], ['Kinematics', 12], ['Laws of Motion', 8], ['Work, Energy & Power', 5],
        ['System of Particles & Rotational Motion', 7]],
      chem: [['Some Basic Concepts of Chemistry', 3], ['Structure of Atom', 6], ['Classification of Elements & Periodicity', 4],
        ['Chemical Bonding & Molecular Structure', 6], ['States of Matter: Gases & Liquids', 4], ['s-Block Elements', 5],
        ['Some p-Block Elements (Groups 13 & 14)', 7]]
    },
    'xii-3': {
      math: [['Relations & Functions, Inverse Trigonometric Functions', 7], ['Matrices & Determinants', 10],
        ['Continuity & Differentiability, Application of Derivatives', 15], ['Probability', 8]],
      phys: [['Electrostatics', 8], ['Current Electricity', 8], ['Magnetic Effect of Current & Magnetism', 8],
        ['Electromagnetic Induction & Alternating Current', 8], ['Electromagnetic Waves', 3]],
      chem: [['Solutions (Liquid State)', 8], ['p-Block Elements', 8], ['Haloalkanes & Haloarenes', 5],
        ['Alcohols, Phenols & Ethers', 5], ['Biomolecules', 5], ['Polymers', 4]]
    }
  };
  // [unit, [[number of questions, marks each], …]]
  const WRITTEN_UNITS = {
    'xi-2': {
      math: [['Principle of Mathematical Induction', [[1, 3]]], ['Binomial Theorem', [[1, 2], [1, 4]]],
        ['Sequence & Series', [[1, 2], [1, 4]]], ['Straight Lines', [[1, 2], [1, 3]]], ['Conic Sections', [[1, 2], [2, 4]]],
        ['Statistics', [[1, 3]]], ['Probability', [[2, 2], [1, 3]]]],
      phys: [['Gravitation', [[1, 2], [1, 3]]], ['Properties of Bulk Matter', [[1, 2], [1, 3], [1, 5]]],
        ['Thermodynamics', [[1, 2], [1, 3]]], ['Kinetic Theory of Gases', [[1, 2], [1, 3]]],
        ['Oscillations & Waves', [[1, 2], [1, 3], [1, 5]]]],
      chem: [['Thermodynamics', [[1, 2], [1, 5]]], ['Equilibrium', [[2, 3]]], ['Redox Reactions', [[1, 3]]],
        ['Organic Chemistry: Basic Principles & Techniques', [[1, 2], [1, 5]]], ['Hydrocarbons', [[1, 2], [2, 3]]],
        ['Environmental Chemistry', [[2, 2]]]]
    },
    'xii-4': {
      math: [['Vectors', [[1, 2], [1, 3]]], ['Three Dimensional Geometry', [[1, 2], [2, 4]]], ['Integrals', [[1, 2], [1, 3], [1, 4]]],
        ['Application of Integrals', [[1, 2], [1, 4]]], ['Differential Equations', [[1, 2], [1, 3]]],
        ['Linear Programming', [[1, 2], [1, 3]]]],
      phys: [['Optics', [[3, 2], [1, 3], [1, 5]]], ['Dual Nature of Radiation & Matter', [[2, 2]]], ['Atoms & Nuclei', [[2, 3]]],
        ['Electronic Devices', [[1, 3], [1, 5]]], ['Communication Systems', [[1, 3]]]],
      chem: [['Electrochemistry', [[1, 2], [1, 3]]], ['Chemical Kinetics', [[1, 2], [1, 5]]], ['d- and f-Block Elements', [[2, 3]]],
        ['Coordination Compounds', [[1, 2], [1, 3]]], ['Aldehydes, Ketones & Carboxylic Acids', [[1, 5]]],
        ['Organic Compounds containing Nitrogen', [[2, 2], [1, 3]]]]
    }
  };

  function mcqPattern(key, s, sem, cls) {
    const u = MCQ_UNITS[key][s];
    const fm = u.reduce((a, x) => a + x[1], 0);
    return {
      code: 'SEM-' + sem, title: 'WBCHSE ' + cls + ' · Semester ' + sem + ' (OMR, MCQ)', fm, time: '1 Hour 15 Minutes', kind: 'mcq', wb: true,
      rows: [['Multiple choice (A)–(D), one correct', fm, 1, fm]],
      units: u.map((x) => x[0] + ' ' + x[1]),
      note: 'OMR sheet · no negative marking · ' + u.length + ' units, marks as the board gives them.',
      spec: fm + ' MCQs of 1 mark each, options (A) (B) (C) (D), exactly one correct, no negative marking, answered on an OMR '
        + 'sheet. Unit-wise number of questions (match exactly): ' + u.map((x) => x[0] + ' ' + x[1]).join('; ') + '. Mix direct, '
        + 'numerical, statement-based (Statement I / Statement II), assertion–reason and match-the-column MCQs as the board does. '
        + 'One section: "### Section A — Multiple Choice Questions" with the line "*Choose the correct option. 1 × ' + fm + ' = ' + fm + '*", '
        + 'questions numbered 1 to ' + fm + ' in the order of the units.',
      fmt: fm + ' MCQs of 1 mark each, options (A) (B) (C) (D), exactly one correct, no negative marking (OMR). Mix direct, '
        + 'numerical, statement-based (Statement I / Statement II), assertion–reason and match-the-column MCQs. One section: '
        + '"### Section A — Multiple Choice Questions" with the line "*Choose the correct option. 1 × ' + fm + ' = ' + fm + '*", '
        + 'questions numbered 1 to ' + fm + '.'
    };
  }
  function writtenPattern(key, s, sem, cls) {
    const u = WRITTEN_UNITS[key][s];
    const by = {};
    u.forEach(([, parts]) => parts.forEach(([n, m]) => { by[m] = (by[m] || 0) + n; }));
    const marks = Object.keys(by).map(Number).sort((a, b) => a - b);
    const fm = marks.reduce((a, m) => a + m * by[m], 0);
    const L = 'ABCDE';
    const rows = marks.map((m, i) => ['Section ' + L[i] + ' — ' + (m === 2 ? 'Short Answer Type' : m === 3 ? 'Short Answer Type II' : 'Long Answer Type'), by[m], m, by[m] * m]);
    const topic = u.map(([t, parts]) => t + ' ' + parts.map(([n, m]) => n + '×' + m).join(' + ') + ' = '
      + parts.reduce((a, [n, m]) => a + n * m, 0)).join('; ');
    return {
      code: 'SEM-' + sem, title: 'WBCHSE ' + cls + ' · Semester ' + sem + ' (written)', fm, time: '2 Hours', kind: 'written', wb: true, choice: true,
      rows, units: u.map(([t, parts]) => t + ' ' + parts.reduce((a, [n, m]) => a + n * m, 0)),
      note: (key === 'xi-2' && s !== 'math' ? 'Unit marks as the board gives them; the 2/3/5-mark split follows the Sem IV paper.'
        : 'Unit-wise question split as the board gives it.') + ' The board gives internal choice (answer x out of 2x).',
      spec: 'Written paper. Topic-wise pattern (match exactly): ' + topic + '. Sections by marks: '
        + rows.map((r) => '"### ' + r[0] + '" ' + r[1] + ' questions × ' + r[2] + ' = ' + r[3]).join('; ')
        + '. Within each section keep the unit order above.',
      fmt: 'Written paper. Sections by marks: '
        + rows.map((r) => '"### ' + r[0] + '" ' + r[1] + ' questions × ' + r[2] + ' = ' + r[3]).join('; ') + '.'
    };
  }
  function fullPattern(s, cls, code) {
    const math = s === 'math';
    const rows = math
      ? [['Group A — MCQ', 10, 1, 10], ['Group B — Short answer', 10, 2, 20], ['Group C — Long answer', 5, 4, 20], ['Group D — Long answer', 5, 6, 30]]
      : [['Group A — MCQ', 14, 1, 14], ['Group B — Short answer', 8, 2, 16], ['Group C — Short answer II', 5, 3, 15], ['Group D — Long answer', 5, 5, 25]];
    const fm = rows.reduce((a, r) => a + r[3], 0);
    return {
      code, title: 'WBCHSE ' + cls + ' · full syllabus (old full-year style)', fm, time: '3 Hours 15 Minutes', kind: 'written', wb: true, choice: true,
      rows, note: 'Both semesters\' chapters, marks spread by the board\'s unit weightage. Old annual-exam style — use it for full revision.',
      spec: 'Full-year written paper on the whole ' + cls + ' syllabus (both semesters), marks spread over the units in proportion to '
        + 'the board\'s weightage. Groups: ' + rows.map((r) => '"### ' + r[0] + '" ' + r[1] + ' × ' + r[2] + ' = ' + r[3]).join('; ')
        + '. Group A MCQs have options (A)–(D).',
      fmt: 'Written paper. Groups: ' + rows.map((r) => '"### ' + r[0] + '" ' + r[1] + ' × ' + r[2] + ' = ' + r[3]).join('; ')
        + '. Group A MCQs have options (A)–(D).'
    };
  }

  // ---- competitive and university patterns
  function jeeMain(s) {
    return {
      code: 'JEE-MAIN', title: 'JEE (Main) · Paper 1 · ' + NAME[s], fm: 100, time: '1 Hour (the subject\'s share of the 3-hour paper)', kind: 'cbt',
      rows: [['Section A — MCQ, one correct', 20, 4, 80], ['Section B — Numerical value', 5, 4, 20]],
      note: '+4 correct, −1 wrong, 0 unanswered, in both sections. All 25 questions compulsory (NTA, 2027).',
      rules: ['Section A: 20 multiple choice questions, only one option correct. +4 for the correct answer, −1 for a wrong answer, 0 if not answered.',
        'Section B: 5 numerical value questions; enter the value (rounded off to the nearest integer). +4 correct, −1 wrong.',
        'All questions are compulsory.'],
      spec: 'Section A: 20 MCQs (4 options, one correct), +4/−1. Section B: 5 numerical-value questions (answer is a number, '
        + 'rounded to the nearest integer), +4/−1. All compulsory. Headings "### Section A — Multiple Choice Questions" and '
        + '"### Section B — Numerical Value Questions"; put [4] after each question. Cover the full JEE Main syllabus of ' + NAME[s]
        + ' (Class XI and XII) in the proportion JEE Main usually asks; real JEE Main difficulty and style.'
    };
  }
  function jeeAdv(s) {
    return {
      code: 'JEE-ADV', title: 'JEE (Advanced) · ' + NAME[s] + ' (one paper)', fm: 60, time: '1 Hour (the subject\'s share of the 3-hour paper)', kind: 'cbt',
      rows: [['Section 1 — single correct', 4, 3, 12], ['Section 2 — one or more correct', 3, 4, 12], ['Section 3 — numerical', 6, 4, 24], ['Section 4 — match the list', 4, 3, 12]],
      note: 'Latest Paper 1 layout. S1 and S4: +3 / −1. S2: +4 all correct, partial +3/+2/+1, −2 any wrong. S3: +4, no negative. IIT changes the layout every year.',
      rules: ['Section 1: one option correct. +3 correct, −1 wrong.',
        'Section 2: ONE OR MORE options correct. +4 if all correct options chosen; +3 if all four are correct but three chosen; +2 if three or more are correct but two correct chosen; +1 if two or more are correct but one correct chosen; −2 in all other cases.',
        'Section 3: answer is a NUMERICAL VALUE (non-negative integer or decimal to two places). +4 correct, 0 otherwise.',
        'Section 4: match List-I with List-II; one option correct. +3 correct, −1 wrong.'],
      spec: 'Four sections: "### Section 1 — Single Correct" 4 MCQs (+3/−1); "### Section 2 — One or More Correct" 3 MCQs '
        + '(write "(One or more options correct)"; +4 with partial marking, −2); "### Section 3 — Numerical Value" 6 questions '
        + '(non-negative integer or two-decimal answer, +4, no negative); "### Section 4 — Match the List" 4 questions with a '
        + 'List-I (P, Q, R, S) / List-II (1–5) table and options (A)–(D) (+3/−1). Real JEE Advanced difficulty: multi-concept, '
        + 'no formula-plugging questions. Full JEE Advanced ' + NAME[s] + ' syllabus.'
    };
  }
  function wbjee(s) {
    const m = s === 'math';
    const c = m ? [50, 15, 10] : [30, 5, 5];
    return {
      code: 'WBJEE', title: 'WBJEE · ' + (m ? 'Paper I · Mathematics' : 'Paper II · ' + NAME[s]), fm: m ? 100 : 50,
      time: m ? '2 Hours' : '1 Hour (half of Paper II)', kind: 'cbt', big: m,
      rows: [['Category I — one correct', c[0], 1, c[0]], ['Category II — one correct', c[1], 2, c[1] * 2], ['Category III — one or more correct', c[2], 2, c[2] * 2]],
      note: 'OMR. Category I: +1, −¼. Category II: +2, −½. Category III: +2, no negative (partial if no wrong option marked).',
      rules: ['Category I: only one option correct. +1 correct, −¼ wrong.', 'Category II: only one option correct. +2 correct, −½ wrong.',
        'Category III: one or more options correct. +2 only if all correct options marked; if any wrong option is marked, 0; partial marks = 2 × (correct options marked ÷ total correct options). No negative marking.'],
      spec: 'OMR paper. "### Category I" ' + c[0] + ' MCQs × 1 mark (one correct, −¼); "### Category II" ' + c[1] + ' MCQs × 2 marks '
        + '(one correct, −½); "### Category III" ' + c[2] + ' MCQs × 2 marks (one or more correct, write "(One or more options '
        + 'correct)", no negative). Options (A)–(D). Number questions straight through 1 to ' + (c[0] + c[1] + c[2]) + '. Full WBJEE '
        + NAME[s] + ' syllabus (Class XI + XII), WBJEE difficulty.'
    };
  }
  function neet(s) {
    return {
      code: 'NEET', title: 'NEET (UG) · ' + NAME[s], fm: 180, time: '45 Minutes (the subject\'s share of the 3-hour paper)', kind: 'cbt', big: true,
      rows: [['MCQ, one correct', 45, 4, 180]],
      note: 'Pen and paper (OMR). +4 correct, −1 wrong. All 45 compulsory, no optional questions.',
      rules: ['45 questions, each with four options and only one correct.', '+4 for a correct answer, −1 for a wrong answer, 0 if not answered.', 'All questions are compulsory.'],
      spec: '45 MCQs, one correct of (A)–(D), +4/−1, all compulsory, NCERT-based as NEET is, Class XI and XII ' + NAME[s]
        + ' in NEET\'s usual chapter proportion, including statement-based and assertion–reason items. One section "### Section A — ' + NAME[s] + '".'
    };
  }
  function bsc(s) {
    return {
      code: 'BSC', title: 'B.Sc. ' + NAME[s] + ' (Major) · semester theory', fm: 75, time: '3 Hours', kind: 'written', course: true, uni: 'University of Calcutta (CCF)',
      rows: [['Group A — short (any 10 of 15)', 10, 2, 20], ['Group B — medium (any 3 of 5)', 3, 5, 15], ['Group C — broad (any 4 of 6)', 4, 10, 40]],
      note: 'CU CCF major theory paper (as in the Chemistry Sem 2 modalities). Group C questions are split, e.g. 4+3+3.',
      spec: 'University of Calcutta CCF style. "### Group A" Answer any ten questions out of fifteen, 2 × 10 = 20; "### Group B" '
        + 'Answer any three out of five, 5 × 3 = 15; "### Group C" Answer any four out of six, 10 × 4 = 40, each split into '
        + 'parts such as (a) 4 (b) 3 (c) 3 with marks on each part. Write each group\'s instruction line in italics under its heading.'
    };
  }
  function btech(s) {
    return {
      code: 'BTECH', title: 'B.Tech. · ' + ({ math: 'Engineering Mathematics', phys: 'Engineering Physics', chem: 'Engineering Chemistry' }[s]),
      fm: 70, time: '3 Hours', kind: 'written', course: true, uni: 'MAKAUT, WB',
      rows: [['Group A — very short / MCQ (any 10 of 12)', 10, 1, 10], ['Group B — short (any 3 of 5)', 3, 5, 15], ['Group C — long (any 3 of 5)', 3, 15, 45]],
      note: 'MAKAUT end-semester pattern (70 marks; 30 more come from internal assessment). Group C questions are split, e.g. 5+5+5.',
      spec: 'MAKAUT end-semester style. "### Group A — Very Short Answer Type" Answer any ten out of twelve, 1 × 10 = 10 (MCQ with '
        + 'options or one-line answers, numbered (i)–(xii) inside question 1); "### Group B — Short Answer Type" Answer any three '
        + 'out of five, 5 × 3 = 15; "### Group C — Long Answer Type" Answer any three out of five, 15 × 3 = 45, each split into '
        + '(a), (b), (c) with marks. Engineering-level problems with numbers and units where needed.'
    };
  }
  function jam(s) {
    return {
      code: 'JAM', title: 'IIT JAM · ' + NAME[s] + ' (' + PAPER[s] + ')', fm: 100, time: '3 Hours', kind: 'cbt', big: true,
      rows: [['Section A — MCQ (10 × 1 + 20 × 2)', 30, '1/2', 50], ['Section B — MSQ, one or more correct', 10, 2, 20], ['Section C — NAT, numerical (10 × 1 + 10 × 2)', 20, '1/2', 30]],
      note: 'Section A: −⅓ for 1-mark, −⅔ for 2-mark wrong answers. Sections B and C: no negative, no partial marks.',
      rules: ['Section A: 30 MCQs, one correct. Wrong answer: −1/3 (1-mark) or −2/3 (2-mark).', 'Section B: 10 MSQs, one or more correct; +2 only if all correct options are chosen. No negative or partial marks.',
        'Section C: 20 numerical answer type questions. No negative marking.'],
      spec: '"### Section A — Multiple Choice Questions" Q1–10 of 1 mark and Q11–30 of 2 marks (one correct of four; −1/3 and −2/3); '
        + '"### Section B — Multiple Select Questions" Q31–40 of 2 marks, one or more correct (write "(One or more options correct)"); '
        + '"### Section C — Numerical Answer Type" Q41–50 of 1 mark and Q51–60 of 2 marks (state the answer format, e.g. "up to two '
        + 'decimal places"). Full JAM ' + PAPER[s] + ' syllabus at JAM level.'
    };
  }
  function csir(s) {
    const T = {
      math: { q: [20, 40, 60], a: [15, 25, 20], m: [2, 3, 4.75], neg: 'Parts A and B: 25 % negative marking (−0.5, −0.75). Part C: no negative marking; a question may have more than one correct option.' },
      phys: { q: [20, 25, 30], a: [15, 20, 20], m: [2, 3.5, 5], neg: '25 % negative marking in all parts (−0.5, −0.875, −1.25).' },
      chem: { q: [20, 40, 60], a: [15, 35, 25], m: [2, 2, 4], neg: '25 % negative marking in all parts (−0.5, −0.5, −1).' }
    }[s];
    const sub = { math: 'Mathematical Sciences', phys: 'Physical Sciences', chem: 'Chemical Sciences' }[s];
    return {
      code: 'CSIR-NET', title: 'CSIR-NET · ' + sub, fm: 200, time: '3 Hours', kind: 'cbt', big: true,
      rows: [['Part A — General aptitude (attempt ' + T.a[0] + ')', T.q[0], T.m[0], T.a[0] * T.m[0]],
        ['Part B — Core ' + sub + ' (attempt ' + T.a[1] + ')', T.q[1], T.m[1], T.a[1] * T.m[1]],
        ['Part C — Advanced (attempt ' + T.a[2] + ')', T.q[2], T.m[2], T.a[2] * T.m[2]]],
      note: T.neg + ' Total 200 marks.',
      rules: ['Part A: ' + T.q[0] + ' questions, attempt any ' + T.a[0] + '. Part B: ' + T.q[1] + ', attempt any ' + T.a[1] + '. Part C: ' + T.q[2] + ', attempt any ' + T.a[2] + '.',
        'Only the first questions attempted up to the limit in each part are evaluated.', T.neg],
      spec: '"### Part A — General Aptitude" ' + T.q[0] + ' questions (attempt any ' + T.a[0] + '), ' + T.m[0] + ' marks each; '
        + '"### Part B — Core" ' + T.q[1] + ' questions (attempt any ' + T.a[1] + '), ' + T.m[1] + ' marks each; "### Part C — '
        + 'Advanced" ' + T.q[2] + ' questions (attempt any ' + T.a[2] + '), ' + T.m[2] + ' marks each. ' + T.neg + ' Part A on reasoning, '
        + 'graphs, numerical ability; Parts B and C on the CSIR-NET ' + sub + ' syllabus, Part C analytical and research-level.'
    };
  }
  function gate(s) {
    return {
      code: 'GATE', title: 'GATE · ' + NAME[s] + ' (' + PAPER[s] + ')', fm: 100, time: '3 Hours', kind: 'cbt', big: true,
      rows: [['General Aptitude (5 × 1 + 5 × 2)', 10, '1/2', 15], ['Subject — 1-mark questions', 25, 1, 25], ['Subject — 2-mark questions', 30, 2, 60]],
      note: 'MCQ, MSQ (one or more correct) and NAT mixed. MCQ wrong: −⅓ (1-mark), −⅔ (2-mark). MSQ and NAT: no negative.',
      rules: ['65 questions: General Aptitude 10 (15 marks) and ' + NAME[s] + ' 55 (85 marks).', 'Question types: MCQ (one correct), MSQ (one or more correct), NAT (numerical answer).',
        'MCQ wrong answer: −1/3 for 1-mark, −2/3 for 2-mark questions. No negative marking for MSQ and NAT.'],
      spec: '"### General Aptitude" Q1–5 (1 mark) and Q6–10 (2 marks), verbal, quantitative, analytical and spatial aptitude; '
        + '"### ' + NAME[s] + '" Q11–35 of 1 mark and Q36–65 of 2 marks. Mark every question\'s type in brackets: (MCQ), (MSQ) or '
        + '(NAT), roughly 50 % MCQ, 20 % MSQ, 30 % NAT. Full GATE ' + PAPER[s] + ' syllabus.'
    };
  }
  function msc(s) {
    return {
      code: 'MSC', title: 'M.Sc. ' + NAME[s] + ' · semester theory', fm: 50, time: '2 Hours', kind: 'written', course: true, uni: 'typical university format',
      rows: [['Question 1 — short (any 5 of 8)', 5, 2, 10], ['Broad questions (any 4 of 6)', 4, 10, 40]],
      note: 'Typical West Bengal university M.Sc. paper; papers differ by university — change marks with "Other marks" if yours differs.',
      spec: '"### Group A" Question 1: answer any five of (a)–(h), 2 × 5 = 10; "### Group B" Answer any four questions out of six '
        + '(questions 2–7), 10 × 4 = 40, each split into parts with marks. Postgraduate level: proofs, derivations, research-style problems.'
    };
  }

  /** the exams offered for a level: [id, label, pattern | null (custom)] */
  function exams(level, s) {
    const cls = level === 'xi' ? 'Class XI' : 'Class XII';
    const list = {
      xi: [['sem1', 'Sem I · MCQ', () => mcqPattern('xi-1', s, 'I', cls)], ['sem2', 'Sem II · written', () => writtenPattern('xi-2', s, 'II', cls)],
        ['full', 'Full year', () => fullPattern(s, cls, 'XI-FULL')]],
      xii: [['sem3', 'Sem III · MCQ', () => mcqPattern('xii-3', s, 'III', cls)], ['sem4', 'Sem IV · written', () => writtenPattern('xii-4', s, 'IV', cls)],
        ['full', 'Full syllabus', () => fullPattern(s, cls, 'FULL')]],
      ent: [['jeem', 'JEE Main', () => jeeMain(s)], ['jeea', 'JEE Advanced', () => jeeAdv(s)], ['wbjee', 'WBJEE', () => wbjee(s)]]
        .concat(s === 'math' ? [] : [['neet', 'NEET', () => neet(s)]]),
      bsc: [['cu', 'Semester exam', () => bsc(s)]],
      btech: [['makaut', 'Semester exam', () => btech(s)]],
      msc: [['sem', 'Semester exam', () => msc(s)], ['jam', 'IIT JAM', () => jam(s)], ['csir', 'CSIR-NET', () => csir(s)], ['gate', 'GATE', () => gate(s)]]
    }[level];
    return list.concat([['custom', 'Other marks', null]]);
  }

  const COURSE = {
    bsc: { math: 'Calculus, Geometry & Vector Analysis', phys: 'Mechanics', chem: 'Physical Chemistry I' },
    btech: { math: 'Mathematics-IIA (M201)', phys: 'Engineering Physics (PH101)', chem: 'Engineering Chemistry (CH201)' },
    msc: { math: 'Real & Complex Analysis', phys: 'Quantum Mechanics I', chem: 'Inorganic Chemistry I' }
  };
  const SEMS = { bsc: 8, btech: 8, msc: 4 };

  // ---- the sheet
  let S = null;
  const st = { level: 'xii', exam: 'sem4', choice: 'all', ans: 'yes', len: 'full', sem: '1', picked: [] };
  const q = (x) => document.querySelector(x);
  const esc = (t) => String(t == null ? '' : t).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

  function current() {
    const e = exams(st.level, S.subj).find((x) => x[0] === st.exam) || exams(st.level, S.subj)[0];
    return { id: e[0], label: e[1], p: e[2] ? e[2]() : null };
  }
  function segs(box, items, val, on) {
    box.innerHTML = items.map(([v, t]) => '<button data-v="' + v + '"' + (v === val ? ' class="on"' : '') + '>' + esc(t) + '</button>').join('');
    box.querySelectorAll('button').forEach((b) => { b.onclick = () => { on(b.dataset.v); ui(); }; });
  }
  function ui() {
    const s = S.subj;
    segs(q('#pLevel'), LEVELS, st.level, (v) => { st.level = v; st.exam = exams(v, s)[0][0]; st.sem = '1'; });
    const ex = exams(st.level, s);
    if (!ex.some((x) => x[0] === st.exam)) st.exam = ex[0][0];
    segs(q('#pExam'), ex.map((x) => [x[0], x[1]]), st.exam, (v) => { st.exam = v; });
    const { p } = current();
    q('#pCustom').hidden = !!p;
    const uni = /bsc|btech|msc/.test(st.level) && (!p || p.course);
    q('#pCourseRow').hidden = !uni;
    if (uni) {
      const sel = q('#pSem');
      const n = SEMS[st.level];
      if (sel.options.length !== n) sel.innerHTML = Array.from({ length: n }, (_, i) => '<option value="' + (i + 1) + '">Semester ' + (i + 1) + '</option>').join('');
      sel.value = st.sem;
      q('#pCourse').placeholder = 'Paper / course, e.g. ' + COURSE[st.level][s];
    }
    // the pattern card
    const info = q('#pInfo');
    if (p) {
      info.innerHTML = '<div class="pi-t">' + esc(p.title) + '</div>'
        + '<div class="pi-fm">Full Marks <b>' + p.fm + '</b> · Time <b>' + esc(p.time) + '</b></div>'
        + '<table class="pi-tab"><tr><th>Section</th><th>Qs</th><th>Each</th><th>Marks</th></tr>'
        + p.rows.map((r) => '<tr><td>' + esc(r[0]) + '</td><td>' + r[1] + '</td><td>' + r[2] + '</td><td>' + r[3] + '</td></tr>').join('')
        + '</table>'
        + (p.units ? '<div class="pi-u">' + p.units.map(esc).join(' · ') + '</div>' : '')
        + '<div class="pi-n">' + esc(p.note) + '</div>';
    } else {
      info.innerHTML = '<div class="pi-n">Any full marks and time. The paper follows the ' + esc(customStyle(st.level).split(':')[0]) + ' style for this level.</div>';
    }
    const written = p ? p.kind === 'written' && p.wb : /xi|xii/.test(st.level);
    q('#pChoiceRow').hidden = !(written && (!p || p.choice));
    q('#pLenRow').hidden = !(p && p.big);
    // tap the chapters of this paper to make a chapter-wise paper
    const unitBox = q('#pUnits');
    if (unitBox) {
      const names = p && p.units ? p.units.map((u) => u.replace(/\s+\d+$/, '')) : [];
      st.picked = st.picked.filter((n) => names.indexOf(n) >= 0);
      unitBox.hidden = !names.length;
      unitBox.innerHTML = names.length ? '<p class="small">Only some chapters? Tap them (none = the whole paper):</p>'
        + names.map((n) => '<button class="chap' + (st.picked.indexOf(n) >= 0 ? ' on' : '') + '" data-n="' + esc(n) + '">' + esc(n) + '</button>').join('') : '';
      unitBox.querySelectorAll('button').forEach((b) => {
        b.onclick = () => {
          const n = b.dataset.n, i = st.picked.indexOf(n);
          if (i >= 0) st.picked.splice(i, 1); else st.picked.push(n);
          ui();
        };
      });
    }
    q('#pChapters').placeholder = /bsc|btech|msc/.test(st.level) && (!p || p.course)
      ? 'Units / topics (optional) — empty = the whole paper\'s syllabus'
      : 'Chapters (optional) — empty = full syllabus';
    [['#pChoice', st.choice, (v) => { st.choice = v; }], ['#pAns', st.ans, (v) => { st.ans = v; }], ['#pLen', st.len, (v) => { st.len = v; }]]
      .forEach(([id, val, set]) => q(id).querySelectorAll('button').forEach((b) => {
        b.classList.toggle('on', b.dataset.v === val);
        b.onclick = () => { set(b.dataset.v); ui(); };
      }));
  }
  function customStyle(level) {
    return {
      xi: 'WBCHSE written: 2-mark short answers, 3-mark short answers and 4/5-mark long answers',
      xii: 'WBCHSE written: 2-mark short answers, 3-mark short answers and 4/5-mark long answers',
      ent: 'JEE: single-correct MCQs (+4/−1) and numerical-value questions (+4/−1), JEE Main difficulty',
      bsc: 'University semester (CU CCF): Group A 2-mark short (answer any of more), Group B 5-mark, Group C 10-mark broad questions with parts',
      btech: 'MAKAUT end-semester: Group A 1-mark very short/MCQ, Group B 5-mark short, Group C 15-mark long questions with parts, each with choice',
      msc: 'University M.Sc. semester: Question 1 short 2-mark parts (answer any), then 10-mark broad questions with parts (answer any)'
    }[level];
  }

  function build() {
    const s = S.subj;
    const { p } = current();
    const typed = q('#pChapters').value.trim();
    const ch = st.picked.concat(typed ? [typed] : []).join(', ');
    const course = q('#pCourse').value.trim();
    const sem = q('#pSem').value || st.sem;
    let t;
    if (p) {
      t = 'Make a full question paper.\nPaper code: ' + p.code + '\nExam: ' + p.title
        + (p.course ? ' · Semester ' + sem + (course ? ' · ' + course : '') + (p.uni ? ' (' + p.uni + ')' : '') : '')
        + '\nFull Marks: ' + p.fm + ' · Time: ' + p.time
        + (ch ? '\nCHAPTER PAPER — ONLY these chapters / topics: ' + ch + '. EVERY question must come from them; do NOT set a '
          + 'single question from any other chapter, and IGNORE the board\'s unit-wise split. Spread the questions over the '
          + 'sub-topics of these chapters.' : '')
        + '\nPattern (' + (ch ? 'keep this format, number of questions and marks exactly' : 'follow exactly') + '): '
        + (ch && p.fmt ? p.fmt : p.spec)
        + (p.rules ? '\nMarking scheme (write it under General Instructions): ' + p.rules.join(' ') : '');
      if (p.course && !course) t += '\nNo paper named: set it on the standard semester-' + sem + ' ' + NAME[s] + ' paper of this course.';
    } else {
      const fm = Math.max(5, Math.min(300, parseInt(q('#pMarks').value, 10) || 50));
      const time = q('#pTime').value.trim();
      const code = { xi: 'XI-PRAC', xii: 'PRAC', ent: 'JEE-PRAC', bsc: 'BSC', btech: 'BTECH', msc: 'MSC' }[st.level];
      t = 'Make a full question paper.\nPaper code: ' + code + '\nExam: ' + LEVEL_WORD[st.level] + ' ' + NAME[s]
        + (/bsc|btech|msc/.test(st.level) ? ' · Semester ' + sem + (course ? ' · ' + course : '') : '')
        + '\nFull Marks: ' + fm + (time ? ' · Time: ' + time : ' · Time: as the exam would give for ' + fm + ' marks')
        + '\nPattern: ' + customStyle(st.level) + '. Marks spread over the chapters by their usual weightage and adding up to exactly ' + fm + '.';
    }
    if (ch && !p) t += '\nCHAPTER PAPER — ONLY these chapters / topics: ' + ch + '. Every question must come from them; nothing from any other chapter.';
    if (ch) t += '\nCheck before you finish: every single question is from ' + ch + '.';
    if (p && p.big && st.len === 'half') t += '\nHALF LENGTH practice paper: half the number of questions in every section (round up), same marks per question, same marking scheme; give the new full marks and time in the header.';
    const written = p ? p.kind === 'written' && p.wb && p.choice : /xi|xii/.test(st.level);
    if (written) {
      t += st.choice === 'or' ? '\nGive internal choice in the board\'s 2X way: after EVERY question write a line "OR" and ONE alternative '
        + 'question of the same marks (same chapter), with the same question number; the student answers one of the two. '
        + 'The alternative REPLACES the question, it does not add marks: never put two separate questions under one number, '
        + 'never double a question\'s marks, and count each OR pair once in the Marks check, which must still equal the full marks.'
        : '\nAll questions compulsory, no OR choices.';
    }
    t += st.ans === 'yes'
      ? '\nAdd the answer key at the end' + (p && p.kind !== 'written' ? ' (a table of correct options / values first, then a short worked solution for each)' : ' with step-wise marking scheme') + '.'
      : '\nPaper only, no answers.';
    return t;
  }

  function init(o) {
    S = o;
    // the choices made last time come back (the app remembers them on the phone)
    if (o.saved) ['level', 'exam', 'choice', 'ans', 'len', 'sem'].forEach((k) => { if (typeof o.saved[k] === 'string') st[k] = o.saved[k]; });
    if (!LEVELS.some((x) => x[0] === st.level)) st.level = 'xii';
    q('#pSem').onchange = (e) => { st.sem = e.target.value; };
    q('#pMake').onclick = () => {
      const t = build();
      if (o.remember) o.remember(JSON.stringify(st));
      q('#paperSheet').hidden = true;
      o.make(t);
    };
  }
  function open() { ui(); q('#paperSheet').hidden = false; }

  /**
   * Suggestion chips: the Semester IV chapters with the board's question split, e.g.
   * ['Application of Integrals', '1 × 2 marks + 1 × 4 marks = 6 marks'], and the line for the whole paper.
   */
  function suggestUnits(s) {
    const u = WRITTEN_UNITS['xii-4'][s] || [];
    const total = (parts) => parts.reduce((a, [n, m]) => a + n * m, 0);
    const split = (parts) => parts.map(([n, m]) => n + ' × ' + m + ' marks').join(' + ') + ' = ' + total(parts) + ' marks';
    const fm = u.reduce((a, [, parts]) => a + total(parts), 0);   // Mathematics 40, Physics and Chemistry 35
    return {
      exam: 'WBCHSE Class XII Semester IV ' + NAME[s] + ' (written, ' + fm + ' marks, 2 hours)',
      subject: NAME[s],
      units: u.map(([t, parts]) => [t, split(parts)]),
      all: u.map(([t, parts]) => t + ': ' + split(parts)).join('; '),
      sem3: (MCQ_UNITS['xii-3'][s] || []).map(([t, m]) => t + ' ' + m + ' marks').join('; ')
    };
  }

  return { init, open, build, exams, suggestUnits, LEVELS, _st: st };
})();
