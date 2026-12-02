import './studio.css';
import { translate, voiceNames } from './locale.js';

const $ = id => document.getElementById(id);
const pairForm = $('pair-form');
const importForm = $('import-form');
const generateForm = $('generate-form');
const generationDetails = $('generation-details');
const workerStallMs = 5 * 60_000;
const messages = { pair: $('pair-message'), import: $('import-message'), generation: $('generation-message') };
let language = navigator.language.toLowerCase().startsWith('en') ? 'en' : 'it';
try {
  const savedLanguage = localStorage.getItem('studio-language');
  if (savedLanguage === 'it' || savedLanguage === 'en') language = savedLanguage;
} catch {
  // The selector still works for the current page if browser storage is disabled.
}
const t = (key, ...args) => translate(language, key, ...args);
let token;
let episodes = [];
let pendingRevision;
let generation;
let worker;
let requestId = 0;
const isAudioFile = file => file.type.startsWith('audio/') || /\.(wav|m4a|mp3|ogg|opus|aac|flac)$/i.test(file.name);

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function show(channel, message = '', error = false) {
  const node = messages[channel];
  node.textContent = message;
  node.classList.toggle('error', error);
}

function setConnection(nextToken) {
  token = nextToken;
  $('pairing').hidden = Boolean(token);
  $('workspace').hidden = !token;
  renderConnection();
  $('connection').classList.toggle('ready', Boolean(token));
  if (!token) {
    generation?.abort();
    releaseWorker();
  }
}

function renderConnection() {
  $('connection').textContent = t(token ? 'connected' : 'waiting');
}

function renderLanguage() {
  document.documentElement.lang = language;
  $('ui-language').value = language;
  document.querySelectorAll('[data-i18n]').forEach(node => { node.textContent = t(node.dataset.i18n); });
  document.querySelectorAll('[data-i18n-placeholder]').forEach(node => {
    node.placeholder = t(node.dataset.i18nPlaceholder);
  });
  renderConnection();
  updateSelection();
}

$('ui-language').addEventListener('change', () => {
  language = $('ui-language').value;
  try { localStorage.setItem('studio-language', language); } catch { }
  renderLanguage();
});

async function api(path, { method = 'GET', json, body, headers = {}, signal } = {}) {
  headers = { ...headers, 'X-Studio-Language': language };
  if (token) headers = { ...headers, Authorization: `Bearer ${token}` };
  if (json !== undefined) {
    headers = { ...headers, 'Content-Type': 'application/json' };
    body = JSON.stringify(json);
  }
  const response = await fetch(`/api/v1${path}`, { method, headers, body, signal, cache: 'no-store' });
  if (response.status === 204) return null;
  const result = await response.json().catch(() => null);
  if (!response.ok) {
    if (response.status === 401 && path !== '/pair') {
      setConnection(undefined);
      show('pair', t('expired'), true);
    }
    throw new ApiError(response.status, result?.message || result?.error || t('requestFailed', response.status));
  }
  return result;
}

function updateSelection() {
  const selected = episodes.find(episode => episode.id === $('episode').value);
  $('episode-progress').textContent = selected
    ? t('episodeProgress', selected)
    : t('importFirst');
  $('generate').disabled = Boolean(generation) || !selected || !(selected.queued > 0);
  $('retry').hidden = !selected?.failed;
  $('retry').disabled = Boolean(generation);
  $('stop').disabled = !generation;
  $('episode').disabled = Boolean(generation) || !episodes.length;
}

async function refreshEpisodes(preferredId = $('episode').value) {
  const result = await api('/episodes');
  episodes = result?.episodes || [];
  const options = episodes.map(episode => new Option(episode.title, episode.id));
  $('episode').replaceChildren(...options);
  if (episodes.some(episode => episode.id === preferredId)) $('episode').value = preferredId;
  updateSelection();
}

pairForm.addEventListener('submit', async event => {
  event.preventDefault();
  const button = pairForm.querySelector('button');
  button.disabled = true;
  try {
    const result = await api('/pair', { method: 'POST', json: { code: $('code').value.trim() } });
    if (!result?.token) throw new Error(t('noSession'));
    setConnection(result.token);
    $('code').value = '';
    show('pair');
    await refreshEpisodes();
  } catch (error) {
    show(token ? 'generation' : 'pair', error.message, true);
  } finally {
    button.disabled = false;
  }
});

