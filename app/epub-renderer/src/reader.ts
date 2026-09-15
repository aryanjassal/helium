import type { ReadingStyle } from './epub-publication';
import type { Book } from '@likecoin/epub-ts';
import type { PublicationLocation, ViewportSize } from './reader-viewport';

import ePub, { EpubCFI } from '@likecoin/epub-ts';
import { debugLog } from './debug';
import { errorCode } from './errors';
import { EpubPublication } from './epub-publication';
import { ReaderViewport } from './reader-viewport';
import { loadLocations, saveLocations } from './reader-cache';

// Default theme colours used when the native side does not pass its own.
// Kept here (rather than as defaults on `openBook`) so the defaults are
// defined in one place.
const DEFAULT_TEXT_COLOR = '#121212';
const DEFAULT_FOREGROUND_COLOR = '#f2f0f4';
const DEFAULT_ACCENT_COLOR = '#b69df8';

// The carousel viewer surface is identified by this DOM id.
const VIEWER_ELEMENT_ID = 'viewer';

// Request cache policy applied when downloading the EPUB over the network.
const FETCH_CACHE_POLICY = 'no-store';

// The renderer is a singleton: only one book can be open at a time, so the
// book, its viewport, and the active background colour are module-level
// singletons.
let readerViewport: ReaderViewport | null = null;
let activePublication: EpubPublication | null = null;
let activeBook: Book | null = null;
let requestedStyle = '';
let openGeneration = 0;
let currentBackground = DEFAULT_TEXT_COLOR;

/**
 * Loads an EPUB into a browser-based reader.
 *
 * Measures the current viewport, downloads and opens the EPUB, and wires the
 * requested chapter to the {@link ReaderViewport}. Whole-book pagination and
 * navigation locations continue in the background after the reader is ready.
 */
export async function openBook(
  url: string,
  locator: string | null,
  background: string = DEFAULT_TEXT_COLOR,
  foreground: string = DEFAULT_FOREGROUND_COLOR,
  accent: string = DEFAULT_ACCENT_COLOR,
  style?: ReadingStyle,
  cacheKey?: string,
  initialProgress = 0,
  backgroundPagination = true,
): Promise<void> {
  closeBook();
  const generation = openGeneration;
  requestedStyle = JSON.stringify(style);
  currentBackground = style?.background ?? background;

  try {
    const size = applyMeasuredLayout();
    const book = await openEpub(url);
    if (generation !== openGeneration) { book.destroy(); return; }
    activeBook = book;

    // Opening and resource replacement are required by section rendering.
    // Whole-book pagination and location generation must not block first paint.
    await book.opened;
    await book.replacementsReady;
    const cachedLocations = loadLocations(cacheKey);
    let locationsReady = false;
    if (cachedLocations) {
      try {
        book.locations.load(cachedLocations);
        locationsReady = true;
      }
      catch { /* A stale cache is replaced by background generation below. */ }
    }

    if (generation !== openGeneration) return;
    const publication = new EpubPublication(
      book,
      background,
      foreground,
      accent,
      cacheKey,
      initialProgress,
    );
    if (style) publication.setStyle(style);
    activePublication = publication;
    readerViewport = new ReaderViewport(
      requireViewer(),
      size,
      publication,
      backgroundPagination,
    );
    await readerViewport.open(parseLocator(locator));

    if (generation === openGeneration) {
      window.HeliumReader?.onBookReady();
      if (backgroundPagination && !locationsReady)
        scheduleLocationGeneration(book, cacheKey, generation);
    }
  } catch (error) {
    if (generation !== openGeneration) return;
    debugLog(
      'open-book-error',
      error instanceof Error ? (error.stack ?? error.message) : error,
    );
    reportReaderError(error);
  }
}

/** Generate the stable progress map only after the first page has been shown. */
function scheduleLocationGeneration(
  book: Book,
  cacheKey: string | undefined,
  generation: number,
): void {
  const generate = (): void => {
    if (generation !== openGeneration) return;
    void book.locations.generate(1000).then(() => {
      if (generation === openGeneration) saveLocations(cacheKey, book.locations.save());
    }).catch(error => debugLog('locations-cache-error', String(error)));
  };
  if ('requestIdleCallback' in window) window.requestIdleCallback(generate, { timeout: 1000 });
  else globalThis.setTimeout(generate, 0);
}

/**
 * Loads an EPUB over the network and opens it, returning the ready book.
 *
 * Prefers the Fetch API and falls back to `XMLHttpRequest` (needed in some
 * WebView asset loaders where `fetch` is unavailable) before surfacing a
 * friendly error.
 */
