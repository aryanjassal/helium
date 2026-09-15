import { test, expect } from '@playwright/test';
import { resolve } from 'node:path';

const fixtures = resolve(import.meta.dirname, '../../../src/test/resources/epubs');

async function installFixtureRoute(page: import('@playwright/test').Page): Promise<void> {
  await page.route('**/test-epubs/*.epub', async route => {
    const name = new URL(route.request().url()).pathname.split('/').pop();
    if (!name || !/^[a-z0-9-]+\.epub$/.test(name)) {
      await route.abort();
      return;
    }
    await route.fulfill({ path: resolve(fixtures, name), contentType: 'application/epub+zip' });
  });
}

test.beforeEach(async ({ page }) => {
  await installFixtureRoute(page);
  await page.goto('/');
  await page.waitForFunction(() => Boolean(window.HeliumEpub));
});

for (const name of ['alice-valid.epub', 'alice-missing-cover.epub', 'alice-missing-spine.epub']) {
  test(`${name} reaches package metadata through the production parser`, async ({ page }) => {
    const title = await page.evaluate(async fixture => {
      const metadata = await window.HeliumEpub.parseMetadataFromUrl(`/test-epubs/${fixture}`);
      return metadata.title;
    }, name);
    expect(title).toContain('Alice');
  });
}

test('a missing package document fails without hanging the parser', async ({ page }) => {
  const result = await page.evaluate(async () => {
    try {
      await window.HeliumEpub.parseMetadataFromUrl('/test-epubs/alice-missing-package.epub');
      return { resolved: true, message: '' };
    } catch (error) {
      return {
        resolved: false,
        message: error instanceof Error ? error.message : String(error),
      };
    }
  });
  expect(result.resolved).toBe(false);
  expect(result.message.length).toBeGreaterThan(0);
});

test('the valid fixture opens in the production reader and paints its first page', async ({ page }) => {
  await page.evaluate(() => {
    const status = document.createElement('output');
    status.id = 'fixture-status';
    document.body.append(status);
    window.HeliumReader = {
      onBookReady: () => { status.textContent = 'ready'; },
      onPagination: () => undefined,
      onRelocated: () => undefined,
      onToggleControls: () => undefined,
      onReaderError: (code, message) => { status.textContent = `error:${code}:${message}`; },
    };
    void window.HeliumEpub.openBook(
      '/test-epubs/alice-valid.epub', null, '#ffffff', '#111111', '#3367d6',
      undefined, 'alice-fixture', 0, false,
    );
  });
  await expect(page.locator('#fixture-status')).toHaveText('ready');
  expect(await page.locator('#viewer iframe').count()).toBeGreaterThan(0);
});

test('bitmap metadata exposes visible contents links and resolves their targets', async ({ page }) => {
  const result = await page.evaluate(async () => {
    let resolveReady!: () => void;
    const ready = new Promise<void>(resolve => { resolveReady = resolve; });
    const bitmapCallbacks: {
      resolve?: (value: string) => void;
      reject?: (reason: Error) => void;
    } = {};
    window.HeliumReader = {
      onBookReady: resolveReady,
      onPagination: () => undefined,
      onRelocated: () => undefined,
      onToggleControls: () => undefined,
      onReaderError: (_code, message) => bitmapCallbacks.reject?.(new Error(message)),
      onBitmapPageReady: (_request, _generation, json) => bitmapCallbacks.resolve?.(json),
      onBitmapPageError: (_request, _generation, message) => bitmapCallbacks.reject?.(new Error(message)),
    };
    void window.HeliumEpub.openBook(
      '/test-epubs/alice-valid.epub', null, '#ffffff', '#111111', '#3367d6',
      undefined, 'alice-link-fixture', 0, false,
    );
    await ready;
    const prepare = (pageNumber: number): Promise<Record<string, unknown>> =>
      new Promise((resolve, reject) => {
        bitmapCallbacks.resolve = json => resolve(JSON.parse(json) as Record<string, unknown>);
        bitmapCallbacks.reject = reject;
        void window.HeliumEpub.prepareBitmapPage(pageNumber, pageNumber, 1);
      });
    let link: Record<string, unknown> | undefined;
    let actions: Array<Record<string, unknown>> = [];
    for (let pageNumber = 1; pageNumber <= 12 && !link; pageNumber += 1) {
      const metadata = await prepare(pageNumber);
      const semantics = metadata.semantics as { actions?: Array<Record<string, unknown>> };
      actions = semantics.actions ?? [];
      link = actions.find(action => action.type === 'internal-link');
    }
    if (!link) throw new Error('No visible internal contents link found');
    const destination = await new Promise<Record<string, unknown>>((resolve, reject) => {
      bitmapCallbacks.resolve = json => resolve(JSON.parse(json) as Record<string, unknown>);
      bitmapCallbacks.reject = reject;
      void window.HeliumEpub.prepareBitmapHref(
        link.sourceSection as number,
        link.target as string,
        100,
        1,
      );
    });
    return { link, actions, destination };
  });
  expect(result.link.target).toContain('.xhtml#');
  expect(result.destination.locator).toMatch(/^epubcfi\(/);
  for (let first = 0; first < result.actions.length; first += 1) {
    for (let second = first + 1; second < result.actions.length; second += 1) {
      const a = result.actions[first];
      const b = result.actions[second];
      if (a.target === b.target) continue;
      const intersects = Number(a.left) < Number(b.right) &&
        Number(b.left) < Number(a.right) &&
        Number(a.top) < Number(b.bottom) &&
        Number(b.top) < Number(a.bottom);
      expect(intersects).toBe(false);
    }
  }
});
