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
