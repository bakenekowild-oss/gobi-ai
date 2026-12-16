# Gobi AI

Guruvu garu kosam personal AI chat app. Dark chat UI, Telugu Roman lo matladuthundi, voice input + voice reply undi, memory phone lone save avuthundi.

**Nijam mundu:** Idhi exact Muse copy kaadhu. Muse brain server lo untundi, phone ki copy kaadhu. Ee app brain **Groq** (free tier). Style/persona Gobi laga set chesanu, kaani intelligence Groq model dhi.

## Em undi

- Muse laga dark chat UI, message bubbles, typing indicator
- Brain: Groq `openai/gpt-oss-120b` (pedda/smart model), quota/rate-limit aithe automatic ga `openai/gpt-oss-20b` fallback
- Persona: Gobi, blunt/direct, user ni "Guruvu garu" + formal "meeru" tho address chesthundi
- Memory: Settings lo user facts/preferences save cheyyachu; chat lo `gurthu pettuko: ...` ani cheppina kuda save avuthundi. Memory prathi request ki prompt lo velthundi
- Chat history phone lone save avuthundi (last 100 messages)
- Voice input: mic tap chesi Telugu/English lo cheppachu
- Voice reply: "Voice reply" switch ON cheste answer chadivi vinipisthundi
- API key code lo hardcode cheyyaledhu — Settings lo paste cheste phone lone (SharedPreferences) save avuthundi

## Setup (okkasari)

1. **Free Groq key teesukondi:** https://console.groq.com ki velli sign up cheyyandi (Google login saripothundi, card avasaram ledhu). Left menu lo **API Keys → Create API Key**. Key copy cheyyandi.
2. **APK install cheyyandi:** GitHub repo lo Actions tab → latest "Build Gobi AI APK" run → Artifacts lo `gobi-ai-debug-apk` download chesi, zip open chesi `app-debug.apk` install cheyyandi. Phone "unknown app" warning vaste allow cheyyandi.
3. **Key paste cheyyandi:** App open chesi paina ⚙ (Settings) tap chesi, Groq API key paste chesi **Save** cheyyandi.
4. Chat start cheyyandi. Mic kosam first time permission aduguthundi, allow cheyyandi.

Key evariki pampodhu, screenshot lo chupinchadhu. Key leak aithe console.groq.com lo delete chesi kothadhi create cheyyandi.

## GitHub ki push cheste APK ela vasthundi

Ee folder ni kotha GitHub repo ki push cheyyandi. `.github/workflows/build.yml` automatic ga debug APK build chesi artifact ga peduthundi. Manual ga kavalante Actions tab lo **Run workflow** tap cheyyandi.

## Limits (honest ga)

- Groq free tier ki rate limits unnayi (rojuki requests limit). Limit ayipothe konchem wait cheyyali; app fallback model try chesthundi kaani rendu limit aithe error vasthundi.
- Internet lekapothe reply raadhu — brain cloud lo undi, phone lo kaadhu.
- Ee app ki internet browsing, files chadavadam, phone control levu. Chat + voice + memory mathrame.
- Voice recognition / TTS quality phone Google services meeda depend avuthundi. Telugu voice phone lo lekapothe English voice tho chaduvuthundi.
- Memory simple text notes mathrame; Muse laga automatic deep memory kaadhu.

## Tech

- Single-module Kotlin app, package `com.gobi.ai`
- Framework Views (ScrollView + bubbles), Compose ledhu, dependency hell ledhu
- Groq API: `https://api.groq.com/openai/v1/chat/completions`
- Data motham phone lone: API key, memory, chat history (SharedPreferences)
