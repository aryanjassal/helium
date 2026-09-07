import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { build } from 'vite';

const output = await mkdtemp(join(tmpdir(), 'helium-volume-test-'));
after(() => rm(output, { recursive: true, force: true }));
await build({
  configFile: false,
  logLevel: 'silent',
  build: {
    outDir: output,
    lib: {
      entry: new URL('../src/reader-viewport.ts', import.meta.url).pathname,
      formats: ['es'],
      fileName: () => 'viewport.mjs',
    },
  },
});
const { ReaderViewport } = await import(pathToFileURL(join(output, 'viewport.mjs')));
globalThis.window = {};

// Exercise the real viewport state machine with controlled animation completion,
// substituting only DOM, page loading, and the transition implementation.
function fixture() {
  const turns = [];
  let finish;
  const viewport = Object.create(ReaderViewport.prototype);
  const page = { section: 0, page: 1, locator: 'test', progress: 0.5 };
  Object.assign(viewport, {
    state: 'ready',
    heldDirection: null,
    size: { width: 100, height: 100 },
    viewer: { dataset: {} },
    slots: [0, 1, 2].map(() => ({ frame: {}, page })),
    track: { style: {}, append() {}, prepend() {}, remove() {} },
    publication: { adjacent: () => ({ section: 0, page: 2 }) },
    transition: {
      run: (_track, _width, direction) => {
        turns.push(direction);
        return new Promise((resolve) => { finish = resolve; });
      },
      cancel() {},
    },
    load: async () => page,
    blank: async () => {},
  });
  return {
    viewport, turns,
    finish: async () => {
      finish();
      await new Promise((resolve) => setImmediate(resolve));
    },
  };
}

test('hold continues only after completion; release lets the current turn finish', async () => {
  const f = fixture();
  f.viewport.setHeldDirection('forward');
  assert.deepEqual(f.turns, ['forward']);
  await f.finish();
  assert.deepEqual(f.turns, ['forward', 'forward']);
  f.viewport.setHeldDirection(null);
  await f.finish();
  assert.equal(f.turns.length, 2);
  assert.equal(f.viewport.state, 'ready');
});

test('taps during a turn are discarded, not queued', async () => {
  const f = fixture();
  f.viewport.setHeldDirection('forward');
  f.viewport.setHeldDirection(null);
  f.viewport.setHeldDirection('forward');
  f.viewport.setHeldDirection(null);
  await f.finish();
  assert.deepEqual(f.turns, ['forward']);
});

test('latest held direction wins without interrupting the current turn', async () => {
  const f = fixture();
  f.viewport.setHeldDirection('forward');
  f.viewport.setHeldDirection('backward');
  assert.deepEqual(f.turns, ['forward']);
  await f.finish();
  assert.deepEqual(f.turns, ['forward', 'backward']);
  f.viewport.setHeldDirection(null);
  await f.finish();
});

test('switching back during animation produces only one following turn', async () => {
  const f = fixture();
  f.viewport.setHeldDirection('forward');
  f.viewport.setHeldDirection('backward');
  f.viewport.setHeldDirection('forward');
  await f.finish();
  assert.deepEqual(f.turns, ['forward', 'forward']);
  f.viewport.setHeldDirection(null);
  await f.finish();
});

test('book boundary does not loop or animate', () => {
  const f = fixture();
  f.viewport.slots[2].page = null;
  f.viewport.setHeldDirection('forward');
  assert.deepEqual(f.turns, []);
});

test('destroying the reader during animation prevents further turns', async () => {
  const f = fixture();
  f.viewport.setHeldDirection('forward');
  f.viewport.destroy();
  await f.finish();
  assert.deepEqual(f.turns, ['forward']);
  assert.equal(f.viewport.state, 'destroyed');
});

test('hold waits for adjacent-page preparation after animation', async () => {
  const f = fixture();
  let loaded;
  f.viewport.load = () => new Promise((resolve) => { loaded = resolve; });
  f.viewport.setHeldDirection('forward');
  await f.finish();
  assert.deepEqual(f.turns, ['forward']);
  assert.equal(f.viewport.state, 'turning');
  loaded();
  await new Promise((resolve) => setImmediate(resolve));
  assert.deepEqual(f.turns, ['forward', 'forward']);
  f.viewport.setHeldDirection(null);
  f.viewport.load = async () => {};
  await f.finish();
});
