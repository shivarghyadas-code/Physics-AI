package com.shivarghya.physics;

/**
 * WBCHSE board knowledge for Class XII Physics: the official Semester IV syllabus (including the WB-only topics CBSE
 * does not have), the paper's exact question split, and the question types the West Bengal board keeps setting. Sent
 * with board-level Suggestion, Practice and Question-paper requests so every AI (Gemini, Claude, ChatGPT) writes
 * WB-board questions, not CBSE ones.
 *
 * Sources (checked Dec 2026): WBCHSE Semester IV Physics syllabus (Full Marks 35) and the board's unit-wise question
 * split (see papers.js); Semester III unit marks from the board's MCQ pattern.
 */
final class Board {
    private Board() {}

    /** Only for the board level, and only for the modes that write questions. */
    static boolean wanted(String mode, String level) {
        boolean board = level == null || level.isEmpty() || "board".equals(level);
        return board && ("suggest".equals(mode) || "practice".equals(mode) || "paper".equals(mode));
    }

    static String pack() {
        return "[WBCHSE BOARD KNOWLEDGE — Class XII Physics. This is the official West Bengal board syllabus and pattern: "
                + "follow it over your own idea of the syllabus, and never use the CBSE pattern or CBSE-only topics.\n"
                + "HOW TO USE IT: (a) a Semester IV chapter, \"full syllabus\", \"all chapters\" or no chapter named → "
                + "Semester IV, exactly as below. (b) a Semester III chapter → that exam is 1-mark MCQs on an OMR sheet: say "
                + "so in one line and make (A)–(D) MCQs in the board's style. (c) \"whole Class 12\" / \"both semesters\" / "
                + "\"full year\" → the old full-year HS paper: Group A 14 MCQ × 1, Group B 8 × 2, Group C 5 × 3, Group D "
                + "5 × 5, chapters of both semesters by weight. (d) Class XI, JEE, NEET or university → ignore this block.\n\n"
                + "SEMESTER IV (written, 35 marks, 2 hours; only 2-, 3- and 5-mark questions): Optics 3×2 + 1×3 + 1×5 = 14 "
                + "| Dual Nature of Radiation & Matter 2×2 = 4 | Atoms & Nuclei 2×3 = 6 | Electronic Devices 1×3 + 1×5 = 8 "
                + "| Communication Systems 1×3 = 3. So the paper is 5 two-mark (Optics 3, Dual Nature 2), 5 three-mark "
                + "(Optics, Atoms & Nuclei 2, Electronic Devices, Communication) and 2 five-mark (Optics, Electronic "
                + "Devices) questions.\n"
                + "SEMESTER III (MCQ, done): Electrostatics 8, Current Electricity 8, Magnetic Effect of Current & "
                + "Magnetism 8, Electromagnetic Induction & AC 8, Electromagnetic Waves 3. These are NOT in Semester IV.\n\n"
                + "SEMESTER IV SYLLABUS — stay strictly inside it:\n"
                + "- Ray optics & optical instruments: reflection, spherical mirrors, mirror formula; refraction, total "
                + "internal reflection and its uses, optical fibre; refraction at a spherical surface, lenses, thin-lens "
                + "formula, lens-maker's formula; DISPLACEMENT METHOD (conjugate points), magnification; thin lenses in "
                + "contact, lens–mirror combinations; refraction and dispersion through a prism; scattering (blue sky, red "
                + "sun); human eye, accommodation, myopia and hypermetropia (qualitative only); microscopes and "
                + "astronomical telescopes (refracting and reflecting) and their magnifying powers.\n"
                + "- Wave optics: wavefront, Huygens' principle, reflection and refraction of plane waves; interference, "
                + "Young's double slit, coherent sources and sustained interference, maxima/minima by path and phase "
                + "difference, fringe width; Fraunhofer single-slit diffraction, width of the central maximum; resolving "
                + "power of microscope and telescope; polarisation, plane-polarised light, Brewster's law, uses of "
                + "plane-polarised light and Polaroids.\n"
                + "- Dual nature: photoelectric effect, Hertz's and Lenard's observations, Einstein's photoelectric "
                + "equation, particle nature of light; matter waves, de Broglie relation and simple applications.\n"
                + "- Atoms: α-particle scattering, Rutherford's model, Bohr's model of hydrogen-like atoms, energy levels, "
                + "hydrogen spectrum; X-RAYS: elementary theory of production, continuous and characteristic X-rays "
                + "(origin and properties only), MOSELEY'S LAW.\n"
                + "- Nuclei: composition and size, atomic mass, isotopes, isobars, isotones; radioactivity — α, β, γ and "
                + "their properties, decay law; mass–energy relation, mass defect, binding energy per nucleon and its "
                + "variation with mass number; fission and fusion.\n"
                + "- Electronic devices: thermionic emission, VACUUM DIODE AND TRIODE (basic ideas); energy bands "
                + "(qualitative); intrinsic and extrinsic semiconductors; p-n junction, forward/reverse bias, I–V "
                + "characteristics; LED, photodiode, solar cell, Zener diode and Zener as voltage regulator; junction "
                + "transistor (npn, pnp), transistor action, characteristics, CE amplifier, transistor as a switch; "
                + "analogue and digital signals, decimal and binary numbers; logic gates OR, AND, NOT, NAND, NOR "
                + "(symbol, truth table, Boolean expression) and simple combinations.\n"
                + "- Communication systems: elements (block diagram only); AM and FM as concepts; bandwidth of signals "
                + "(speech, TV, digital data) and of the transmission medium; sky-wave and space-wave propagation "
                + "(qualitative).\n"
                + "Anything not listed is outside the paper (e.g. Davisson–Germer experiment details, Fresnel diffraction).\n\n"
                + "THE WB BOARD'S FAVOURITE QUESTION TYPES (repeated in the HS papers; draw most questions from these, with "
                + "new numbers):\n"
                + "- Optics: derive the mirror formula, the refraction formula at a spherical surface, the lens-maker's "
                + "formula, the thin-lens formula, the prism formula μ = sin((A+δm)/2)/sin(A/2) with the i–δ graph; "
                + "μ = 1/sin C and conditions for TIR, optical fibre; power and focal length of lenses in contact, a lens "
                + "dipped in a liquid; displacement method f = (D²−x²)/4D and why D ≥ 4f; ray diagram and magnifying power "
                + "of a compound microscope / astronomical telescope (normal adjustment and least distance), advantages of "
                + "a reflecting telescope; why the sky is blue and the sun red at sunrise; defects of vision with "
                + "correction; Huygens' principle proof of the laws of reflection/refraction; YDSE fringe-width "
                + "derivation and numericals (shift of fringes, change of medium); conditions for sustained interference; "
                + "interference vs diffraction, width of central maximum; resolving power and how to increase it; "
                + "Brewster's law tan i_p = μ and that the reflected and refracted rays are perpendicular; uses of Polaroids.\n"
                + "- Dual nature: Einstein's equation and the laws of photoelectric emission; stopping potential vs "
                + "frequency graph (slope h/e, threshold frequency, work function); numericals on maximum kinetic energy "
                + "and threshold wavelength; de Broglie wavelength of an electron accelerated through V (λ = 12.27/√V Å); "
                + "comparing λ of particles with equal momentum or equal kinetic energy.\n"
                + "- Atoms & nuclei: observations of α-scattering and distance of closest approach; Bohr's postulates, "
                + "radius and energy of the nth orbit, spectral series of hydrogen, wavelength from Rydberg's formula; "
                + "continuous vs characteristic X-rays, cut-off wavelength λmin = hc/eV, Moseley's law √ν ∝ (Z − b); "
                + "R = R₀A^{1/3} and nuclear density independent of A; decay law N = N₀e^{−λt}, half-life T = 0.693/λ, mean "
                + "life; mass defect and binding-energy numericals, the BE/A curve and why fission and fusion release energy.\n"
                + "- Electronic devices: triode constants and μ = r_p × g_m; conductor/insulator/semiconductor by energy "
                + "bands; n-type vs p-type; depletion layer and barrier potential; half-wave and full-wave rectifier "
                + "(circuit, working, waveforms); Zener regulator circuit and working; LED, photodiode, solar cell; CE "
                + "characteristics, CE amplifier (gain, 180° phase reversal), transistor as a switch; truth tables, "
                + "NAND/NOR as universal gates, output of a given gate combination.\n"
                + "- Communication: block diagram of a communication system; need for modulation; AM vs FM; bandwidths; "
                + "sky wave vs space wave; range of a TV antenna d = √(2Rh).\n\n"
                + "BOARD STYLE: word questions the way the WB paper does (\"Derive…\", \"Show that…\", \"Draw a labelled ray "
                + "diagram…\", \"What do you mean by…?\", \"State… and explain…\"); a 5-mark question is usually split, e.g. "
                + "(a) derivation 3 + (b) numerical 2; numericals in SI units with clean values. ANSWERS, when asked, as a WB "
                + "examiner wants them: a labelled diagram or ray diagram where standard, the derivation step by step, "
                + "numericals as formula → substitution with units → final answer with unit.]";
    }
}
