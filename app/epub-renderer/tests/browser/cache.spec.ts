import { test, expect } from './support/reader-fixture';

test('a large publication stages only requested bitmap pages', async ({ page, reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  expect((await reader.snapshot()).frameCount).toBe(1);
  for (const target of [1, 1001, 250, 501]) {
    const result = await page.evaluate(number => window.readerTest.preparePage(number), target);
    expect(result?.current).toBe(target);
    const snapshot = await reader.snapshot();
    expect(snapshot.total).toBe(1001);
    expect(snapshot.cardCount).toBeLessThanOrEqual(2);
    expect(snapshot.frameCount).toBeLessThanOrEqual(2);
  }
});

test('a snapshot is rebuilt for the same location after typography changes', async ({ page, reader }) => {
  await reader.open();
  const original = await page.evaluate(() => window.readerTest.preparePage(5));
  expect(original).not.toBeNull();
  await page.evaluate(() => window.readerTest.configure({ fontSize: 30, lineHeight: 2 }));
  await reader.ready();
  await page.evaluate(locator => window.readerTest.prepareLocation(locator), original!.locator);
  const body = page.frameLocator('#viewer .helium-page-slot:visible iframe').last().locator('body');
  await expect(body).toHaveCSS('font-size', '30px');
  await expect(body).toHaveCSS('line-height', '60px');
});

test('the current bitmap describes the pixels staged by an absolute seek', async ({ page, reader }) => {
  await reader.open();
  const target = await page.evaluate(() => window.readerTest.preparePage(5));
  const current = await page.evaluate(() => window.readerTest.currentBitmap());
  expect(current?.locator).toBe(target?.locator);
  expect(current?.page).toBe(target?.page);
});