function updateFormat() {
  const format = $('format').value;
  $('plain-title').hidden = format === 'json';
  $('plain-radio').hidden = format !== 'text';
  $('plain-language').hidden = format !== 'text';
  $('text-content').hidden = format === 'audio';
  $('text').required = format !== 'audio';
}

$('format').addEventListener('change', updateFormat);
$('file').addEventListener('change', async () => {
  const file = $('file').files[0];
  if (!file) return;
  try {
    const audio = isAudioFile(file);
    if (!audio && file.size > 8 * 1024 * 1024) throw new Error(t('textTooLarge'));
    $('text').value = audio ? '' : await file.text();
    $('format').value = audio ? 'audio' : /\.json$/i.test(file.name) ? 'json' : 'text';
    $('title').value = file.name.replace(/\.[^.]+$/, '').slice(0, 160);
    clearRevision();
    show('import');
    updateFormat();
  } catch (error) {
    show('import', error.message, true);
  }
});

function clearRevision() {
  pendingRevision = undefined;
  $('replace').hidden = true;
}

async function sendImport(payload) {
  const button = importForm.querySelector('button[type="submit"]');
  button.disabled = true;
  $('replace').disabled = true;
  try {
    const result = payload.format === 'audio'
      ? await uploadAudio($('file').files[0], payload.title)
      : await api('/import', { method: 'POST', json: payload });
    clearRevision();
    const speechLanguage = $('speech-language').value;
    importForm.reset();
    $('speech-language').value = speechLanguage;
    updateFormat();
    show('import', t(payload.format === 'audio' ? 'audioImported' : 'textImported'));
    await refreshEpisodes(result?.episodeId).catch(() => show('generation', t('refreshAfterImportFailed'), true));
  } catch (error) {
    show('import', error.message, true);
    if (error.status === 409 && payload.format === 'json' && !payload.replaceConflicts) {
      pendingRevision = payload;
      $('replace').hidden = false;
    }
  } finally {
    button.disabled = false;
    $('replace').disabled = false;
  }
}

async function uploadAudio(file, title) {
  if (!file || !isAudioFile(file)) throw new Error(t('chooseAudio'));
  if (file.size > 1024 * 1024 * 1024) throw new Error(t('audioTooLarge'));
  const query = new URLSearchParams({ title, name: file.name });
  return api(`/audio/import?${query}`, {
    method: 'POST', body: file,
    headers: { 'Content-Type': file.type.startsWith('audio/') ? file.type : 'application/octet-stream' },
  });
}

importForm.addEventListener('input', clearRevision);
importForm.addEventListener('submit', event => {
  event.preventDefault();
  clearRevision();
  sendImport({
    format: $('format').value,
    title: $('title').value,
    text: $('text').value,
    language: $('speech-language').value,
    radioEligible: $('radio-eligible').checked,
  });
});
$('replace').addEventListener('click', () => {
  if (pendingRevision) sendImport({ ...pendingRevision, replaceConflicts: true });
});

function releaseWorker() {
  worker?.terminate();
  worker = undefined;
}

function requestWorker(action, signal, job, onProgress) {
  signal.throwIfAborted();
  if (typeof Worker !== 'function') throw new Error(t('unsupportedBrowser'));
  worker ??= new Worker(new URL('./synthesis-worker.js', import.meta.url));
  const target = worker;
  const id = ++requestId;
  return new Promise((resolve, reject) => {
    let timeout;
    function cleanup() {
      clearTimeout(timeout);
      target.removeEventListener('message', onMessage);
      target.removeEventListener('error', onError);
      signal.removeEventListener('abort', onAbort);
    }
    function scheduleTimeout() {
      clearTimeout(timeout);
      timeout = setTimeout(() => {
        cleanup();
        releaseWorker();
        reject(new DOMException(t(action === 'prepare' ? 'engineTimeout' : 'synthesisTimeout'), 'TimeoutError'));
      }, workerStallMs);
    }
    function onMessage({ data }) {
      if (data.requestId !== id) return;
      if (typeof data.audioSeconds === 'number') {
        scheduleTimeout();
        onProgress?.(data.audioSeconds);
        return;
      }
      cleanup();
      if (data.error) reject(new Error(data.error));
      else resolve(data.wav);
    }
    function onError(event) {
      cleanup();
      releaseWorker();
      reject(new Error(event.message || t('workerFailed')));
    }
    function onAbort() {
      cleanup();
      releaseWorker();
      reject(signal.reason);
    }
    target.addEventListener('message', onMessage);
    target.addEventListener('error', onError);
    signal.addEventListener('abort', onAbort, { once: true });
    scheduleTimeout();
    target.postMessage({ requestId: id, action, job, language });
  });
}

