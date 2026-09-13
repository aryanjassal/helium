import { test, expect } from './support/reader-fixture';

test('click seeks animate through intermediate pages and can be retargeted', async ({ page, reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  await reader.overview();
  await reader.freezeTime();
  await page.evaluate(() => window.readerTest.seek(950));
  expect((await reader.snapshot()).visualPage).toBeCloseTo(501);
  await reader.advance(120);
  const middle = await reader.snapshot();
  expect(middle.visualPage).toBeGreaterThan(501);
  expect(middle.visualPage).toBeLessThan(950);
  await page.evaluate(() => window.readerTest.seek(600));
  expect((await reader.snapshot()).visualPage).toBeCloseTo(middle.visualPage);
  await reader.advance(450);
  await expect(page.locator('#viewer')).toHaveAttribute('data-reader-state', 'turning');
  await reader.advance(100);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(600);
});

test('slider updates position before release and settles with spring overshoot', async ({ page, reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  await reader.overview();
  await reader.freezeTime();
  await page.evaluate(() => window.readerTest.scrub(520.4));
  expect((await reader.snapshot()).visualPage).toBeCloseTo(520.4);
  await page.evaluate(() => window.readerTest.scrub(525.4));
  expect((await reader.snapshot()).visualPage).toBeCloseTo(525.4);
  await page.evaluate(() => window.readerTest.scrub(525.4, true));
  await reader.advance(250);
  expect((await reader.snapshot()).visualPage).toBeLessThan(525);
  await reader.advance(1000);
  await reader.ready();
  expect((await reader.snapshot()).visualPage).toBe(525);
  expect((await reader.snapshot()).current).toBe(525);
});

test('fast pointer flicks coast, slow down, and snap to a later page', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.paginationReady();
  await expect.poll(async () => (await reader.snapshot()).loadedPages).toEqual(expect.arrayContaining([2, 3, 4, 5, 6]));
  await reader.freezeTime();
  await reader.swipe(-120, 3, 10);
  const released = (await reader.snapshot()).visualPage;
  await reader.advance(120);
  const first = (await reader.snapshot()).visualPage;
  await reader.advance(120);
  const second = (await reader.snapshot()).visualPage;
  expect(first).toBeGreaterThan(released);
  expect(second).toBeGreaterThan(first);
  expect(second - first).toBeLessThan(first - released);
  await reader.advance(2500);
  await reader.ready();
  const settled = await reader.snapshot();
  expect(settled.current).toBeGreaterThan(4);
  expect(settled.visualPage).toBe(settled.current);
});

test('scrubbing interrupts momentum without an old animation resuming', async ({ page, reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.paginationReady();
  await expect.poll(async () => (await reader.snapshot()).loadedPages).toEqual(expect.arrayContaining([2, 3, 4, 5, 6, 7, 8]));
  await reader.freezeTime();
  await reader.swipe(-120, 3, 10);
  await reader.advance(100);
  await page.evaluate(() => window.readerTest.scrub(8.2));
  await reader.advance(300);
  expect((await reader.snapshot()).visualPage).toBeCloseTo(8.2);
  await page.evaluate(() => window.readerTest.scrub(8.2, true));
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(8);
});