async function openEpub(url: string): Promise<ReturnType<typeof ePub>> {
  const bytes = await loadBookBytes(url);
  return ePub(bytes);
}

/**
 * Fetches an EPUB as raw bytes, preferring `fetch` and falling back to an
 * `XMLHttpRequest`. The fallback preserves the original error messages so that
 * {@link errorCode} maps failures to the correct native error codes.
 */
async function loadBookBytes(url: string): Promise<ArrayBuffer> {
  try {
    const response = await fetch(url, { cache: FETCH_CACHE_POLICY });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    return await response.arrayBuffer();
  } catch (fetchError) {
    debugLog(
      'book-fetch-fallback',
      fetchError instanceof Error ? fetchError.message : fetchError,
    );

    // Re-throw whichever XHR failure surfaced so the original message (and thus
    // its error-code mapping in `errorCode`) is preserved for the native side.
    return await loadBookBytesViaXHR(url);
  }
}

/**
 * Downloads an EPUB using `XMLHttpRequest`, used when `fetch` is unavailable.
 * Resolves with the response bytes and rejects with a descriptive error.
 */
function loadBookBytesViaXHR(url: string): Promise<ArrayBuffer> {
  return new Promise<ArrayBuffer>((resolve, reject) => {
    const request = new XMLHttpRequest();
    request.open('GET', url, true);
    request.responseType = 'arraybuffer';
    request.onload = () => {
      if (isSuccessfulArrayBufferResponse(request)) {
        resolve(request.response);
      } else {
        reject(new Error(`Failed to load EPUB: HTTP ${request.status}`));
      }
    };
    request.onerror = () =>
      reject(new Error('Failed to load EPUB through the WebView asset loader'));
    request.send();
  });
}

/**
 * True when an `XMLHttpRequest` succeeded with a usable `ArrayBuffer` body.
 */
function isSuccessfulArrayBufferResponse(
  request: XMLHttpRequest,
): request is XMLHttpRequest & { response: ArrayBuffer } {
  return (
    request.status >= 200 &&
    request.status < 300 &&
    request.response instanceof ArrayBuffer
  );
}

/**
 * Turns the next page in the current book, if one is open. No-op otherwise.
 */
export async function nextPage(): Promise<void> {
  await readerViewport?.next();
}

/**
 * Turns to the previous page in the current book, if one is open. No-op
 * otherwise.
 */
export async function previousPage(): Promise<void> {
  await readerViewport?.previous();
}

/**
 * Sets the held playback direction for audio, or clears it when `null` is
 * passed. No-op when no book is open.
 */
export function setVolumeDirection(
  direction: 'forward' | 'backward' | null,
): void {
  readerViewport?.setHeldDirection(direction);
}

export function setPageAnimation(animation: 'slide' | 'curl'): void {
  readerViewport?.setPageAnimation(animation);
}

export function commitCurl(direction: 'forward' | 'backward'): void {
  readerViewport?.commitCurl(direction);
}

export function cancelCurl(): void {
  readerViewport?.cancelCurl();
}

