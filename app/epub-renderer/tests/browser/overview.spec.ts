import { test, expect } from './support/reader-fixture';

test('all neighboring cards retain rounded corners, gaps, and text gutters', async ({ page, reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await expect.poll(async () => (await reader.snapshot()).loadedPages)
    .toEqual(expect.arrayContaining([2, 3, 4]));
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
  await reader.paginationReady();
  await reader.freezeTime();
  const released = await reader.swipe(-160, 8, 25);
  expect(released.visualPage - 3).toBeGreaterThan(0.4);
  expect(released.visualPage - 3).toBeLessThan(0.65);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(4);
  await reader.swipe(160, 8, 25);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(3);
});

test('a fast flick shorter than ten percent of a page does not start momentum', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.paginationReady();
  await reader.freezeTime();
  await reader.swipe(-20, 2, 5);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(4);
});

test('leaving overview cancels an active coast and keeps the focused page fixed', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.paginationReady();
  await reader.freezeTime();
  await reader.swipe(-120, 3, 10);
  await reader.advance(120);
  await reader.reading();
  const focused = await reader.snapshot();
  expect(focused.visualPage).toBe(focused.current);
  await reader.advance(1200);
  expect(await reader.snapshot()).toMatchObject({
    current: focused.current,
    visualPage: focused.visualPage,
  });
});

test('cancelling a partial touch drag settles without a position jump', async ({ reader }) => {
  await reader.open({ page: 3 });
  await reader.overview();
  await reader.paginationReady();
  await reader.freezeTime();
  const released = await reader.swipe(-50, 5, 25, true);
  expect(Math.abs((await reader.snapshot()).visualPage - released.visualPage)).toBeLessThan(0.05);
  await reader.advance(1200);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(3);
});
