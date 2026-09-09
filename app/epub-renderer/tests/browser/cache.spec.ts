import { test, expect } from './support/reader-fixture';

test('a 1,001-page book preloads both sides and caps iframe residency', async ({ page, reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  const expectedPages = Array.from({ length: 65 }, (_, index) => index + 469);
  await expect.poll(async () => (await reader.snapshot()).loadedPages).toEqual(expect.arrayContaining(expectedPages));
  expect((await reader.snapshot()).cardCount).toBe(1001);
  await reader.freezeTime();
  await page.evaluate(() => window.readerTest.seek(950));
  await reader.advance(600);
  await reader.ready();
  const result = await reader.snapshot();
  expect(result.current).toBe(950);
  expect(result.frameCount).toBeLessThanOrEqual(131);
});
