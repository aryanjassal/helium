import type { PublisherAlignment } from './fixture/publications';

import { test, expect } from './support/reader-fixture';

const cases: { publisher: PublisherAlignment; expected: string }[] = [
  { publisher: 'none', expected: 'justify' },
  { publisher: 'body-right', expected: 'right' },
  { publisher: 'body-left-important', expected: 'left' },
  { publisher: 'html-center', expected: 'center' },
];

for (const { publisher, expected } of cases) {
  test(`alignment respects ${publisher} and centers titles`, async ({ page, reader }) => {
    await reader.open({ publisherAlignment: publisher, style: { alignment: 'justify' } });
    const chapter = page.frameLocator('[data-page="1"] iframe');
    await expect(chapter.locator('h1')).toHaveCSS('text-align', 'center');
    await expect(chapter.locator('.separator')).toHaveCSS('text-align', 'center');
    await expect(chapter.locator('.inline-separator')).toHaveCSS('text-align', 'right');
    await expect(chapter.locator('.prose')).toHaveCSS('text-align', 'left');
    await expect(chapter.locator('#unstyled')).toHaveCSS('text-align', expected);
  });
}
