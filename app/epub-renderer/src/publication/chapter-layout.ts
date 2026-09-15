import type { Book } from '@likecoin/epub-ts';
import type { PublicationLocation, ViewportSize } from '../viewport/reader-viewport';
import type { ReadingStyle } from './reading-style';

import { EpubCFI } from '@likecoin/epub-ts';
import { clamp } from '../shared/math';

import bookCss from '../styles/book.css?raw';
import publicationLayoutCss from '../styles/publication-layout.css?raw';

const PAGINATION_LAYOUT_SCHEMA = 2;

/** Identity for cached page counts. Every layout-affecting input belongs here. */
export function paginationLayoutKey(
  size: ViewportSize,
  style: ReadingStyle | null,
): string {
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

export function sectionsByDistance(count: number, center: number): number[] {
  return Array.from({ length: count }, (_, section) => section)
    .sort((left, right) => Math.abs(left - center) - Math.abs(right - center));
}

/** Yield between background chapter measurements to preserve reader responsiveness. */
export function backgroundTurn(): Promise<void> {
  return new Promise(resolve => {
    if ('requestIdleCallback' in window) {
      window.requestIdleCallback(() => resolve(), { timeout: 200 });
    } else {
      globalThis.setTimeout(resolve, 16);
    }
  });
}

/** Prefer the saved CFI, then the requested page, clamping to the chapter. */
export function resolvePage(
  location: PublicationLocation,
  document: Document,
  size: ViewportSize,
  pageCount: number,
): number {
  const cfiPage = location.cfi ? pageFromCfi(location.cfi, document, size) : null;
  const requested = cfiPage ??
    (location.page === 'last' ? pageCount - 1 : (location.page ?? 0));
  return clamp(requested, 0, pageCount - 1);
}

/** Inject the shared column layout and theme variables into one spine document. */
export function applyReadingStyle(
  document: Document,
  size: ViewportSize,
  background: string,
  foreground: string,
  accent: string,
): void {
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
  let viewport = document.head.querySelector<HTMLMetaElement>('meta[name="viewport"]');
  if (!viewport) {
    viewport = document.createElement('meta');
    viewport.name = 'viewport';
    document.head.prepend(viewport);
  }
  viewport.content =
    'width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no';
}

/** Count horizontal columns, allowing a pixel of browser rounding tolerance. */
export function measurePageCount(document: Document, size: ViewportSize): number {
  const width = Math.max(
    document.documentElement.scrollWidth,
    document.body?.scrollWidth ?? 0,
  );
  return Math.max(1, Math.ceil((width - 1) / size.width));
}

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
    return null;
  }
}

/** Create a stable locator from visible text, a visual element, or the body. */
export function locatorForPage(
  book: Book,
  sectionIndex: number,
  page: number,
  document: Document,
  size: ViewportSize,
): string {
  const section = book.spine.get(sectionIndex);
  if (!section?.cfiBase) return `epubcfi(/6/${(sectionIndex + 1) * 2}!)`;

  const pageLeft = page * size.width;
  const textRange = findPageTextRange(document, pageLeft, size.width);
  if (textRange) return new EpubCFI(textRange, section.cfiBase).toString();

  const visual = Array.from(
    document.body.querySelectorAll('img,svg,video,figure'),
  ).find((element) => {
    const rect = element.getBoundingClientRect();
    return rect.right > pageLeft + 1 && rect.left < pageLeft + size.width;
  });
  if (visual) return new EpubCFI(visual, section.cfiBase).toString();
  return new EpubCFI(document.body, section.cfiBase).toString();
}

function findPageTextRange(
  document: Document,
  pageLeft: number,
  width: number,
): Range | null {
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
    acceptNode: (node) => node.textContent?.trim()
      ? NodeFilter.FILTER_ACCEPT
      : NodeFilter.FILTER_REJECT,
  });
  let node: Node | null;
  while ((node = walker.nextNode())) {
    const range = document.createRange();
    range.selectNodeContents(node);
    if (Array.from(range.getClientRects()).some(
      rect => rect.right > pageLeft + 1 && rect.left < pageLeft + width,
    )) return rangeAtPageStart(document, node, pageLeft);
  }
  return null;
}

/** Locate the first character reaching a page with logarithmic range probes. */
function rangeAtPageStart(document: Document, node: Node, pageLeft: number): Range {
  const textLength = node.textContent?.length ?? 0;
  let low = 0;
  let high = Math.max(0, textLength - 1);
  while (low < high) {
    const middle = Math.floor((low + high) / 2);
    const probe = document.createRange();
    probe.setStart(node, middle);
    probe.setEnd(node, Math.min(textLength, middle + 1));
    if (probe.getBoundingClientRect().right <= pageLeft + 1) low = middle + 1;
    else high = middle;
  }
  const result = document.createRange();
  result.setStart(node, low);
  result.collapse(true);
  return result;
}

/** Wait for images, fonts, and two rendering frames before measuring layout. */
export async function waitForResources(document: Document): Promise<void> {
  await Promise.allSettled(Array.from(document.images).map(image => image.decode()));
  await document.fonts?.ready;
  await new Promise<void>(resolve =>
    requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
  );
}
