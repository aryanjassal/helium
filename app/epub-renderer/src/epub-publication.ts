// Adapts EPUB spine sections to the viewport's page interface. Each iframe contains
// a whole chapter laid out in columns; translating its body selects the visible page.

import type { Book } from '@likecoin/epub-ts';
import type {
  Publication,
  PublicationLocation,
  ReaderInput,
  RenderedPage,
  ViewportSize,
} from './reader-viewport';

import { EpubCFI } from '@likecoin/epub-ts';
import { loadFrame } from './reader-viewport';
import { clamp } from './utils';
import { installReaderInput } from './reader-input';

import bookCss from './styles/book.css?raw';
import publicationLayoutCss from './styles/publication-layout.css?raw';

export type ReadingStyle = {
  fontFamily: string;
  fontSize: number;
  lineHeight: number;
  alignment: string;
  background: string;
  foreground: string;
};

export class EpubPublication implements Publication {
  private counts: number[] = [];
  private layoutKey = '';
  private disposed = false;
  private style: ReadingStyle | null = null;

  public setStyle(style: ReadingStyle): void {
    this.style = style;
  }

  public destroy(): void {
    this.disposed = true;
  }

  /** Measure every chapter using the same layout and resource settling as visible pages. */
  public async prepare(size: ViewportSize): Promise<void> {
    const key = JSON.stringify([size, this.style]);
    if (this.layoutKey === key) return;
    window.HeliumReader?.onPagination(0, 0);
    const frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-same-origin');
    frame.style.cssText = `position:absolute;left:-100000px;visibility:hidden;width:${size.width}px;height:${size.height}px;border:0`;
    document.body.append(frame);
    const counts: number[] = [];
    try {
      for (let section = 0; section < this.book.spine.length; section += 1) {
        if (this.disposed) return;
        const chapter = await this.prepareSection(frame, section, size);
        if (this.disposed) return;
        counts.push(measurePageCount(chapter, size));
      }
      this.counts = counts;
      this.layoutKey = key;
    } finally {
      frame.remove();
    }
  }

  public pagePosition(page: RenderedPage): { current: number; total: number } {
    return {
      current:
        this.counts
          .slice(0, page.section)
          .reduce((sum, count) => sum + count, 0) +
        page.page +
        1,
      total: this.counts.reduce((sum, count) => sum + count, 0),
    };
  }

  public pageNumber(location: PublicationLocation): number {
    const section = clamp(location.section, 0, this.counts.length - 1);
    const page =
      location.page === 'last'
        ? this.counts[section] - 1
        : (location.page ?? 0);
    return (
      this.counts.slice(0, section).reduce((sum, count) => sum + count, 0) +
      page +
      1
    );
  }

  public locationForPage(number: number): PublicationLocation {
    let page = Math.max(0, Math.round(number) - 1);
    for (let section = 0; section < this.counts.length; section += 1) {
      if (page < this.counts[section]) return { section, page };
      page -= this.counts[section];
    }
    return { section: Math.max(0, this.counts.length - 1), page: 'last' };
  }

  private readonly sectionHtml = new Map<number, Promise<string>>();

  public constructor(
    private readonly book: Book,
    private readonly background: string,
    private readonly foreground: string,
    private readonly accent: string,
  ) {}

  /** Prepare a chapter, locate the requested page, and position its iframe for display. */
  public async render(
    frame: HTMLIFrameElement,
    location: PublicationLocation,
    size: ViewportSize,
    input: ReaderInput,
  ): Promise<RenderedPage> {
    const sectionIndex = clamp(location.section, 0, this.book.spine.length - 1);
    const childDocument = await this.prepareSection(frame, sectionIndex, size);
    const pageCount = measurePageCount(childDocument, size);
    const page = resolvePage(location, childDocument, size, pageCount);
    const locator = locatorForPage(
      this.book,
      sectionIndex,
      page,
      childDocument,
      size,
    );

    childDocument.body.style.transform = `translate3d(${-page * size.width}px,0,0)`;
    // Connect chapter pointer events to the reader's tap and drag callbacks.
    installReaderInput(childDocument, input);

    return {
      section: sectionIndex,
      page,
      pageCount,
      locator,
      progress: this.book.locations.percentageFromCfi(locator) ?? 0,
    };
  }

