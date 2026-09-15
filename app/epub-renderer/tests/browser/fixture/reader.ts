import type { ReadingStyle } from '../../../src/epub-publication';
import type { PublisherAlignment, ResourceFixture } from './publications';
import type { ViewportSize } from '../../../src/reader-viewport';

import { ReaderViewport } from '../../../src/reader-viewport';
import { defaultStyle, LargePublication, prosePublication } from './publications';
import '../../../src/styles/reader.css';

export type OpenOptions = {
  kind?: 'prose' | 'large';
  page?: number;
  style?: Partial<ReadingStyle>;
  publisherAlignment?: PublisherAlignment;
  cacheKey?: string;
  blockBackgroundPagination?: boolean;
  resourceFixture?: ResourceFixture;
};

const viewer = document.querySelector<HTMLDivElement>('#viewer')!;
let viewport: ReaderViewport;
let publication: ReturnType<typeof prosePublication> | LargePublication;
let size: ViewportSize;
let style = defaultStyle;
let position = { current: 0, total: 0 };
let releaseBackgroundPagination: (() => void) | null = null;

window.HeliumReader = {
  onBookReady() {}, onRelocated() {}, onToggleControls() {},
  onPagination: (current, total) => { position = { current, total }; },
  onReaderError: (code, message) => { throw new Error(`${code}: ${message}`); },
};

/** Test adapter calls public renderer APIs and observes DOM/bridge outputs only. */
const readerTest = {
  async open(options: OpenOptions = {}) {
    style = { ...defaultStyle, ...options.style };
    size = { width: innerWidth, height: innerHeight };
    this.layout(size);
    let backgroundGate: Promise<void> | undefined;
    if (options.blockBackgroundPagination) {
      backgroundGate = new Promise(resolve => { releaseBackgroundPagination = resolve; });
    } else releaseBackgroundPagination = null;
    publication = options.kind === 'large'
      ? new LargePublication()
      : prosePublication(
        style, options.publisherAlignment, options.cacheKey, backgroundGate, options.resourceFixture,
      );
    viewport = new ReaderViewport(viewer, size, publication);
    await viewport.open({ section: 0, page: (options.page ?? 1) - 1 });
  },
  layout(nextSize: ViewportSize) {
    size = nextSize;
    document.documentElement.style.setProperty('--reader-width', `${size.width}px`);
    document.documentElement.style.setProperty('--reader-height', `${size.height}px`);
  },
  resize(nextSize: ViewportSize) { this.layout(nextSize); viewport.resize(nextSize); },
  configure(next: Partial<ReadingStyle>) {
    style = { ...style, ...next };
    if (publication instanceof LargePublication) throw new Error('Typography requires a prose fixture');
    const prose = publication;
    viewport.configure(() => prose.setStyle(style));
  },
  overview() { viewport.setOverview(true); },
  reading() { viewport.setOverview(false); },
  seek(page: number) { viewport.goTo(() => publication.locationForPage(page)); },
  scrub(page: number, finished = false) { viewport.scrubTo(page, finished); },
  next() { return viewport.next(); },
  previous() { return viewport.previous(); },
  hold(direction: 'forward' | 'backward' | null) { viewport.setHeldDirection(direction); },
  block(page: number) { if (publication instanceof LargePublication) publication.block(page); },
  release(page: number) { if (publication instanceof LargePublication) publication.release(page); },
  releaseBackgroundPagination() {
    releaseBackgroundPagination?.();
    releaseBackgroundPagination = null;
  },
  snapshot() {
    const track = viewer.querySelector<HTMLElement>('#helium-page-track')!;
    const offset = new DOMMatrix(getComputedStyle(track).transform).m41;
    const loadedPages = [...viewer.querySelectorAll<HTMLIFrameElement>('iframe')]
      .filter(frame => frame.style.visibility === 'visible')
      .map(frame => Number((frame.parentElement as HTMLElement).dataset.page));
    return { ...position, visualPage: 1 - offset / size.width, loadedPages,
      paginationComplete: 'paginationComplete' in publication
        ? publication.paginationComplete()
        : true,
      frameCount: viewer.querySelectorAll('iframe').length, cardCount: viewer.children[0].children.length };
  },
  async walkPages() {
    if (publication instanceof LargePublication) throw new Error('Page measurement requires prose');
    const frame = document.createElement('iframe');
    document.body.append(frame);
    const input = { action() {}, drag() {}, release() {}, cancel() {} };
    const positions: number[] = [];
    try {
      let location = { section: 0, page: 0 } as Parameters<typeof publication.render>[1] | null;
      while (location) {
        const page = await publication.render(frame, location, size, input);
        positions.push(publication.pagePosition(page).current);
        location = publication.adjacent(page, 'forward');
      }
      return positions;
    } finally { frame.remove(); }
  },
  stylePolicy() {
    const frame = viewer.querySelector<HTMLIFrameElement>('iframe');
    return frame?.contentDocument?.querySelector<HTMLMetaElement>(
      'meta[http-equiv="Content-Security-Policy"]',
    )?.content ?? '';
  },
  destroy() { viewport?.destroy(); publication?.destroy(); },
};

window.readerTest = readerTest;
declare global {
  interface Window { readerTest: typeof readerTest; }
}
