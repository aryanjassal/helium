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
import { debugLog } from './debug';
import { loadFrame } from './reader-viewport';
import { clamp } from './utils';
import { installReaderInput } from './reader-input';
import { loadPageCounts, savePageCounts } from './reader-cache';

import bookCss from './styles/book.css?raw';
import publicationLayoutCss from './styles/publication-layout.css?raw';

const LINK_HIT_SLOP_HORIZONTAL_PX = 3;
const LINK_HIT_SLOP_VERTICAL_PX = 2;
const LINK_HIT_SLOP_HORIZONTAL_FONT_RATIO = 0.18;
const LINK_HIT_SLOP_VERTICAL_FONT_RATIO = 0.12;

export type ReadingStyle = {
  fontFamily: string;
  fontSize: number;
  lineHeight: number;
  alignment: string;
  background: string;
  foreground: string;
};

export class EpubPublication implements Publication {
  private counts: Array<number | null> = [];
  private layoutKey = '';
  private layoutGeneration = 0;
  private prioritySection = 0;
  private activePaginationGeneration: number | null = null;
  private paginationListener: (() => void) | null = null;
  private disposed = false;
  private style: ReadingStyle | null = null;

  public setStyle(style: ReadingStyle): void {
    this.style = style;
  }

  public destroy(): void {
    this.disposed = true;
    this.layoutGeneration += 1;
  }

  /** Restore cached counts and let the requested chapter render without waiting for the rest. */
  public async prepare(size: ViewportSize, location?: PublicationLocation): Promise<void> {
    const key = paginationLayoutKey(size, this.style);
    if (this.layoutKey === key) return;
    this.layoutGeneration += 1;
    this.layoutKey = key;
    this.prioritySection = clamp(location?.section ?? 0, 0, this.book.spine.length - 1);
    const cachedCounts = loadPageCounts(this.cacheId, key, this.book.spine.length);
    this.counts = cachedCounts
      ?? Array.from({ length: this.book.spine.length }, () => null);
    debugLog(
      cachedCounts ? 'pagination-cache-hit' : 'pagination-cache-miss',
      `sections=${this.book.spine.length}`,
    );
  }

  /** Measure missing chapters after the reader is already interactive. */
  public startPagination(size: ViewportSize): void {
    if (this.paginationComplete()) return;
    const generation = this.layoutGeneration;
    if (this.activePaginationGeneration === generation) return;
    this.activePaginationGeneration = generation;
    void this.measureMissingSections(size, generation)
      .catch(error => debugLog('pagination-cache-error', String(error)))
      .finally(() => {
        if (this.activePaginationGeneration === generation) {
          this.activePaginationGeneration = null;
        }
      });
  }

  public observePagination(listener: () => void): () => void {
    this.paginationListener = listener;
    return () => {
      if (this.paginationListener === listener) this.paginationListener = null;
    };
  }

  public paginationComplete(): boolean {
    return this.counts.length === this.book.spine.length &&
      this.counts.every(count => count !== null);
  }

  private async measureMissingSections(size: ViewportSize, generation: number): Promise<void> {
    const frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-same-origin');
    frame.style.cssText = [
      'position:absolute;',
      'left:-100000px;',
      'visibility:hidden;',
      `width:${size.width}px;`,
      `height:${size.height}px;`,
      'border:0;',
    ].join('');
    document.body.append(frame);
    try {
      for (const section of sectionsByDistance(this.book.spine.length, this.prioritySection)) {
        if (this.disposed || generation !== this.layoutGeneration) return;
        if (this.counts[section] !== null) continue;
        await backgroundTurn();
        const chapter = await this.prepareSection(frame, section, size);
        if (this.disposed || generation !== this.layoutGeneration) return;
        this.recordPageCount(section, measurePageCount(chapter, size));
      }
      if (generation === this.layoutGeneration && this.paginationComplete()) {
        this.paginationListener?.();
      }
    } finally {
      frame.remove();
    }
  }

  public pagePosition(page: RenderedPage): { current: number; total: number } {
    const counts = this.effectiveCounts();
    return {
      current:
        counts
          .slice(0, page.section)
          .reduce((sum, count) => sum + count, 0) +
        page.page +
        1,
      total: counts.reduce((sum, count) => sum + count, 0),
    };
  }

