<img src="docs/assets/noetone-logo.png" alt="Noetone app icon" width="96" />

# Noetone

**Personal radio and podcasts for Android** · Kotlin · Local-first · `0.1.6-dev`

## Why I built Noetone

I use ChatGPT, Claude, and other AI agents to research topics and develop ideas. The useful material often ends up scattered across long conversations and documents. I wanted to turn those results into something I could listen to on my phone, pick up later, and keep offline. I also wanted to generate the audio without a recurring text-to-speech bill.

Noetone turns scripts, structured episodes, and existing audio into a personal listening library. It can narrate text with Kokoro on Android or use the computer’s CPU through a web page served by the phone. The phone keeps the episodes, audio, generation queue, and listening position.

## Two ways to listen

- **Podcast** plays an episode in chapter order with one narrator. Search the library, resume where you left off, or start listening as soon as the first segment is ready. Text imports appear in the library while their audio is queued.
- **Radio** builds a continuous program from chapters marked for Radio that are ready to play. A separate host voice introduces or connects chapters when those transitions are available. Radio reuses the narration already generated for Podcast and keeps a separate listening position.

Both modes play offline and support background playback, speed controls, and a sleep timer.

## Get started

1. Install a debug APK on Android 10 or newer. The [build instructions](#build-from-source) cover both a standard APK and an offline APK with Kokoro and Studio bundled.
2. Follow the introduction, or tap **Skip**. The app remembers your choice. Reopen it from **Menu → Getting started**.
3. Tap **+ → Import content**. Paste a script, select a text, JSON, or audio file, or tap **Load a sample episode**. For a structured episode, use **Copy prompt and schema** to give your authoring tool the import format. [Italian sample](protocol/examples/italiano.json) · [English sample](protocol/examples/english.json)
4. Open the episode in **Podcast** and tap **Generate audio**. With the standard APK, prepare Kokoro once under **Audio settings** by downloading or importing the model. The offline APK prepares Kokoro from its bundled copy. [Pinned Kokoro model bundle](https://huggingface.co/litert-community/Kokoro-82M/blob/bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_fp16.litertlm)

**Menu → Language** lets you set the interface language and the default Kokoro speech language independently. You can also choose a speech language for each text import. JSON packages specify `it` or `en` in `language`. Kokoro uses Sara and Nicola for Italian and Heart and Adam for American English. [MediaPipe voice documentation](https://developers.google.com/edge/mediapipe/solutions/audio/text_to_speech/index#supported-languages-and-voices)

## Generate audio on a computer or with OpenRouter

### Studio on your local network

Connect your phone and computer to the same Wi-Fi network or hotspot. On the phone, tap **+ → Studio · Web server → Start web server**. Open the displayed address on your computer and enter the pairing code. You can import files and run Kokoro in a compatible desktop browser. Studio transfers the model and saves each finished segment over the local network.

The phone’s Studio screen shows recent episodes, including those still waiting for audio. **Open Podcasts** takes you to the full library. Browser synthesis needs WebAssembly with JSPI, which is available in current Chrome. If the browser can only import, open the episode in **Podcast** on the phone and tap **Generate audio**. [Studio build and browser requirements](web-studio/README.md) · [Chrome JSPI support](https://developer.chrome.com/release-notes/137#javascript_promise_integration)

### Optional OpenRouter speech generation

Open **Menu → OpenRouter**, enter your API key, then select a speech model and voices. In an episode, **Generate with OpenRouter** asks you to confirm before sending the queued text to the provider. OpenRouter requires Internet access and may use your account credit. Kokoro remains the default and generates speech offline with no API charges.

Model choices show the published rate and billing unit. For a model with multiple providers, each row shows the rate for that provider when OpenRouter publishes it. A rejected speech request identifies the configured model and provider and shows a localized hint.

Noetone sends one complete segment per speech request. For longer cloud narration, combine consecutive paragraphs with the same voice in a single JSON `segments[].text` field within the selected provider’s request limit. That text becomes one audio item with one playback position. [OpenRouter speech API](https://openrouter.ai/docs/api/api-reference/tts/create-speech)

## Build from source

Use JDK 17 and Android SDK 35. The standard build produces `app/build/outputs/apk/debug/app-debug.apk` and can prepare Kokoro from **Audio settings** after installation.

```sh
./gradlew :app:assembleDebug
```

To build the offline APK with Studio, use Node.js 22, npm, and the [pinned 295 MB Kokoro bundle](https://huggingface.co/litert-community/Kokoro-82M/blob/bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_fp16.litertlm). The `studioAssetsDir` argument packages the web dashboard, and `kokoroAssetsDir` packages the model in the debug APK.

```sh
npm ci --prefix web-studio
npm run build --prefix web-studio

studio_assets=$(mktemp -d)
kokoro_assets=$(mktemp -d)
mkdir -p "$studio_assets/studio" "$kokoro_assets/kokoro"
cp -R web-studio/dist/. "$studio_assets/studio/"
cp /path/to/kokoro_int8_fp16.litertlm "$kokoro_assets/kokoro/"

./gradlew :app:assembleDebug \
  -PstudioAssetsDir="$studio_assets" \
  -PkokoroAssetsDir="$kokoro_assets"
cp app/build/outputs/apk/debug/app-debug.apk Noetone.apk
```

Run the Android instrumentation tests with `./gradlew :app:connectedDebugAndroidTest`. The development build has been tested on an Android 15 emulator for offline synthesis, Radio playback, and Studio import and synthesis from Chromium. Physical-device performance and a four-hour episode remain on the [test roadmap](docs/roadmap.md).

## Project documentation

| Document | What it covers |
| --- | --- |
| [Product and listening experience](docs/prodotto.md) | Scope, playback modes, and Radio programming |
| [Architecture and services](docs/architettura.md) | Data ownership, background services, and job recovery |
| [Speech engines and model distribution](docs/motori-vocali.md) | Android, browser, and OpenRouter speech generation |
| [Content and local API contracts](docs/contratti.md) | JSON imports, incremental revisions, and the Studio API |
| [Roadmap and validation](docs/roadmap.md) | Implementation stages and acceptance checks |
