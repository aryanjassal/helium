import { test, expect } from './support/reader-fixture';

test('whole-book total matches every navigable screen page', async ({ page, reader }) => {
  await reader.open();
  await reader.paginationReady();
  const { current, total } = await reader.snapshot();
  expect(current).toBe(1);
  expect(total).toBeGreaterThan(3);
  const visited = await page.evaluate(() => window.readerTest.walkPages());
  expect(visited).toEqual(Array.from({ length: total }, (_, index) => index + 1));
});

test('the first chapter is ready while remaining chapters paginate in the background', async ({ page, reader }) => {
  await reader.open({ blockBackgroundPagination: true });
  expect((await reader.snapshot()).paginationComplete).toBe(false);
  await page.evaluate(() => window.readerTest.releaseBackgroundPagination());
  await reader.paginationReady();
  expect((await reader.snapshot()).total).toBeGreaterThan(3);
});

test('completed pagination is restored from the matching book and layout cache', async ({ page, reader }) => {
  await page.evaluate(() => localStorage.clear());
  await reader.open({ cacheKey: 'cached-pagination-book' });
  await reader.paginationReady();
  const first = await reader.snapshot();
  await page.evaluate(async () => {
    window.readerTest.destroy();
    await window.readerTest.open({
      cacheKey: 'cached-pagination-book',
    });
  });
  await reader.ready();
  const restored = await reader.snapshot();
  expect(restored.paginationComplete).toBe(true);
  expect(restored.total).toBe(first.total);
});

test('typography and a queued resize repaginate without returning to the start', async ({ page, reader }) => {
  await reader.open({ page: 5 });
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

test('malformed persisted page counts are discarded before opening a book', async ({ page, reader }) => {
  await reader.open({ cacheKey: 'malformed-pagination-book' });
  await reader.paginationReady();
  await page.evaluate(async () => {
    window.readerTest.destroy();
    const key = Object.keys(localStorage).find(key => key.startsWith('helium-reader-v1:pages:'));
    if (!key) throw new Error('No page-count cache was written');
    localStorage.setItem(key, JSON.stringify({ counts: {} }));
    await window.readerTest.open({ cacheKey: 'malformed-pagination-book' });
  });
  await reader.ready();
  await reader.paginationReady();
  expect((await reader.snapshot()).total).toBeGreaterThan(3);
});

test('long publisher headings and URLs wrap within individual bitmap columns', async ({ page, reader }) => {
  await reader.open({ resourceFixture: 'long-text' });
  const widths = await page.frameLocator('#viewer iframe').first().locator('body').evaluate(body => {
    const range = body.ownerDocument.createRange();
    return [...body.querySelectorAll('h1, a')].flatMap(element => {
      range.selectNodeContents(element);
      return [...range.getClientRects()].map(rect => ({ left: rect.left % 400, right: rect.left % 400 + rect.width }));
    });
  });
  expect(widths.length).toBeGreaterThan(2);
  for (const rect of widths) {
    expect(rect.left).toBeGreaterThanOrEqual(0);
    expect(rect.right).toBeLessThanOrEqual(400);
  }
});

test('theme changes repaint the same iframe and preserve exact pagination and location', async ({ page, reader }) => {
  await reader.open({ page: 5, cacheKey: 'theme-repaint-book' });
  await reader.paginationReady();
  const current = await page.evaluate(() => window.readerTest.currentBitmap());
  const before = await reader.snapshot();
  await page.locator('#viewer iframe').last().evaluate(frame => { frame.setAttribute('data-theme-probe', 'original'); });
  await page.evaluate(() => window.readerTest.configure({ background: '#f2e6ce', foreground: '#493b2b' }));
  await reader.ready();
  const after = await reader.snapshot();
  expect(after.current).toBe(before.current);
  expect(after.total).toBe(before.total);
  expect(after.paginationComplete).toBe(true);
  await expect(page.locator('#viewer iframe').last()).toHaveAttribute('data-theme-probe', 'original');
  const body = page.frameLocator('#viewer iframe').last().locator('body');
  await expect(body).toHaveCSS('background-color', 'rgb(242, 230, 206)');
  await expect(body).toHaveCSS('color', 'rgb(73, 59, 43)');
  const repainted = await page.evaluate(() => window.readerTest.currentBitmap());
  expect(repainted?.locator).toBe(current?.locator);
});

test('a theme change still paints the current page while another frame has no root', async ({ page, reader }) => {
  await reader.open();
  await page.evaluate(async () => {
    await window.readerTest.currentBitmap();
    const frames = document.querySelectorAll<HTMLIFrameElement>('#viewer iframe');
    if (frames.length !== 2) throw new Error('Expected an initial frame and a bitmap frame');
    const initial = frames[0].contentDocument;
    if (!initial) throw new Error('Missing initial document');
    initial.documentElement.remove();
    window.readerTest.configure({ background: '#f2e6ce' });
  });
  await reader.ready();
  const body = page.frameLocator('#viewer iframe').last().locator('body');
  await expect(body).toHaveCSS('background-color', 'rgb(242, 230, 206)');
});

test('theme changes do not restart incomplete background pagination', async ({ page, reader }) => {
  await reader.open({ blockBackgroundPagination: true });
  await page.locator('#viewer iframe').first().evaluate(frame => { frame.setAttribute('data-theme-probe', 'original'); });
  await page.evaluate(() => window.readerTest.configure({ background: '#f2e6ce', foreground: '#493b2b' }));
  await reader.ready();
  expect((await reader.snapshot()).paginationComplete).toBe(false);
  await expect(page.locator('#viewer iframe').first()).toHaveAttribute('data-theme-probe', 'original');
  await page.evaluate(() => window.readerTest.releaseBackgroundPagination());
  await reader.paginationReady();
});
