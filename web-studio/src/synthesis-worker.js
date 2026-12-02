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
const wavHeaderBytes = 44;
const defaultSpeed = 0.95;
let engine;
let currentSpeed;

async function getEngine(speed, t) {
  // Match Android's Float representation of both the default and each job's rate.
  speed = Math.fround(speed);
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

function encodeWav(chunks, sampleCount, t) {
  const bytes = 2 * sampleCount;
  const wav = new ArrayBuffer(bytes + wavHeaderBytes);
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
  let offset = wavHeaderBytes;
  let audible = false;
  for (const samples of chunks) {
    for (const value of samples) {
      const sample = Number.isFinite(value) ? value : 0;
      audible ||= Math.abs(sample) > 0.001;
      view.setInt16(offset, Math.round(Math.max(-1, Math.min(1, sample)) * 32767), true);
      offset += 2;
    }
  }
  if (!audible) throw new Error(t('silent'));
  return wav;
}

async function synthesize(tts, job, requestId, t) {
  const stream = await tts.synthesizeStream(job.text, { voiceId: job.voiceId });
  const chunks = [];
  let sampleCount = 0;
  try {
    for await (const chunk of stream) {
      if (!chunk.samples.length) continue;
      if (chunk.sampleRateHz !== sampleRate) throw new Error(t('sampleRate'));
      sampleCount += chunk.samples.length;
      if (2 * sampleCount + wavHeaderBytes > maxWavBytes) throw new Error(t('largeSegment'));
      chunks.push(chunk.samples.slice());
      self.postMessage({ requestId, audioSeconds: sampleCount / sampleRate });
    }
  } finally {
    stream.close();
  }
  return encodeWav(chunks, sampleCount, t);
}

self.onmessage = async ({ data: { requestId, action, job, language } }) => {
  const t = key => translate(language, key);
  try {
    if (action === 'prepare') {
      if (!engine) await getEngine(defaultSpeed, t);
      self.postMessage({ requestId });
      return;
    }
    if (action !== 'synthesize' || !supportedVoices.has(job?.voiceId) || !job.text?.trim() ||
        !Number.isFinite(job.speed) || job.speed <= 0 || job.speed > 4) {
      throw new Error(t('invalidJob'));
    }
    const tts = await getEngine(job.speed, t);
    const wav = await synthesize(tts, job, requestId, t);
    self.postMessage({ requestId, wav }, [wav]);
  } catch (error) {
    self.postMessage({ requestId, error: error instanceof Error ? error.message : t('synthesisFailed') });
  }
};