async function sendAudio(job, controller, onProgress) {
  const path = `/jobs/${encodeURIComponent(job.id)}`;
  const signal = controller.signal;
  let renewing = false;
  const heartbeat = setInterval(async () => {
    if (renewing) return;
    renewing = true;
    try {
      await api(`${path}/heartbeat`, { method: 'POST', json: { attempt: job.attempt }, signal });
    } catch (error) {
      controller.abort(error);
    } finally {
      renewing = false;
    }
  }, 15_000);
  try {
    const audio = await requestWorker('synthesize', signal, job, onProgress);
    show('generation', t('uploading'));
    await api(`${path}/audio`, {
      method: 'PUT', body: audio, signal,
      headers: { 'X-Job-Attempt': job.attempt, 'Content-Type': 'audio/wav' },
    });
  } catch (error) {
    await api(`${path}/fail`, {
      method: 'POST',
      signal: AbortSignal.timeout(10_000),
      json: { attempt: job.attempt, retry: signal.aborted || error instanceof TypeError || error.name === 'TimeoutError',
        message: t('jobFailed') },
    }).catch(() => {});
    throw error;
  } finally {
    clearInterval(heartbeat);
  }
}

function formatDuration(seconds) {
  const whole = Math.floor(seconds);
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
}

async function generate(episodeId, retry = false) {
  const controller = new AbortController();
  const signal = controller.signal;
  const started = performance.now();
  let audioSeconds;
  function renderDetails() {
    const elapsed = formatDuration((performance.now() - started) / 1000);
    generationDetails.textContent = t('progressDetails', elapsed, audioSeconds === undefined ? null : formatDuration(audioSeconds));
  }
  function onAudioProgress(duration) {
    audioSeconds = duration;
    renderDetails();
  }
  generationDetails.hidden = false;
  renderDetails();
  const detailTimer = setInterval(renderDetails, 1000);
  generation = controller;
  updateSelection();
  try {
    show('generation', t('loading'));
    await requestWorker('prepare', signal);
    if (retry) await api('/jobs/retry', { method: 'POST', json: { episodeId }, signal });
    let completed = 0;
    while (!signal.aborted) {
      show('generation', t('claiming'));
      const job = await api('/jobs/claim', { method: 'POST', json: { episodeId }, signal });
      if (!job) {
        show('generation', completed ? t('saved', completed) : t('noJob'));
        return;
      }
      show('generation', t('generating', voiceNames[job.voiceId] ?? job.voiceId));
      onAudioProgress(0);
      await sendAudio(job, controller, onAudioProgress);
      completed++;
      onAudioProgress(undefined);
      await refreshEpisodes(episodeId);
    }
    signal.throwIfAborted();
  } catch (error) {
    const aborted = error?.name === 'AbortError';
    show('generation', aborted ? t('stopped') : error.message, !aborted);
  } finally {
    clearInterval(detailTimer);
    generationDetails.hidden = true;
    generation = undefined;
    updateSelection();
    if (token) await refreshEpisodes(episodeId).catch(() => {});
  }
}

$('refresh').addEventListener('click', async () => {
  try {
    await refreshEpisodes();
    if (!generation) show('generation');
  } catch (error) {
    show('generation', error.message, true);
  }
});
$('episode').addEventListener('change', updateSelection);
generateForm.addEventListener('submit', event => {
  event.preventDefault();
  if (!generation && $('episode').value) generate($('episode').value);
});
$('stop').addEventListener('click', () => generation?.abort());
$('retry').addEventListener('click', () => {
  if (!generation && $('episode').value) generate($('episode').value, true);
});
renderLanguage();
