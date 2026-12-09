# SiriDroid

A Siri-style voice assistant for Android: optional wake word, on-device speech
recognition and speech output, and optional OpenAI-compatible AI backends
(Ollama, OpenAI, Grok/xAI, Pollinations, Groq, or Gemini cloud).

Everything audio runs on-device with **VOSK** (speech recognition) and the built-in
Android **TextToSpeech** engine. No data leaves the phone unless you enable an AI
provider.

## Features

- **Wake word** — "Hey Siri" (configurable). On by default: detection runs
  continuously and uses a VOSK grammar restricted to the wake phrase. Turn it
  off in Settings and the microphone opens only for an explicit Talk button or
  side-button press, then is released as soon as that capture ends. The
  setting applies immediately, including while the assistant is already running.
- **Side button (assistant)** — set SiriDroid as the default **digital
  assistant** (Android 11+, via **Settings → Side button (assistant)**).
  Then holding the power button (or the assistant gesture) starts it
  listening immediately — no wake word needed.
- **Messages & calls** — "text John see you at 8", "send a message to Mom
  saying I'll be late", "whatsapp John hello", "call John" (opens dialer).
  SMS is sent directly when the SMS permission is granted, otherwise the
  message composer opens prefilled.
- **Time-based** — "set alarm for 7:30 am", "wake me up at 7", "set a timer
  for 10 minutes", "remind me to buy milk at 5 pm".
- **Media & content** — "play despacito" (Spotify), "pause music", "next
  track", "navigate to the airport", "search the web for …".
- **Math & units** — "what is 5 plus 3 times 2" (safe on-device calculator),
  "convert 5 miles to kilometers", "convert 100 fahrenheit to celsius".
- **Device controls** — flashlight, volume up/down, mute, Wi-Fi on/off,
  Bluetooth/airplane-mode settings, "open \<app\>".
- **Info** — time, date, day, and "what's John's phone number" (contacts).
- **TalkBack accessible** — screen headings, live regions that announce the
  assistant state and new replies, and switch rows exposed as single
  toggleable controls.
- **Optional AI providers** (all OpenAI-chat-compatible). Nothing is sent until
  you pick a provider and speak a request that is not handled on-device.
  Cleartext `http://` is accepted only for a local host (LAN IP, `localhost`,
  or a `.local` name) so a local Ollama server works. Internet providers must
  be `https://`.
  - **Ollama** — point it at your server (`http://<lan-host>:11434/v1`, no key).
  - **OpenAI** — `https://api.openai.com/v1` + API key.
  - **Grok (xAI)** — `https://api.x.ai/v1` + xAI API key.
  - **Pollinations** — free, no key (`https://text.pollinations.ai/openai`);
    their anonymous tier has been unreliable (HTTP 402), so treat it as a
    bonus, not a primary provider.
  - **Groq (free tier)** — fast, no credit card; free key from
    `console.groq.com` (`https://api.groq.com/openai/v1`, default model
    `openai/gpt-oss-20b`). ~14,400 requests/day, much looser than Gemini's free
    tier.
  - **Gemini (cloud)** — stable, free tier; key from Google AI Studio
    (`https://generativelanguage.googleapis.com/v1beta/openai`, default model
    `gemini-2.5-flash`).
- **Authentic iOS assistant sounds** — the listening/thinking/end chimes from
  the iOS `AssistantServices.framework`, extracted and converted to WAV
  (`app/src/main/res/raw/`).

> ⚠️ Those sound files are Apple's intellectual property, included for
> personal/experimental use. Before any commercial redistribution, replace
> them with your own sounds.

## Release signing

The public release APK is signed with a keystore kept **out of the repo**
(`release-keystore.properties` + keystore are git-ignored). Rebuilding a signed
release locally:

```bash
JAVA_HOME="/c/Program Files/Android/Android Studio/jbr" ./gradlew :app:assembleRelease
"$LOCALAPPDATA/Android/Sdk/build-tools/35.0.0/apksigner" sign \
  --ks siri-droid-release.keystore --ks-key-alias siri-droid \
  --ks-pass pass:$(grep storePassword release-keystore.properties | cut -d= -f2) \
  --out app-release.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

## Building

Requires the Android SDK (platform 35) and a JDK 17+ (Android Studio's bundled
JBR works).

```bash
# Windows (Git Bash / PowerShell):
./gradlew.bat :app:assembleDebug

# The APK lands in:
#   app/build/outputs/apk/debug/app-debug.apk
```

Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

A minified release APK is also built by GitHub Actions on pushes to `master`,
`main`, and `cursor/**` branches (workflow: `.github/workflows/release-apk.yml`).
The workflow signs it with a throwaway keystore created in the runner and
uploads `siridroid-release` as a workflow artifact. Download it from the
Actions run for that commit. That keystore is not committed.

To build the same minified APK locally, create `release-keystore.properties`
(gitignored) and run `./gradlew :app:assembleRelease`:

```
storeFile=/absolute/path/to/sideload.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

## First run

1. Open the app, grant the requested permissions: **microphone**, **SMS**
   (direct message sending), **contacts** (finding "John" / "Mom"), and
   notifications.
2. Tap **Start assistant** — the app will download the VOSK English model
   (~40 MB, one time, from `https://alphacephei.com`, stored on-device), then
   begin listening for the wake word. With the wake word switched off it stays
   idle instead, and the microphone stays closed until you tap **Talk** or use
   the side button.
3. Say **"Hey Siri …"** followed by a request. A progress orb shows the
   assistant's state, and the conversation is logged on screen.

Optional, for hands-free activation: **Settings → Side button (assistant) →
Set as assistant**. This makes SiriDroid the system's digital assistant, so a
long-press of the power button (or the assistant gesture) launches it and
starts listening right away. You can change it back to Google any time in
**Settings → Apps → Default apps → Digital assistant app**.

> The model can also be downloaded in advance from **Settings → On-device speech
> model**, which shows progress.

## Configuration

**Settings → AI provider** selects the backend; base URL / API key / model are
editable per provider. With **Off**, only on-device commands work. Provider
defaults:

| Provider     | Base URL                            | Default model |
| ------------ | ----------------------------------- | ------------- |
| Ollama       | `http://192.168.1.100:11434/v1`     | `llama3.2`    |
| OpenAI       | `https://api.openai.com/v1`         | `gpt-4o-mini` |
| Grok (xAI)   | `https://api.x.ai/v1`               | `grok-4.5`    |
| Pollinations | `https://text.pollinations.ai/openai` | `openai`    |
| Groq (free)  | `https://api.groq.com/openai/v1`         | `openai/gpt-oss-20b` |
| Gemini (cloud) | `https://generativelanguage.googleapis.com/v1beta/openai` | `gemini-2.5-flash` |

Other settings: wake word on/off, wake phrase (comma-separated alternatives
supported), listening sounds on/off.

## How it works

- `service/AssistantService.kt` — foreground service owning the whole loop:
  model → mic → wake-word spotting → capture → command/AI → TTS.
- `speech/VoskEngine.kt` — VOSK recognizer in two modes (wake grammar vs. full
  vocabulary); `speech/TtsEngine.kt` — Android TextToSpeech.
- `ai/` — provider interface and OpenAI-compatible client (Ollama included).
- `commands/CommandEngine.kt` — on-device commands.
- `ui/` — Compose screens (orb + conversation, settings).