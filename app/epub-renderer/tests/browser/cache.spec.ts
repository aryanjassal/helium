import { test, expect } from './support/reader-fixture';

test('a large publication preloads a bounded neighborhood', async ({ reader }) => {
  await reader.open({ kind: 'large', page: 501 });
  const expectedPages = Array.from({ length: 33 }, (_, index) => index + 485);
  await expect.poll(async () => (await reader.snapshot()).loadedPages)
    .toEqual(expect.arrayContaining(expectedPages));
  const result = await reader.snapshot();
  expect(result.cardCount).toBe(1001);
  expect(result.frameCount).toBeLessThanOrEqual(36);
});
