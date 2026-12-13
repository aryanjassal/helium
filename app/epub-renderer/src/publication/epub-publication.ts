// Adapts EPUB spine sections to the viewport's page interface. Each iframe contains
// a whole chapter laid out in columns; translating its body selects the visible page.

import type { Book } from '@likecoin/epub-ts';
import type { ReadingStyle } from './reading-style';
import type {
  Publication,
  PublicationLocation,
  RenderedPage,
  ViewportSize,
} from '../viewport/reader-viewport';

import { EpubCFI } from '@likecoin/epub-ts';
import { debugLog } from '../shared/debug';
import { loadFrame } from '../viewport/frame';
import { clamp } from '../shared/math';
import { loadPageCounts, savePageCounts } from '../runtime/reader-cache';
import {
  applyReadingStyle,
  backgroundTurn,
  locatorForPage,
  measurePageCount,
  paginationLayoutKey,
  resolvePage,
  sectionsByDistance,
  waitForResources,
} from './chapter-layout';
import { allowBlobStylesheets } from './content-security';
import { normalizeEpubPath, resolveEpubPath } from './epub-path';
import { extractPageSemantics } from './page-semantics';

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

  /** Change paint colors without discarding chapter layout or pagination counts. */
  public repaint(document: Document): void {
    const variables = document.documentElement.style;
    variables.setProperty('--reader-background', this.style?.background ?? this.background);
    variables.setProperty('--reader-foreground', this.style?.foreground ?? this.foreground);
    variables.setProperty('--reader-accent', this.accent);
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

  /** Load section HTML once and share its cached promise across snapshot requests. */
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
