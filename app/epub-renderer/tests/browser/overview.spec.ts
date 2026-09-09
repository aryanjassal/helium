import { test, expect } from './support/reader-fixture';

test('all neighboring cards retain rounded corners, gaps, and text gutters', async ({ page, reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await expect(page.locator('#viewer')).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
  for (const number of [2, 3, 4]) {
    const card = page.locator(`[data-page="${number}"]`);
    await expect(card).toHaveCSS('clip-path', 'inset(0px round 14px)');
    await expect(card.locator('iframe')).toHaveCSS('visibility', 'visible');
    const chapter = page.frameLocator(`[data-page="${number}"] iframe`);
    const gutter = await chapter.locator('body').evaluate(body => parseFloat(getComputedStyle(body).paddingLeft));
    expect(gutter).toBeGreaterThanOrEqual(18);
    const textBounds = await chapter.locator('p').evaluateAll(paragraphs => paragraphs.flatMap(paragraph => {
      const range = document.createRange();
      range.selectNodeContents(paragraph);
      return [...range.getClientRects()].filter(rect => rect.left >= 0 && rect.right <= 400 && rect.width > 0)
        .map(rect => ({ left: rect.left, right: rect.right }));
    }));
    expect(textBounds.length).toBeGreaterThan(0);
    for (const bounds of textBounds) {
      expect(bounds.left).toBeGreaterThanOrEqual(gutter - 1);
      expect(bounds.right).toBeLessThanOrEqual(400 - gutter + 1);
    }
  }
  const previous = (await page.locator('[data-page="2"]').boundingBox())!;
  const current = (await page.locator('[data-page="3"]').boundingBox())!;
  expect(current.x - previous.x - previous.width).toBeGreaterThan(10);
});

test('a modest pointer flick advances one page and can reverse', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.freezeTime();
  const released = await reader.swipe(-160, 8, 25);
  expect(released.visualPage - 3).toBeCloseTo(160 / (400 * 0.7), 2);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(4);
  await reader.swipe(160, 8, 25);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(3);
});

test('cancelling a partial touch drag settles without a position jump', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.freezeTime();
  const released = await reader.swipe(-50, 5, 25, true);
  expect((await reader.snapshot()).visualPage).toBeCloseTo(released.visualPage, 3);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(3);
});
