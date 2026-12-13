'use strict';
/** How hard a question is, from the question itself: the same rules as the phone app. */
const EASY = 1, MEDIUM = 2, HARD = 3;

/** Real problems: something has to be worked out, not just explained (subject-specific). */
const WORK = new RegExp("calculate|find|derive|deriv|prove|show that|velocity|acceleration|force|momentum|energy|work done|power|current|voltage|resistance|capacit|inductor|field|potential|flux|wavelength|frequency|lens|mirror|refract|interference|diffraction|nucle|photoelectric|circuit|numerical|=|\\b[0-9.]+\\s*(m|s|kg|n|j|v|a|w|hz|ev|ω|ohm|cm|mm|nm|μf|°c|k)\\b", 'gi');
/** Questions that only ask for an explanation, a definition or a chat reply. */
const LIGHT = /^\s*(hi|hello|hey|thanks|thank you|ok|okay|got it|yes|no|what is|what are|what's|define|definition|meaning of|explain|why|how does|how do|difference between|tell me about|who|when|give me an? (idea|overview)|summar|list|name|state)\b/i;

function level(text, images) {
  const t = String(text || '').trim();
  if (images > 0 && t.length < 200 && !LIGHT.test(t)) return HARD;   // a question from a photo
  let score = 0;
  if (t.length > 120) score++;
  if (t.length > 350) score++;
  WORK.lastIndex = 0;
  let hits = 0;
  while (hits < 2 && WORK.exec(t)) hits++;
  score += hits;
  if ((t.match(/[0-9]/g) || []).length >= 3) score++;
  if (LIGHT.test(t)) score -= 2;
  if (t.length < 25) score -= 2;
  return score >= 3 ? HARD : score >= 1 ? MEDIUM : EASY;
}

module.exports = { EASY, MEDIUM, HARD, level };
