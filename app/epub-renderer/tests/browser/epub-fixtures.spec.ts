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

test('the first page uses style changes made while the EPUB is loading', async ({ page }) => {
  await page.evaluate(async () => {
    const opening = window.HeliumEpub.openBook('/test-epubs/alice-valid.epub', null);
    window.HeliumEpub.setReadingStyle({
      fontFamily: 'serif', fontSize: 24, lineHeight: 1.6, alignment: 'left',
      background: '#f2e6ce', foreground: '#493b2b',
    });
    await opening;
  });
  const body = page.frameLocator('#viewer iframe').first().locator('body');
  await expect(body).toHaveCSS('background-color', 'rgb(242, 230, 206)');
  await expect(body).toHaveCSS('font-size', '24px');
});

test('a resize with unchanged CSS dimensions still settles the native request', async ({ page }) => {
  const settled = await page.evaluate(async () => {
    let count = 0;
    window.HeliumReader = {
      onBookReady: () => {},
      onReaderError: (_, message) => { throw new Error(message); },
      onReaderSettled: () => { count += 1; },
    };
    await window.HeliumEpub.openBook('/test-epubs/alice-valid.epub', null);
    count = 0;
    window.HeliumEpub.resizeReader();
    return count;
  });
  expect(settled).toBe(1);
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

test('a missing spine chapter reports a bitmap error and allows a subsequent valid request', async ({ page }) => {
  const result = await page.evaluate(async () => {
    let resolveReady!: () => void;
    const ready = new Promise<void>(resolve => { resolveReady = resolve; });
    let resolveBitmap!: (value: { error?: string; locator?: string }) => void;
    window.HeliumReader = {
      onBookReady: resolveReady,
      onReaderError: (_code, message) => resolveBitmap?.({ error: message }),
      onBitmapPageReady: (_id, _generation, json) => resolveBitmap(JSON.parse(json)),
      onBitmapPageError: (_id, _generation, message) => resolveBitmap({ error: message }),
    };
    await window.HeliumEpub.openBook(
      '/test-epubs/alice-missing-spine.epub', null, '#ffffff', '#111111', '#3367d6',
      undefined, 'alice-missing-spine-navigation', 0, false,
    );
    await ready;
    const missing = await new Promise<{ error?: string }>(resolve => {
      resolveBitmap = resolve;
      void window.HeliumEpub.prepareBitmapHref(0, '8761230412384829988_11-h-6.htm.xhtml', 1, 1);
    });
    const recovered = await new Promise<{ error?: string; locator?: string }>(resolve => {
      resolveBitmap = resolve;
      void window.HeliumEpub.prepareBitmapPage(1, 2, 1);
    });
    return { missing, recovered };
  });
  expect(result.missing.error).toContain('8761230412384829988_11-h-6.htm.xhtml');
  expect(result.recovered.error).toBeUndefined();
  expect(result.recovered.locator).toMatch(/^epubcfi\(/);
});

test('the start of a book is a boundary rather than a render failure', async ({ page }) => {
  const result = await page.evaluate(async () => {
    let resolveReady!: () => void;
    const ready = new Promise<void>(resolve => { resolveReady = resolve; });
    let resolveBitmap!: (json: string) => void;
    let resolveBoundary!: (value: string) => void;
    window.HeliumReader = {
      onBookReady: resolveReady,
      onReaderError: (_code, message) => resolveBoundary?.(`error:${message}`),
      onBitmapPageReady: (_id, _generation, json) => resolveBitmap(json),
      onBitmapBoundary: (id, generation) => resolveBoundary(`boundary:${id}:${generation}`),
      onBitmapPageError: (_id, _generation, message) => resolveBoundary(`error:${message}`),
    };
    await window.HeliumEpub.openBook(
      '/test-epubs/alice-valid.epub', null, '#ffffff', '#111111', '#3367d6',
      undefined, 'alice-boundary', 0, false,
    );
    await ready;
    const first = await new Promise<string>(resolve => {
      resolveBitmap = resolve;
      void window.HeliumEpub.prepareBitmapPage(1, 1, 7);
    });
    return new Promise<string>(resolve => {
      resolveBoundary = resolve;
      void window.HeliumEpub.prepareAdjacentBitmapPage(
        (JSON.parse(first) as { locator: string }).locator, 'backward', 2, 7,
      );
    });
  });
  expect(result).toBe('boundary:2:7');
});