  public pageNumber(location: PublicationLocation): number {
    const counts = this.effectiveCounts();
    const section = clamp(location.section, 0, this.counts.length - 1);
    const page =
      location.page === 'last'
        ? counts[section] - 1
        : (location.page ?? 0);
    return (
      counts.slice(0, section).reduce((sum, count) => sum + count, 0) +
      page +
      1
    );
  }

  public locationForPage(number: number): PublicationLocation {
    const counts = this.effectiveCounts();
    let page = Math.max(0, Math.round(number) - 1);
    for (let section = 0; section < counts.length; section += 1) {
      if (page < counts[section]) return { section, page };
      page -= counts[section];
    }
    return { section: Math.max(0, this.counts.length - 1), page: 'last' };
  }

  private readonly sectionHtml = new Map<number, Promise<string>>();

  public constructor(
    private readonly book: Book,
    private readonly background: string,
    private readonly foreground: string,
    private readonly accent: string,
    private readonly cacheId?: string,
    private readonly fallbackProgress = 0,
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
    this.recordPageCount(sectionIndex, pageCount);
    const page = resolvePage(location, childDocument, size, pageCount);
    const locator = locatorForPage(
      this.book,
      sectionIndex,
      page,
      childDocument,
      size,
    );

    childDocument.body.style.transform = `translate3d(${-page * size.width}px,0,0)`;
    const semantics = extractPageSemantics(childDocument, sectionIndex, size);
    // Connect chapter pointer events to the reader's tap and drag callbacks.
    installReaderInput(childDocument, input);

    return {
      section: sectionIndex,
      page,
      pageCount,
      locator,
      progress: this.book.locations.percentageFromCfi(locator) ??
        clamp(this.fallbackProgress, 0, 1),
      semantics,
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

  /** Resolve a link captured from a bitmap page into an exact publication location. */
  public async resolveHref(
    sourceSection: number,
    href: string,
    size: ViewportSize,
  ): Promise<PublicationLocation | null> {
    if (href.startsWith('epubcfi(')) {
      try {
        return { section: new EpubCFI(href).spinePos, page: 0, cfi: href };
      } catch {
        return null;
      }
    }
    if (/^(?:[a-z][a-z0-9+.-]*:|\/\/)/i.test(href)) return null;
    const source = this.book.spine.get(sourceSection);
    if (!source) return null;
    const hashIndex = href.indexOf('#');
    const resource = hashIndex >= 0 ? href.slice(0, hashIndex) : href;
    const fragment = hashIndex >= 0 ? href.slice(hashIndex + 1) : '';
    const targetPath = resource
      ? resolveEpubPath(source.href ?? '', resource)
      : normalizeEpubPath(source.href ?? '');
    const targetSection = this.book.spine.spineItems.find(section =>
      normalizeEpubPath(section.href ?? '') === targetPath
    );
    const sectionIndex = targetSection?.index;
    if (targetSection == null || sectionIndex == null) return null;
    if (!fragment) return { section: sectionIndex, page: 0 };

    const frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-same-origin');
    frame.style.cssText =
      `position:absolute;left:-100000px;visibility:hidden;width:${size.width}px;` +
      `height:${size.height}px;border:0;`;
    document.body.append(frame);
    try {
      const targetDocument = await this.prepareSection(frame, sectionIndex, size);
      let id = fragment;
      try { id = decodeURIComponent(fragment); } catch { /* Keep the literal fragment. */ }
      const element = targetDocument.getElementById(id) ??
        Array.from(targetDocument.querySelectorAll('[name]'))
          .find(candidate => candidate.getAttribute('name') === id);
      if (!element || !targetSection.cfiBase)
        return { section: sectionIndex, page: 0 };
      return {
        section: sectionIndex,
        page: 0,
        cfi: new EpubCFI(element, targetSection.cfiBase).toString(),
      };
    } finally {
      frame.remove();
    }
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
      rendered = section.render(this.book.load.bind(this.book))
        .then(allowBlobStylesheets);
      this.sectionHtml.set(index, rendered);
    }
    return rendered;
  }

  private recordPageCount(section: number, count: number): void {
    if (this.counts[section] === count) return;
    this.counts[section] = count;
    savePageCounts(this.cacheId, this.layoutKey, this.counts);
  }

  private effectiveCounts(): number[] {
    const known = this.counts.filter((count): count is number => count !== null);
    const estimate = known.length
      ? Math.max(1, Math.round(known.reduce((sum, count) => sum + count, 0) / known.length))
      : 1;
    return this.counts.map(count => count ?? estimate);
  }
}

function normalizeEpubPath(path: string): string {
  try {
    return decodeURIComponent(new URL(path, 'https://epub.invalid/').pathname)
      .replace(/^\//, '');
  } catch {
    return path.replace(/^\.\//, '').replace(/^\//, '');
  }
}

function resolveEpubPath(source: string, target: string): string {
  try {
    return decodeURIComponent(
      new URL(target, `https://epub.invalid/${source.replace(/^\//, '')}`).pathname,
    ).replace(/^\//, '');
  } catch {
    return normalizeEpubPath(target);
  }
}

/** Capture native hit regions from the exact DOM layout used for the bitmap. */
function extractPageSemantics(
  document: Document,
  sourceSection: number,
  size: ViewportSize,
): RenderedPage['semantics'] {
  type Candidate = RenderedPage['semantics']['actions'][number] & {
    linkIndex: number;
    rawLeft: number;
    rawTop: number;
    rawRight: number;
    rawBottom: number;
  };
  const candidates: Candidate[] = [];
  const anchors = document.querySelectorAll<HTMLAnchorElement>('a[href]');
  for (const [linkIndex, anchor] of Array.from(anchors).entries()) {
    const target = anchor.getAttribute('href')?.trim();
    if (!target || /^javascript:/i.test(target)) continue;
    const type = /^(?:https?:|mailto:|tel:|\/\/)/i.test(target)
      ? 'external-link'
      : 'internal-link';
    const fontSize = Number.parseFloat(
      document.defaultView?.getComputedStyle(anchor).fontSize ?? '',
    ) || 0;
    const horizontalSlop = LINK_HIT_SLOP_HORIZONTAL_PX +
      fontSize * LINK_HIT_SLOP_HORIZONTAL_FONT_RATIO;
    const verticalSlop = LINK_HIT_SLOP_VERTICAL_PX +
      fontSize * LINK_HIT_SLOP_VERTICAL_FONT_RATIO;
    for (const rect of anchor.getClientRects()) {
      const left = clamp(rect.left - horizontalSlop, 0, size.width);
      const top = clamp(rect.top - verticalSlop, 0, size.height);
      const right = clamp(rect.right + horizontalSlop, 0, size.width);
      const bottom = clamp(rect.bottom + verticalSlop, 0, size.height);
      if (right - left < 1 || bottom - top < 1) continue;
      candidates.push({
        type,
        target,
        sourceSection,
        linkIndex,
        rawLeft: clamp(rect.left, 0, size.width),
        rawTop: clamp(rect.top, 0, size.height),
        rawRight: clamp(rect.right, 0, size.width),
        rawBottom: clamp(rect.bottom, 0, size.height),
        left,
        top,
        right,
        bottom,
      });
    }
  }
  preventFeatheringOverlap(candidates);
  return {
    actions: candidates.map(({
      linkIndex: _linkIndex,
      rawLeft: _rawLeft,
      rawTop: _rawTop,
      rawRight: _rawRight,
      rawBottom: _rawBottom,
      ...action
    }) => action),
  };
}

/** Keep hit slop from crossing into a different link's original territory. */
function preventFeatheringOverlap(
  regions: Array<{
    linkIndex: number;
    rawLeft: number;
    rawTop: number;
    rawRight: number;
    rawBottom: number;
    left: number;
    top: number;
    right: number;
    bottom: number;
  }>,
): void {
  for (let firstIndex = 0; firstIndex < regions.length; firstIndex += 1) {
    const first = regions[firstIndex];
    for (let secondIndex = firstIndex + 1; secondIndex < regions.length; secondIndex += 1) {
      const second = regions[secondIndex];
      if (first.linkIndex === second.linkIndex ||
        first.right <= second.left || second.right <= first.left ||
        first.bottom <= second.top || second.bottom <= first.top) continue;

      const horizontalGap = first.rawRight <= second.rawLeft
        ? second.rawLeft - first.rawRight
        : second.rawRight <= first.rawLeft
          ? first.rawLeft - second.rawRight
          : -1;
      const verticalGap = first.rawBottom <= second.rawTop
        ? second.rawTop - first.rawBottom
        : second.rawBottom <= first.rawTop
          ? first.rawTop - second.rawBottom
          : -1;
      if (horizontalGap < 0 && verticalGap < 0) continue;
      if (verticalGap >= horizontalGap) {
        if (first.rawBottom <= second.rawTop) {
          const boundary = (first.rawBottom + second.rawTop) / 2;
          first.bottom = Math.min(first.bottom, boundary);
          second.top = Math.max(second.top, boundary);
        } else {
          const boundary = (second.rawBottom + first.rawTop) / 2;
          second.bottom = Math.min(second.bottom, boundary);
          first.top = Math.max(first.top, boundary);
        }
      } else if (first.rawRight <= second.rawLeft) {
        const boundary = (first.rawRight + second.rawLeft) / 2;
        first.right = Math.min(first.right, boundary);
        second.left = Math.max(second.left, boundary);
      } else {
        const boundary = (second.rawRight + first.rawLeft) / 2;
        second.right = Math.min(second.right, boundary);
        first.left = Math.max(first.left, boundary);
      }
    }
  }
}

/** Permit generated stylesheet blobs without relaxing script execution policy. */
function allowBlobStylesheets(html: string): string {
  return html.replace(/<meta\b[^>]*>/giu, tag => {
    if (!/http-equiv\s*=\s*(["'])Content-Security-Policy\1/iu.test(tag)) return tag;
    return tag.replace(
      /content\s*=\s*(["'])([\s\S]*?)\1/iu,
      (_match, quote: string, policy: string) =>
        `content=${quote}${allowBlobInStylePolicy(policy)}${quote}`,
    );
  });
}

function allowBlobInStylePolicy(policy: string): string {
  const directives = policy.split(';').map(value => value.trim()).filter(Boolean);
  let styleSources: string[] | null = null;
  let hasStyleElementDirective = false;
  const updated = directives.map(directive => {
    const tokens = directive.split(/\s+/u);
    const name = tokens[0]?.toLowerCase();
    if (name !== 'style-src' && name !== 'style-src-elem') return directive;
    if (name === 'style-src') styleSources = tokens.slice(1);
    if (name === 'style-src-elem') hasStyleElementDirective = true;
    return tokens.includes('blob:') ? directive : `${directive} blob:`;
  });
  if (!styleSources) {
    updated.push("style-src 'self' 'unsafe-inline' blob:");
    styleSources = ["'self'", "'unsafe-inline'", 'blob:'];
  }
  if (!hasStyleElementDirective) {
    const sources = styleSources as string[];
    updated.push(`style-src-elem ${sources.includes('blob:') ? sources.join(' ') : `${sources.join(' ')} blob:`}`);
  }
  return `${updated.join('; ')};`;
}

function paginationLayoutKey(size: ViewportSize, style: ReadingStyle | null): string {
  // This is intentionally explicit: adding any dimension-affecting input requires
  // adding it here and bumping the schema. The value maps to the complete per-spine
  // page-count chart persisted by reader-cache.
  return JSON.stringify({
    schema: PAGINATION_LAYOUT_SCHEMA,
    viewportWidth: size.width,
    viewportHeight: size.height,
    devicePixelRatio: window.devicePixelRatio,
    fontFamily: style?.fontFamily ?? null,
    fontSize: style?.fontSize ?? null,
    lineHeight: style?.lineHeight ?? null,
    alignment: style?.alignment ?? null,
    columnGap: 0,
    writingMode: 'horizontal-tb',
  });
}

const PAGINATION_LAYOUT_SCHEMA = 2;

function sectionsByDistance(count: number, center: number): number[] {
  return Array.from({ length: count }, (_, section) => section)
    .sort((left, right) => Math.abs(left - center) - Math.abs(right - center));
}

function backgroundTurn(): Promise<void> {
  return new Promise(resolve => {
    if ('requestIdleCallback' in window) {
      window.requestIdleCallback(() => resolve(), { timeout: 200 });
    } else {
      globalThis.setTimeout(resolve, 16);
    }
  });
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
