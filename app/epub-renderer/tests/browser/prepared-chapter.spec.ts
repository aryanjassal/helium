import { test, expect } from './support/reader-fixture';

test('publisher CSP permits blob styles without permitting blob scripts', async ({ page, reader }) => {
  await reader.open({ resourceFixture: 'style-csp' });
  const policy = await page.evaluate(() => window.readerTest.stylePolicy());
  expect(policy).toContain("style-src 'self' 'unsafe-inline' blob:");
  expect(policy).toContain("style-src-elem 'self' 'unsafe-inline' blob:");
  expect(policy).toContain("script-src 'none'");
  expect(policy).not.toContain('script-src blob:');
});