/** Prepare a stationary staging WebView and correlate its native capture request. */
export async function prepareStagingPage(
  pageNumber: number,
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareSnapshotPage(pageNumber);
    if (!page) throw new Error('Staging reader is not ready');
    const preparedPage = activePublication?.pagePosition(page).current ?? pageNumber;
    window.HeliumReader?.onStagingPageReady?.(
      requestId,
      generation,
      preparedPage,
    );
  } catch (error) {
    window.HeliumReader?.onStagingPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

/** Prepare one viewport-local page and return its immutable publication identity. */
export async function prepareBitmapPage(
  pageNumber: number,
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareSnapshotPage(pageNumber);
    if (!page || !activePublication) throw new Error('Bitmap worker is not ready');
    publishBitmapPage(page, requestId, generation);
  } catch (error) {
    window.HeliumReader?.onBitmapPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

export async function prepareCurrentBitmapPage(
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareCurrentBitmapPage();
    if (!page || !activePublication) throw new Error('Bitmap worker is not ready');
    publishBitmapPage(page, requestId, generation);
  } catch (error) {
    window.HeliumReader?.onBitmapPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

export async function prepareAdjacentBitmapPage(
  anchorLocator: string,
  direction: 'forward' | 'backward',
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareAdjacentBitmapPage(
      parseLocator(anchorLocator),
      direction,
    );
    if (!page || !activePublication) throw new Error('Adjacent bitmap page is unavailable');
    publishBitmapPage(page, requestId, generation);
  } catch (error) {
    window.HeliumReader?.onBitmapPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

export async function prepareBitmapLocation(
  locator: string,
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareBitmapLocation(parseLocator(locator));
    if (!page || !activePublication) throw new Error('Bitmap location is unavailable');
    publishBitmapPage(page, requestId, generation);
  } catch (error) {
    window.HeliumReader?.onBitmapPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

export async function prepareBitmapHref(
  sourceSection: number,
  href: string,
  requestId: number,
  generation: number,
): Promise<void> {
  try {
    const page = await readerViewport?.prepareBitmapHref(sourceSection, href);
    if (!page || !activePublication) throw new Error('EPUB link target is unavailable');
    publishBitmapPage(page, requestId, generation);
  } catch (error) {
    window.HeliumReader?.onBitmapPageError?.(
      requestId,
      generation,
      error instanceof Error ? error.message : String(error),
    );
  }
}

function publishBitmapPage(
  page: import('./reader-viewport').RenderedPage,
  requestId: number,
  generation: number,
): void {
  if (!activePublication) throw new Error('Bitmap publication is not ready');
  const position = activePublication.pagePosition(page);
  window.HeliumReader?.onBitmapPageReady?.(
    requestId,
    generation,
    JSON.stringify({
      pageNumber: position.current,
      totalPages: position.total,
      locator: page.locator,
      progress: page.progress,
      left: 0,
      top: 0,
      width: Math.max(1, Math.round(window.innerWidth)),
      height: Math.max(1, Math.round(window.innerHeight)),
      semantics: page.semantics,
    }),
  );
}

/**
 * Reapplies the measured layout to the viewer and resizes the viewport to match
 * the new window size.
 */
export function resizeReader(): void {
  readerViewport?.resize(applyMeasuredLayout());
}

/**
 * Tears down the current book and clears the viewer surface. Safe to call when
 * no book is open.
 */
export function closeBook(): void {
  openGeneration += 1;
  activePublication?.destroy();
  activePublication = null;
  readerViewport?.destroy();
  readerViewport = null;
  activeBook?.destroy();
  activeBook = null;
  document.getElementById(VIEWER_ELEMENT_ID)?.replaceChildren();
}

/**
 * Maps a locator string into a publication location.
 *
 * Accepts an EPUB CFI locator (parsed to its spine position); on any failure,
 * or when the locator is absent, falls back to the first spine section.
 */
function parseLocator(locator: string | null): PublicationLocation {
  if (locator?.startsWith('epubcfi(')) {
    try {
      return { section: new EpubCFI(locator).spinePos, page: 0, cfi: locator };
    } catch {
      // Invalid or stale CFI: open the first spine section.
    }
  }
  return { section: 0, page: 0 };
}

/**
 * Measures the current viewport and applies the layout styles to every surface
 * (document root, body, and the viewer element) so they stay in sync.
 */
function applyMeasuredLayout(): ViewportSize {
  const size = {
    width: Math.max(1, Math.round(window.innerWidth)),
    height: Math.max(1, Math.round(window.innerHeight)),
  };
  const variables = document.documentElement.style;
  variables.setProperty('--reader-width', `${size.width}px`);
  variables.setProperty('--reader-height', `${size.height}px`);
  variables.setProperty('--reader-background', currentBackground);
  return size;
}

/**
 * Returns the viewer DOM element, throwing if the carousel surface is missing
 * (which indicates the reader has not been initialised in the DOM yet).
 */
function requireViewer(): HTMLElement {
  const viewer = document.getElementById(VIEWER_ELEMENT_ID);
  if (!viewer) throw new Error('The carousel viewer surface is missing');
  return viewer;
}

/**
 * Maps an error to a native error code and reports it through the reader
 * bridge. Mirrors the public shape of the bridge's error callback so callers
 * can treat a renderer failure like a reader-level failure.
 */
function reportReaderError(error: unknown): void {
  window.HeliumReader?.onReaderError(
    errorCode(error),
    error instanceof Error ? error.message : String(error),
  );
}

/** Overview is a transform of the real pages, so opening controls never repaginates. */
export function setOverview(visible: boolean): void {
  if (readerViewport) readerViewport.setOverview(visible);
  else requireViewer().classList.toggle('reader-overview', visible);
}

export function setReadingStyle(style: ReadingStyle): void {
  const key = JSON.stringify(style);
  if (requestedStyle === key) return;
  requestedStyle = key;
  readerViewport?.configure(() => {
    activePublication?.setStyle(style);
    currentBackground = style.background;
    document.documentElement.style.setProperty('--reader-background', currentBackground);
  });
}

export function seekPage(page: number): void {
  if (!Number.isFinite(page)) return;
  readerViewport?.goTo(() => activePublication!.locationForPage(page));
}

export function scrubPage(page: number, finished = false): void {
  readerViewport?.scrubTo(page, finished);
}
