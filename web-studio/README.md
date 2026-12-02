# Noetone Studio

Studio is the web interface served by Noetone on Android. Connect the phone and computer to the same trusted Wi-Fi network or hotspot. On the phone, open **+ → Studio · Web server → Start web server**. Open the displayed address in your computer’s browser and enter the pairing code.

Import text, a JSON package, or an audio file. Text imports appear on the phone in **Podcast** while they wait for audio. Select an episode and choose **Generate in this browser** to run Kokoro on the computer’s CPU. Studio shows elapsed time and the duration of audio produced in the current segment. Finished segments are saved to the phone. If Kokoro emits no audio for five minutes, Studio stops the worker and returns the unfinished segment to the queue.

The browser worker uses MediaPipe Tasks Audio 1.2.3 and WebAssembly. It loads the runtime and the 295 MB Kokoro model over the local network from the phone. Sara and Nicola speak Italian, and Heart and Adam speak American English. Studio’s interface language is independent of the episode language. [MediaPipe text-to-speech documentation](https://developers.google.com/edge/mediapipe/solutions/audio/text_to_speech/index)

Browser synthesis requires WebAssembly SIMD and JavaScript Promise Integration (JSPI). A current version of desktop Chrome supports these features. Import remains available when the browser lacks JSPI. In that case, open the episode on the phone and tap **Generate audio**. [Chrome JSPI support](https://developer.chrome.com/release-notes/137#javascript_promise_integration)

## Build

Use Node.js 22 and npm. From this directory, run `npm ci` and `npm run build`. Copy the contents of `dist/` into a `studio/` subdirectory of the `studioAssetsDir` passed to Gradle. The Android server serves the installed or bundled Kokoro model at `/assets/kokoro_int8_fp16.litertlm`. [Android build instructions](../README.md#build-from-source)

MediaPipe Tasks Audio is distributed under the Apache 2.0 license.

## Browser smoke test

With Chromium installed, run the tests from this directory after building Studio. They serve the dashboard over HTTP on a non-loopback address and simulate the phone’s responses. The Italian and English runs verify pairing, import, and distinct WAV uploads for the two voices. The compatibility test verifies that importing still works without JSPI and that the browser leaves the generation queue untouched.

```sh
npm run smoke -- /path/to/kokoro_int8_fp16.litertlm
STUDIO_SMOKE_LANGUAGE=en npm run smoke -- /path/to/kokoro_int8_fp16.litertlm
STUDIO_SMOKE_DISABLE_JSPI=1 npm run smoke -- /path/to/kokoro_int8_fp16.litertlm
STUDIO_SMOKE_STALL=1 npm run smoke
```

Set `CHROMIUM` to use a different Chromium executable or `STUDIO_SMOKE_HOST` to select the local test address.