  /** Find the neighboring page, crossing spine sections or returning null at a book boundary. */
  public adjacent(
    page: RenderedPage,
    direction: 'forward' | 'backward',
  ): PublicationLocation | null {
    if (direction === 'forward') {
      if (page.page + 1 < page.pageCount)
        return { section: page.section, page: page.page + 1 };
      return page.section + 1 < this.book.spine.length
        ? { section: page.section + 1, page: 0 }
        : null;
    }
    if (page.page > 0) return { section: page.section, page: page.page - 1 };
    return page.section > 0
      ? { section: page.section - 1, page: 'last' }
      : null;
  }

  /** Replace the iframe document, apply reader styles, and wait until it can be measured. */
  private async prepareSection(
    frame: HTMLIFrameElement,
    sectionIndex: number,
    size: ViewportSize,
  ): Promise<Document> {
    await loadFrame(frame, await this.renderSection(sectionIndex));
    const document = frame.contentDocument;
    if (!document)
      throw new Error(`Unable to access spine section ${sectionIndex}`);
    /** Inject pagination and book styles with dimensions and theme variables into the iframe. */
    applyReadingStyle(
      document,
      size,
      this.style?.background ?? this.background,
      this.style?.foreground ?? this.foreground,
      this.accent,
    );
    if (this.style) {
      const variables = document.documentElement.style;
      variables.setProperty('--book-font-family', this.style.fontFamily);
      variables.setProperty('--book-font-size', `${this.style.fontSize}px`);
      variables.setProperty(
        '--book-line-height',
        String(this.style.lineHeight),
      );
      variables.setProperty('--book-text-align', this.style.alignment);
    }
    // Font and image layout must settle before pagination or CFI measurements.
    await waitForResources(document);
    return document;
  }

  /** Load section HTML once and share its cached promise across carousel slots. */
  private renderSection(index: number): Promise<string> {
    let rendered = this.sectionHtml.get(index);
    if (!rendered) {
      const section = this.book.spine.get(index);
      if (!section)
        return Promise.reject(new Error(`Missing EPUB spine section ${index}`));
      rendered = section.render(this.book.load.bind(this.book));
      this.sectionHtml.set(index, rendered);
    }
    return rendered;
  }
}

/** Prefer the saved CFI, then the requested page, clamping to the chapter's page count. */
function resolvePage(
  location: PublicationLocation,
  document: Document,
  size: ViewportSize,
  pageCount: number,
): number {
  const cfiPage = location.cfi
    ? pageFromCfi(location.cfi, document, size)
    : null;
  const requested =
    cfiPage ??
    (location.page === 'last' ? pageCount - 1 : (location.page ?? 0));
  return clamp(requested, 0, pageCount - 1);
}

function applyReadingStyle(
  document: Document,
  size: ViewportSize,
  background: string,
  foreground: string,
  accent: string,
): void {
  /** Set the chapter's viewport metadata so its layout matches the reader's dimensions. */
  configureViewport(document);

  const style = document.createElement('style');
  style.dataset.helium = 'reader';
  const variables = document.documentElement.style;
  variables.setProperty('--reader-width', `${size.width}px`);
  variables.setProperty('--reader-height', `${size.height}px`);
  variables.setProperty('--reader-background', background);
  variables.setProperty('--reader-foreground', foreground);
  variables.setProperty('--reader-accent', accent);
  style.textContent = bookCss + '\n' + publicationLayoutCss;
  document.head.append(style);
}

function configureViewport(document: Document): void {
  let viewport = document.head.querySelector<HTMLMetaElement>(
    'meta[name="viewport"]',
  );
  if (!viewport) {
    viewport = document.createElement('meta');
    viewport.name = 'viewport';
    document.head.prepend(viewport);
  }
  viewport.content =
    'width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no';
}

