import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { readFile, stat } from 'node:fs/promises';
import { createServer } from 'node:http';
import { networkInterfaces } from 'node:os';
import { extname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright-core';
import { translate } from '../src/locale.js';

const model = process.argv[2];
const disableJspi = process.env.STUDIO_SMOKE_DISABLE_JSPI === '1';
const simulateStall = process.env.STUDIO_SMOKE_STALL === '1';
if (!model && !disableJspi && !simulateStall) throw new Error('Passare il percorso di kokoro_int8_fp16.litertlm.');
const host = process.env.STUDIO_SMOKE_HOST || Object.values(networkInterfaces()).flat()
  .find(item => item.family === 'IPv4' && !item.internal)?.address;
if (!host) throw new Error('Serve un indirizzo HTTP non loopback per la prova.');
const root = fileURLToPath(new URL('../dist/', import.meta.url));
const types = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.wasm': 'application/wasm' };
const audio = [];
const jobRequests = [];
const runtimeRequests = [];
const language = process.env.STUDIO_SMOKE_LANGUAGE === 'en' ? 'en' : 'it';
const t = (key, ...args) => translate(language, key, ...args);
const text = language === 'en' ? 'The radio is ready.' : 'Prova la radio.';
const csp = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; style-src 'self'; connect-src 'self'; form-action 'none'";
const voices = language === 'en' ? ['af_heart', 'am_adam'] : ['if_sara', 'im_nicola'];
let nextJob = 0;
let running = false;
let title;
let failPostImportRefresh = false;
let fixtureError;

async function json(request) {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  return JSON.parse(Buffer.concat(chunks).toString());
}

function send(response, status, data) {
  response.writeHead(status, { 'Content-Type': 'application/json' });
  response.end(data === undefined ? undefined : JSON.stringify(data));
}

const server = createServer(async (request, response) => {
  try {
    const path = new URL(request.url, 'http://example.test').pathname;
    if (request.method === 'POST' || request.method === 'PUT') {
      assert.equal(request.headers.origin, `http://${host}:${server.address().port}`);
    }
    if (path === '/api/v1/pair') {
      assert.equal(request.headers['x-studio-language'], language);
      assert.deepEqual(await json(request), { code: '123456' });
      send(response, 200, { token: 'test-token' });
      return;
    }
    if (path.startsWith('/api/v1/')) {
      assert.equal(request.headers.authorization, 'Bearer test-token');
      if (path.startsWith('/api/v1/jobs/')) jobRequests.push(path);
      switch (path) {
        case '/api/v1/import': {
          const payload = await json(request);
          assert.equal(payload.text, text);
          assert.equal(payload.format, 'text');
          assert.equal(payload.language, language);
          title = payload.title;
          failPostImportRefresh = true;
          send(response, 200, { episodeId: 'demo' });
          return;
        }
        case '/api/v1/episodes':
          if (failPostImportRefresh) {
            failPostImportRefresh = false;
            send(response, 503);
            return;
          }
          send(response, 200, { episodes: title ? [{
            id: 'demo', title, ready: audio.length, total: voices.length,
            queued: Math.max(0, voices.length - nextJob), running: Number(running), failed: disableJspi ? 1 : 0,
          }] : [] });
          return;
        case '/api/v1/jobs/claim': {
          assert.equal((await json(request)).episodeId, 'demo');
          const voiceId = voices[nextJob++];
          if (voiceId) {
            running = true;
            send(response, 200, { id: voiceId, attempt: 'a', voiceId, text, speed: Math.fround(0.95), pauseAfterMs: 200 });
          } else send(response, 204);
          return;
        }
      }
      if (path.endsWith('/audio')) {
        assert.equal(request.headers['x-job-attempt'], 'a');
        assert.equal(request.headers['content-type'], 'audio/wav');
        const chunks = [];
        for await (const chunk of request) chunks.push(chunk);
        const data = Buffer.concat(chunks);
        assert.equal(data.subarray(0, 4).toString(), 'RIFF');
        assert.equal(data.subarray(8, 12).toString(), 'WAVE');
        assert.equal(data.readUInt16LE(20), 1);
        assert.equal(data.readUInt16LE(22), 1);
        assert.equal(data.readUInt32LE(24), 24_000);
        assert.equal(data.readUInt16LE(34), 16);
        const output = data.subarray(44);
        assert.ok(output.length > 24_000 && output.some(byte => byte !== 0));
        audio.push({ hash: createHash('sha256').update(output).digest('hex'), seconds: (output.length / 48_000).toFixed(2) });
        running = false;
        send(response, 204);
      } else if (path.endsWith('/fail')) {
        assert.ok(simulateStall);
        assert.equal((await json(request)).retry, true);
        running = false;
        nextJob--;
        send(response, 204);
      } else if (path.endsWith('/heartbeat')) {
        send(response, 204);
      } else send(response, 404);
      return;
    }
    if (path !== '/' && !/^\/assets\/[\w./-]+$/.test(path)) {
      send(response, 404);
      return;
    }
    const file = path.endsWith('/kokoro_int8_fp16.litertlm') ? model : join(root, path === '/' ? 'index.html' : path);
    if (path.includes('/wasm/') || path.endsWith('.litertlm')) runtimeRequests.push(path);
    let workerSource;
    if (/^\/assets\/synthesis-worker-.*\.js$/.test(path)) {
      if (disableJspi) workerSource = `WebAssembly.Suspending = undefined;\n${await readFile(file, 'utf8')}`;
      if (simulateStall) workerSource = `
        self.onmessage = ({ data: { requestId, action } }) => {
          self.postMessage(action === 'prepare' ? { requestId } : { requestId, audioSeconds: 2 });
        };
      `;
    }
    const fileSize = workerSource ? Buffer.byteLength(workerSource) : (await stat(file)).size;
    response.writeHead(200, {
      'Content-Type': types[extname(file)] || 'application/octet-stream',
      'Content-Length': fileSize,
      'Content-Security-Policy': csp,
      'Referrer-Policy': 'no-referrer',
      'X-Content-Type-Options': 'nosniff',
    });
    if (workerSource) response.end(workerSource);
    else createReadStream(file).pipe(response);
  } catch (error) {
    fixtureError = error;
    send(response, 500, { message: error.message });
  }
});

await new Promise((resolve, reject) => server.once('error', reject).listen(0, host, resolve));
let browser;
try {
  const origin = `http://${host}:${server.address().port}`;
  browser = await chromium.launch({
    executablePath: process.env.CHROMIUM || '/usr/bin/chromium',
    args: ['--disable-dev-shm-usage', '--no-proxy-server'],
  });
  const page = await browser.newPage();
  if (simulateStall) await page.clock.install();
  page.on('console', message => {
    if (message.type() === 'error') console.error(message.text().slice(0, 500));
  });
  page.on('pageerror', error => console.error(error.message));
  const usingNetwork = [];
  await page.route('**/*', route => {
    if (new URL(route.request().url()).origin === origin) return route.continue();
    usingNetwork.push(route.request().url());
    return route.abort();
  });
  await page.goto(origin);
  assert.equal(await page.evaluate(() => self.isSecureContext), false);
  await page.locator('#ui-language').selectOption(language);
  assert.equal(await page.locator('html').getAttribute('lang'), language);
  await page.locator('#code').fill('123456');
  await page.getByRole('button', { name: t('connect') }).click();
  await page.locator('#title').fill('Studio test');
  await page.locator('#speech-language').selectOption(language);
  await page.locator('#text').fill(text);
  await page.getByRole('button', { name: t('send') }).click();
  await page.getByText(t('refreshAfterImportFailed'), { exact: true }).waitFor();
  assert.equal(await page.locator('#import-message').innerText(), t('textImported'));
  await page.getByRole('button', { name: t('refresh'), exact: true }).click();
  await page.getByRole('button', { name: t('generate') }).click();
  if (disableJspi) {
    await page.getByText(t('unsupportedBrowser'), { exact: true }).waitFor();
    await page.getByRole('button', { name: t('retry'), exact: true }).click();
    await page.getByText(t('unsupportedBrowser'), { exact: true }).waitFor();
    assert.deepEqual(runtimeRequests, []);
    assert.deepEqual(jobRequests, []);
    assert.equal(audio.length, 0);
    console.log(`${origin}, Chromium with JSPI disabled: import available, localized fallback shown, queue untouched`);
  } else if (simulateStall) {
    await page.waitForFunction(() => document.getElementById('generation-details').textContent.endsWith('0:02'));
    await page.getByRole('button', { name: t('refresh'), exact: true }).click();
    await page.getByText(t('episodeProgress', { ready: 0, total: 2, queued: 1, running: 1 }), { exact: true }).waitFor();
    await page.clock.fastForward(5 * 60_000 + 1_000);
    await page.getByText(t('synthesisTimeout'), { exact: true }).waitFor();
    assert.equal(running, false);
    assert.equal(nextJob, 0);
    assert.equal(jobRequests.filter(path => path.endsWith('/fail')).length, 1);
    assert.equal(audio.length, 0);
    console.log(`${origin}, stalled worker: progress displayed, stalled segment requeued`);
  } else {
    await page.waitForFunction(expected => {
      const status = document.getElementById('generation-message');
      return status.textContent === expected || status.classList.contains('error');
    }, t('saved', 2), { timeout: 240_000 });
    assert.equal(await page.locator('#generation-message').innerText(), t('saved', 2));
    assert.equal(audio.length, 2);
    assert.notEqual(audio[0].hash, audio[1].hash);
    assert.equal(runtimeRequests.filter(path => path.endsWith('.litertlm')).length, 1);
    console.log(`${origin}, Chromium, ${voices.join(', ')}: ${audio.map(x => `${x.seconds} s`).join(', ')}, WAV PCM16 mono at 24 kHz`);
  }
  assert.ifError(fixtureError);
  assert.deepEqual(usingNetwork, []);
} finally {
  await browser?.close();
  server.close();
}
