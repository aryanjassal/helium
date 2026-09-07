import type { Book } from '@likecoin/epub-ts';
import type { PublicationLocation, ViewportSize } from './reader-viewport';

import ePub, { EpubCFI } from '@likecoin/epub-ts';
import { debugLog } from './debug';
import { errorCode } from './errors';
import { EpubPublication } from './epub-publication';
import { ReaderViewport } from './reader-viewport';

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
let activeBook: Book | null = null;
let currentBackground = DEFAULT_TEXT_COLOR;

/**
 * Loads an EPUB into a browser-based reader.
 *
 * Measures the current viewport, downloads and opens the EPUB, generates
 * navigation locations, and wires the {@link ReaderViewport} to the viewer
 * element. Any failure is swallowed and reported through the native bridge via
 * {@link onReaderError}; this function never throws.
 */
export async function openBook(
  url: string,
  locator: string | null,
  background: string = DEFAULT_TEXT_COLOR,
  foreground: string = DEFAULT_FOREGROUND_COLOR,
  accent: string = DEFAULT_ACCENT_COLOR,
): Promise<void> {
  closeBook();
  currentBackground = background;

  try {
    const size = applyMeasuredLayout();
    const book = await openEpub(url);
    activeBook = book;

    // Await the book's lifecycle promises so the book is fully open, its
    // replacements have been applied, and navigation locations have been
    // generated before the viewport tries to render anything.
    await book.opened;
    await book.replacementsReady;
    await book.locations.generate(1000);

    const publication = new EpubPublication(
      book,
      background,
      foreground,
      accent,
    );
    readerViewport = new ReaderViewport(requireViewer(), size, publication);
    await readerViewport.open(parseLocator(locator));

    window.HeliumReader?.onBookReady();
  } catch (error) {
    debugLog(
      'open-book-error',
      error instanceof Error ? (error.stack ?? error.message) : error,
    );
    reportReaderError(error);
  }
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
