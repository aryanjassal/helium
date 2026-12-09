import type { Page } from '@playwright/test';
import type { OpenOptions } from '../fixture/reader';

import { test as base, expect } from '@playwright/test';

function driver(page: Page) {
  return {
    async open(options: OpenOptions = {}) {
      await page.evaluate(options => window.readerTest.open(options), options);
      await this.ready();
    },
    async ready() { await expect(page.locator('#viewer')).toHaveAttribute('data-reader-state', 'ready'); },
    async paginationReady() {
      await expect.poll(async () => (await this.snapshot()).paginationComplete).toBe(true);
    },
    snapshot() { return page.evaluate(() => window.readerTest.snapshot()); },
  };
}

type ReaderDriver = ReturnType<typeof driver>;
export const test = base.extend<{ reader: ReaderDriver }>({
  reader: async ({ page }, use) => {
    const errors: string[] = [];
    page.on('pageerror', error => errors.push(error.message));
    await page.goto('/tests/browser/fixture/index.html');
    await page.waitForFunction(() => Boolean(window.readerTest));
    try { await use(driver(page)); }
    finally {
      await page.evaluate(() => window.readerTest.destroy());
      expect(errors, 'Unexpected browser errors').toEqual([]);
    }
  },
});
export { expect } from '@playwright/test';
