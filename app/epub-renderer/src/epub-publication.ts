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

import bookCss from './styles/book.css?raw';
import publicationLayoutCss from './styles/publication-layout.css?raw';

const DRAG_THRESHOLD_PX = 12;
const HORIZONTAL_DRAG_RATIO = 1.15;
const MAX_TAP_DURATION_MS = 450;
const RELEASE_VELOCITY_WINDOW_MS = 80;

export class EpubPublication implements Publication {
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
      this.background,
      this.foreground,
      this.accent,
    );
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
  if (!section?.cfiBase) return `epubcfi(/6/${(sectionIndex + 1) * 2}!)`;
  const pageLeft = page * size.width;
  const textRange = findPageTextRange(document, pageLeft, size.width);
  if (textRange) return new EpubCFI(textRange, section.cfiBase).toString();
  // Image-only pages still need a stable locator; empty pages fall back to the body.
  const visual = Array.from(
    document.body.querySelectorAll('img,svg,video,figure'),
  ).find((element) => {
    const rect = element.getBoundingClientRect();
    return rect.right > pageLeft + 1 && rect.left < pageLeft + size.width;
  });
  if (visual) return new EpubCFI(visual, section.cfiBase).toString();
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
    if (probe.getBoundingClientRect().right <= pageLeft + 1) low = middle + 1;
    else high = middle;
  }
  const result = document.createRange();
  result.setStart(node, low);
  result.collapse(true);
  return result;
}

/** Listeners belong to the current iframe document and disappear when srcdoc is replaced. */
function installReaderInput(document: Document, input: ReaderInput): void {
  const handlers = createPointerHandlers(document, input);
  document.addEventListener('pointerdown', handlers.onPointerDown, {
    passive: true,
  });
  // Horizontal drags suppress native scrolling; other gestures retain browser behavior.
  document.addEventListener('pointermove', handlers.onPointerMove, {
    passive: false,
  });
  document.addEventListener('pointerup', handlers.onPointerUp, {
    passive: true,
  });
  document.addEventListener('pointercancel', input.cancel, { passive: true });
}

/** Keep gesture position, timing, and smoothed velocity together for one chapter document. */
function createPointerHandlers(document: Document, input: ReaderInput) {
  let startX = 0;
  let startY = 0;
  let startedAt = 0;
  let moved = false;
  let lastX = 0;
  let lastTime = 0;
  let velocityX = 0;

  /** Start a gesture and reset its movement and velocity history. */
  const onPointerDown = (event: PointerEvent): void => {
    if (event.button !== 0) return;
    // Screen coordinates remain stable while the containing iframe moves.
    // clientX/clientY are iframe-relative and create a feedback loop here.
    startX = event.screenX;
    startY = event.screenY;
    startedAt = performance.now();
    lastX = event.screenX;
    lastTime = startedAt;
    velocityX = 0;
    moved = false;
  };

  /** Update drag velocity and hand predominantly horizontal movement to the carousel. */
  const onPointerMove = (event: PointerEvent): void => {
    const dx = event.screenX - startX;
    const dy = event.screenY - startY;
    const now = performance.now();
    const elapsedSinceSample = now - lastTime;
    if (elapsedSinceSample > 0) {
      const instantaneousVelocity =
        (event.screenX - lastX) / elapsedSinceSample;
      velocityX = velocityX * 0.55 + instantaneousVelocity * 0.45;
      lastX = event.screenX;
      lastTime = now;
    }
    moved ||=
      Math.abs(dx) > DRAG_THRESHOLD_PX || Math.abs(dy) > DRAG_THRESHOLD_PX;
    if (
      Math.abs(dx) > DRAG_THRESHOLD_PX &&
      Math.abs(dx) > Math.abs(dy) * HORIZONTAL_DRAG_RATIO
    ) {
      event.preventDefault();
      input.drag(dx);
    }
  };

  /** Finish a swipe or dispatch a short tap, leaving selection and interactive elements alone. */
  const onPointerUp = (event: PointerEvent): void => {
    const selection = document.getSelection();
    if (selection && !selection.isCollapsed) {
      input.cancel();
      return;
    }
    const dx = event.screenX - startX;
    const dy = event.screenY - startY;
    const elapsed = performance.now() - startedAt;
    if (moved && Math.abs(dx) > Math.abs(dy) * HORIZONTAL_DRAG_RATIO) {
      const finalElapsed = performance.now() - lastTime;
      if (finalElapsed > 0 && finalElapsed < RELEASE_VELOCITY_WINDOW_MS) {
        velocityX =
          velocityX * 0.7 + ((event.screenX - lastX) / finalElapsed) * 0.3;
      }
      input.release(dx, velocityX);
      return;
    }
    if (
      moved ||
      elapsed > MAX_TAP_DURATION_MS ||
      (event.target as Element | null)?.closest(
        'a,button,input,textarea,select',
      )
    )
      return;
    /** Map the left, middle, and right screen thirds to previous page, controls, and next page. */
    dispatchTap(document, input, event.screenX);
  };

  return { onPointerDown, onPointerMove, onPointerUp };
}

function dispatchTap(
  document: Document,
  input: ReaderInput,
  screenX: number,
): void {
  const screenWidth =
    document.defaultView?.screen.width || document.documentElement.clientWidth;
  if (screenX < screenWidth / 3) input.action('backward');
  else if (screenX > (screenWidth * 2) / 3) input.action('forward');
  else input.action('toggle-controls');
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
