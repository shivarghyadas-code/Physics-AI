# Physics AI

A private physics **doubt solver** for an Android phone. Open it only when you can't understand a topic or a question:
type it, say it (🎤) or photograph it (📷), and a professional teacher explains it in the shortest, simplest way —
then shows the answer written the way the WBCHSE board wants it, so no mark is cut.

## How each answer looks
- **💡 The idea** — what the question is really testing and the one key idea that cracks it.
- **✍️ Board answer** (in a box) — exactly what to write in the exam: every mark-carrying step, formula → substitution
  with units → result, labelled diagrams, balanced equations first in chemistry, correct spellings. 🧠 lines are
  notes for understanding, not for the exam.
- **⚠️ Don't lose marks** — the board rule or trap for that question.
- For a topic doubt: **In simple words → Understand it → Board answer**.
- Buttons under the answer: 🤔 Still not clear (explained again in a different, simpler way), 🔍 More detail,
  ✂️ Shorter, ↻ Try again (stronger AI).

## Three AIs, used only when needed
Add any of the keys in ⚙ Settings: Claude (console.anthropic.com), ChatGPT (platform.openai.com), Gemini (free,
aistudio.google.com). In **Auto** the app judges how hard each question is and gives it to one AI with a model just
strong enough: easy doubts → free Gemini (or Claude Haiku), normal problems → Claude Sonnet (ChatGPT Sol), hard problems and
photo questions → the strongest models, Claude Opus (ChatGPT Astra) (all changeable). For medium and hard questions a second AI (free Gemini first) checks the answer like a strict
WBCHSE examiner; only if it finds a real mistake is the answer written again by the strongest model. If one AI fails, the
next one answers. A daily limit protects your paid credit.

**The AIs share the work to save credit.** When Claude or ChatGPT answers, free Gemini first reads the photo and
writes it out as text (the paid model never pays to look at the picture), the paid model only describes each diagram
in a few words (a ```draw block) and the cheapest AI — free Gemini, else Claude Haiku — draws it as SVG, and free
Gemini checks the answer. Diagrams are many output tokens, the most expensive kind on Opus, so this is the big saving.

There is nothing else in the app: no question papers, no answer-script checking, no PDF uploads.

## Private
Chats and photos stay only in the app on the phone. Only the question you send goes to the AI that answers it.

## Build
GitHub Actions builds the APK on every push to `main`. Add the repository secret `KEYSTORE_PASS` (any long password).
The first build makes a signing key, locks it with that password and saves it as `signing/release.jks.enc`,
so every later update installs over the old app.

Plain Android (Java) with no libraries. The screen is a local web page (`app/src/main/assets`) using bundled
KaTeX, marked and DOMPurify (MIT/Apache licences, see `assets/lib`).
