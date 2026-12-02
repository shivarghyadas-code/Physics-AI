# Physics AI

A private physics teacher for an Android phone (made for an Oppo F31 Pro). It covers WBCHSE Class 11–12 physics and JEE Main, answers with Anthropic's Claude (your own API key) or Google's free Gemini, and works without an account or login.

## What it does
- **Ask**: type, speak (🎤) or photograph (📷) any physics question. Numericals come back as *Given → To find → Formula → Solution → Answer → Check*, with units at every step.
- **Board answer**: pick 1–5 marks and get the answer an examiner wants, with key words in bold and a list of where each mark comes from.
- **Quiz me**: pick a chapter. It asks one question at a time, marks your answer, explains mistakes and keeps score.
- **Check my work**: photograph your own handwritten solution. It marks each step ✓/✗, gives the marks you'd get and shows the correct solution.
- Proper formulas (KaTeX) and labelled diagrams (ray diagrams, circuits, graphs) drawn in the answer.
- **বাংলা** answers (formulas and terms stay in English), **WBCHSE Board** or **JEE Main** level, light/dark mode, three text sizes.
- Share a question to the app from WhatsApp, Gallery or a PDF, or select text anywhere and pick **Physics AI**.

## Private
- Chats and photos are stored only inside the app on the phone. *Delete all chats* in Settings wipes them.
- The only thing sent anywhere is the question you ask, to the AI you chose (Claude or Gemini), to get the answer.
- The app needs only the internet permission. Camera, gallery and voice typing are done by the phone's own apps.

## One-time setup
1. Install `Physics-AI.apk` from the **download** branch or the latest Release.
2. Open the app → Settings → **Get a free key**, sign in with Google, **Create API key**, copy it.
3. Back in the app: **Paste** → **Test key** → **Save**. (The same key as your other apps works.)

**To use Claude instead:** make a key at console.anthropic.com → API keys (the API needs prepaid credit, separate from a
Claude.ai subscription). In Settings pick **Claude**, paste the key, **Test key**, **Save**, and choose a model:
Haiku (cheapest), Sonnet (best value, default) or Opus (strongest).

**Both at once:** save both keys and the app switches to **Both**. The AI you pick as first answers; if it can't
(no credit, free limit used up, server busy) the other one answers automatically. Each answer is labelled with the AI
that wrote it and has an **Ask Gemini too / Ask Claude too** button for a second opinion.

## Build
GitHub Actions builds the APK on every push to `main`. Add the repository secret `KEYSTORE_PASS` (any long password).
The first build makes a signing key, locks it with that password and saves it as `signing/release.jks.enc`,
so every later update installs over the old app.

Plain Android (Java) with no libraries. The screen is a local web page (`app/src/main/assets`) using bundled
KaTeX, marked and DOMPurify (MIT/Apache licences, see `assets/lib`).
