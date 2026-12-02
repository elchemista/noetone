import { FilesetResolver, TextToSpeech } from '@mediapipe/tasks-audio';
import { translate, voiceNames } from './locale.js';

// Keep the runtime and its SDK metrics within the Android Studio origin.
const fetchAsset = self.fetch.bind(self);
self.fetch = (input, options) => {
  const url = new URL(input instanceof Request ? input.url : input, self.location.href);
  if (url.origin !== self.location.origin) {
    return Promise.reject(new TypeError('Studio can only load resources from the phone.'));
  }
  return fetchAsset(input, { ...options, redirect: 'error' });
};

const sampleRate = 24_000;
const supportedVoices = new Set(Object.keys(voiceNames));
const maxWavBytes = 32 * 1024 * 1024;
let engine;
let currentSpeed;

async function getEngine(speed, t) {
  if (engine && currentSpeed === speed) return engine;
  // The shipped MediaPipe WASM requires JSPI even with its CPU delegate.
  if (typeof WebAssembly !== 'object' || typeof WebAssembly.Suspending !== 'function' ||
      typeof WebAssembly.promising !== 'function') {
    throw new Error(t('unsupportedBrowser'));
  }
  engine?.close();
  engine = undefined;
  const wasm = await FilesetResolver.forAudioTasks('/assets/wasm');
  engine = await TextToSpeech.createFromOptions(wasm, {
    baseOptions: { modelAssetPath: '/assets/kokoro_int8_fp16.litertlm', delegate: 'CPU' },
    defaultVoiceId: 'if_sara',
    speakingRate: speed,
  });
  const voices = (await engine.listVoices()).map(voice => voice.voiceId);
  if (![...supportedVoices].every(voice => voices.includes(voice))) {
    engine.close();
    engine = undefined;
    throw new Error(t('missingVoices'));
  }
  currentSpeed = speed;
  return engine;
}

function encodeWav(samples, t) {
  if (!samples.length || !samples.some(sample => Number.isFinite(sample) && Math.abs(sample) > 0.001)) {
    throw new Error(t('silent'));
  }
  const bytes = 2 * samples.length;
  if (bytes + 44 > maxWavBytes) throw new Error(t('largeSegment'));
  const wav = new ArrayBuffer(bytes + 44);
  const view = new DataView(wav);
  const labels = [[0, 'RIFF'], [8, 'WAVE'], [12, 'fmt '], [36, 'data']];
  for (const [offset, label] of labels) {
    for (let i = 0; i < label.length; i++) view.setUint8(offset + i, label.charCodeAt(i));
  }
  view.setUint32(4, bytes + 36, true);
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  view.setUint32(40, bytes, true);
  for (let i = 0; i < samples.length; i++) {
    const sample = Number.isFinite(samples[i]) ? samples[i] : 0;
    view.setInt16(44 + 2 * i, Math.round(Math.max(-1, Math.min(1, sample)) * 32767), true);
  }
  return wav;
}

self.onmessage = async ({ data: { requestId, action, job, language } }) => {
  const t = key => translate(language, key);
  try {
    if (action === 'prepare') {
      if (!engine) await getEngine(0.95, t);
      self.postMessage({ requestId });
      return;
    }
    if (action !== 'synthesize' || !supportedVoices.has(job?.voiceId) || !job.text?.trim() ||
        !Number.isFinite(job.speed) || job.speed <= 0 || job.speed > 4) {
      throw new Error(t('invalidJob'));
    }
    const tts = await getEngine(job.speed, t);
    const result = await tts.synthesize(job.text, { voiceId: job.voiceId });
    if (result.sampleRateHz !== sampleRate) throw new Error(t('sampleRate'));
    const wav = encodeWav(result.samples, t);
    self.postMessage({ requestId, wav }, [wav]);
  } catch (error) {
    self.postMessage({ requestId, error: error instanceof Error ? error.message : t('synthesisFailed') });
  }
};
