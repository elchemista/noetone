import { copyFile, mkdir } from 'node:fs/promises';

const destination = new URL('../dist/assets/wasm/', import.meta.url);
const source = new URL('../node_modules/@mediapipe/tasks-audio/wasm/', import.meta.url);
await mkdir(destination, { recursive: true });
for (const name of ['audio_wasm_internal.js', 'audio_wasm_internal.wasm']) {
  await copyFile(new URL(name, source), new URL(name, destination));
}
