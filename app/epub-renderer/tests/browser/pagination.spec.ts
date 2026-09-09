import { test, expect } from './support/reader-fixture';

test('whole-book total matches every navigable screen page', async ({ page, reader }) => {
  await reader.open();
  const { current, total } = await reader.snapshot();
  expect(current).toBe(1);
  expect(total).toBeGreaterThan(3);
  const visited = await page.evaluate(() => window.readerTest.walkPages());
  expect(visited).toEqual(Array.from({ length: total }, (_, index) => index + 1));
  await reader.seek(total);
  expect((await reader.snapshot()).current).toBe(total);
  await reader.seek(1);
  expect((await reader.snapshot()).current).toBe(1);
});

test('typography and a queued resize repaginate without returning to the start', async ({ page, reader }) => {
  await reader.open();
  await reader.seek(5);
  const before = await reader.snapshot();
  await page.evaluate(() => {
    window.readerTest.configure({ fontSize: 30, lineHeight: 2, fontFamily: 'sans-serif' });
    window.readerTest.resize({ width: 700, height: 400 });
  });
  await reader.ready();
  const after = await reader.snapshot();
  expect(after.total).not.toBe(before.total);
  expect(after.current).toBeGreaterThan(1);
  const body = page.frameLocator(`[data-page="${after.current}"] iframe`).locator('body');
  await expect(body).toHaveCSS('font-family', 'sans-serif');
  await expect(body).toHaveCSS('font-size', '30px');
  await expect(body).toHaveCSS('line-height', '60px');
});
