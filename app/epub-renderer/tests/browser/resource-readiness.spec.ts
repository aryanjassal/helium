import { test, expect } from './support/reader-fixture';

const onePixelPng = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl2nWQAAAAASUVORK5CYII=',
  'base64',
);

for (const fixture of ['large-image', 'delayed-font'] as const) {
  test(`first-page publication waits for its ${fixture}`, async ({ page, reader }) => {
    void reader;
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    const resource = fixture === 'large-image' ? '**/delayed-large-image.png' : '**/delayed-font.woff2';
    await page.route(resource, async route => {
      await gate;
      await route.fulfill(fixture === 'large-image'
        ? { body: onePixelPng, contentType: 'image/png' }
        : { body: Buffer.from('invalid test font'), contentType: 'font/woff2' });
    });

    await page.evaluate(kind => {
      const state = window as Window & { resourceOpenDone?: boolean };
      state.resourceOpenDone = false;
      void window.readerTest.open({ resourceFixture: kind }).then(() => {
        state.resourceOpenDone = true;
      });
    }, fixture);
    await page.waitForTimeout(100);
    expect(await page.evaluate(() => (window as Window & { resourceOpenDone?: boolean }).resourceOpenDone))
      .toBe(false);

    release();
    await expect.poll(
      () => page.evaluate(() => (window as Window & { resourceOpenDone?: boolean }).resourceOpenDone),
    ).toBe(true);
  });
}
