import { test, expect } from './support/reader-fixture';

test.beforeEach(async ({ reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  await reader.freezeTime();
});

test('holding continues turns; release lets the current turn finish', async ({ page, reader }) => {
  await page.evaluate(() => window.readerTest.hold('forward'));
  await reader.advance(280);
  expect((await reader.snapshot()).current).toBe(502);
  await page.evaluate(() => window.readerTest.hold(null));
  await reader.advance(300);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(503);
});

test('a tap during a turn is discarded instead of queued', async ({ page, reader }) => {
  await page.evaluate(() => {
    window.readerTest.hold('forward');
    window.readerTest.hold(null);
    void window.readerTest.next();
  });
  await reader.advance(600);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(502);
});

test('the latest held direction controls the following turn', async ({ page, reader }) => {
  await page.evaluate(() => {
    window.readerTest.hold('forward');
    window.readerTest.hold('backward');
  });
  await reader.advance(280);
  expect((await reader.snapshot()).current).toBe(502);
  await page.evaluate(() => window.readerTest.hold(null));
  await reader.advance(300);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(501);
});

test('changing direction twice does not queue additional turns', async ({ page, reader }) => {
  await page.evaluate(() => {
    window.readerTest.hold('forward');
    window.readerTest.hold('backward');
    window.readerTest.hold('forward');
  });
  await reader.advance(280);
  await page.evaluate(() => window.readerTest.hold(null));
  await reader.advance(600);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(503);
});

test('holding at the book boundary does not animate or loop', async ({ page, reader }) => {
  await page.evaluate(() => window.readerTest.seek(1001));
  await reader.advance(600);
  await reader.ready();
  await page.evaluate(() => window.readerTest.hold('forward'));
  await reader.advance(1000);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(1001);
});

test('destroying the reader cancels held navigation', async ({ page, reader }) => {
  await page.evaluate(() => {
    window.readerTest.hold('forward');
    window.readerTest.destroy();
  });
  await reader.advance(1000);
  await expect(page.locator('#helium-page-track')).toHaveCount(0);
});

test('held navigation waits for destination content after the animation', async ({ page, reader }) => {
  await page.evaluate(() => {
    window.readerTest.block(700);
    window.readerTest.seek(700);
    window.readerTest.hold('forward');
  });
  await reader.advance(600);
  await expect(page.locator('#viewer')).toHaveAttribute('data-reader-state', 'turning');
  expect((await reader.snapshot()).current).toBe(501);
  await page.evaluate(() => window.readerTest.release(700));
  await expect.poll(async () => (await reader.snapshot()).current).toBe(700);
  await page.evaluate(() => window.readerTest.hold(null));
  await reader.advance(300);
  await reader.ready();
  expect((await reader.snapshot()).current).toBe(701);
});