/** Count horizontal columns from document overflow, allowing a pixel of rounding tolerance. */
function measurePageCount(document: Document, size: ViewportSize): number {
  const width = Math.max(
    document.documentElement.scrollWidth,
    document.body?.scrollWidth ?? 0,
  );
  return Math.max(1, Math.ceil((width - 1) / size.width));
}

/** Resolve a saved EPUB content location to a column; return null if it cannot be resolved. */
function pageFromCfi(
  cfi: string,
  document: Document,
  size: ViewportSize,
): number | null {
  try {
    const range = new EpubCFI(cfi).toRange(document);
    if (!range) return null;
    return Math.max(
      0,
      Math.floor(Math.max(0, range.getBoundingClientRect().left) / size.width),
    );
  } catch {
    // A stale or malformed CFI falls back to the requested page.
    return null;
  }
}

/** Create a saved location from visible text, then a visual element, then the chapter body. */
function locatorForPage(
  book: Book,
  sectionIndex: number,
  page: number,
  document: Document,
  size: ViewportSize,
): string {
  const section = book.spine.get(sectionIndex);
  if (!section?.cfiBase) {
    return `epubcfi(/6/${(sectionIndex + 1) * 2}!)`;
  }

  const pageLeft = page * size.width;
  const textRange = findPageTextRange(document, pageLeft, size.width);
  if (textRange) {
    return new EpubCFI(textRange, section.cfiBase).toString();
  }

  // Image-only pages still need a stable locator; empty pages fall back to the body.
  const visual = Array.from(
    document.body.querySelectorAll('img,svg,video,figure'),
  ).find((element) => {
    const rect = element.getBoundingClientRect();
    return rect.right > pageLeft + 1 && rect.left < pageLeft + size.width;
  });

  if (visual) {
    return new EpubCFI(visual, section.cfiBase).toString();
  }
  return new EpubCFI(document.body, section.cfiBase).toString();
}

/** Find the first nonblank text node overlapping the page and locate its starting character. */
function findPageTextRange(
  document: Document,
  pageLeft: number,
  width: number,
): Range | null {
  const walker = document.createTreeWalker(
    document.body,
    NodeFilter.SHOW_TEXT,
    {
      acceptNode: (node) =>
        node.textContent?.trim()
          ? NodeFilter.FILTER_ACCEPT
          : NodeFilter.FILTER_REJECT,
    },
  );

  let node: Node | null;
  while ((node = walker.nextNode())) {
    const range = document.createRange();
    range.selectNodeContents(node);
    const rects = Array.from(range.getClientRects());

    if (
      rects.some(
        (rect) => rect.right > pageLeft + 1 && rect.left < pageLeft + width,
      )
    ) {
      return rangeAtPageStart(document, node, pageLeft);
    }
  }
  return null;
}

/** Binary-search a text node for the first character whose bounds reach this page. */
function rangeAtPageStart(
  document: Document,
  node: Node,
  pageLeft: number,
): Range {
  const textLength = node.textContent?.length ?? 0;
  let low = 0;
  let high = Math.max(0, textLength - 1);

  while (low < high) {
    const middle = Math.floor((low + high) / 2);
    const probe = document.createRange();
    probe.setStart(node, middle);
    probe.setEnd(node, Math.min(textLength, middle + 1));

    if (probe.getBoundingClientRect().right <= pageLeft + 1) {
      low = middle + 1;
    } else {
      high = middle;
    }
  }

  const result = document.createRange();
  result.setStart(node, low);
  result.collapse(true);
  return result;
}

/** Wait for image decoding, fonts, and two rendering frames before measuring pagination. */
async function waitForResources(document: Document): Promise<void> {
  // Broken images must not prevent a chapter from opening.
  await Promise.allSettled(
    Array.from(document.images).map((image) => image.decode()),
  );
  await document.fonts?.ready;
  await new Promise<void>((resolve) =>
    requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
  );
}
