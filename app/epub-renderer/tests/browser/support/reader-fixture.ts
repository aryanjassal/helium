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
    async seek(target: number) {
      await page.evaluate(target => window.readerTest.seek(target), target);
      await this.ready();
    },
    async overview() {
      await page.evaluate(() => window.readerTest.overview());
      await expect.poll(() => page.locator('#viewer').evaluate(element => new DOMMatrix(getComputedStyle(element).transform).a)).toBeCloseTo(0.7, 3);
    },
    async reading() {
      await page.evaluate(() => window.readerTest.reading());
      await this.ready();
    },
    async freezeTime() {
      const now = new Date('2026-01-01T00:00:00Z');
      await page.clock.install({ time: now });
      await page.clock.pauseAt(new Date(now.getTime() + 1000));
    },
    async advance(milliseconds: number) { await page.clock.runFor(milliseconds); },
    async swipe(delta: number, steps: number, interval: number, cancel = false) {
      const { current } = await this.snapshot();
      const box = await page.locator(`[data-page="${current}"]`).boundingBox();
      if (!box) throw new Error(`No visible card for page ${current}`);
      const x = delta < 0 ? box.x + box.width - 20 : box.x + 20;
      const y = box.y + 5; // Gutter: exercise real pointer capture without selecting prose.
      // Playwright has tap support but no swipe helper. Chromium touch input
      // exercises the same pointer events as Android without mouse drag-and-drop.
      const touch = await page.context().newCDPSession(page);
      try {
        await touch.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] });
        for (let step = 1; step <= steps; step += 1) {
          await this.advance(interval);
          await touch.send('Input.dispatchTouchEvent', {
            type: 'touchMove', touchPoints: [{ x: x + delta * step / steps, y }],
          });
        }
        await this.advance(interval);
        const released = await this.snapshot();
        await touch.send('Input.dispatchTouchEvent', { type: cancel ? 'touchCancel' : 'touchEnd', touchPoints: [] });
        return released;
      } finally { await touch.detach(); }
    },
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
