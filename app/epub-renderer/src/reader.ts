import type { Book } from "@likecoin/epub-ts";
import type { PagePosition, ViewportSize} fro "./page-carousel";

import ePub, { EpubCFI } from "@likecoin/epub-ts";
import { debugLog } from "./debug";
import { errorCode } from "./errors";
import { EpubPageSource } from "./epub-page-source";
import { PageCarousel } from "./page-carousel";

let carousel: PageCarousel | null = null;
let activeBook: Book | null = null;
let currentBackground = "#121212";

export async function openBook(
  url: string,
  locator: string | null,
  background = "#121212",
  foreground = "#f2f0f4",
  accent = "#b69df8",
): Promise<void> {
  closeBook();
  currentBackground = background;
  try {
    const size = applyMeasuredLayout();
    activeBook = ePub(await loadBookBytes(url));
    await activeBook.opened;
    await activeBook.replacementsReady;

    const source = new EpubPageSource(activeBook, background, foreground, accent);
    await source.prepare(size);
    carousel = new PageCarousel(requireViewer(), size, source);
    await carousel.initialize(parseLocator(locator));
    window.HeliumReader?.onBookReady();
  } catch (error) {
    debugLog("open-book-error", error instanceof Error ? error.stack ?? error.message : error);
    window.HeliumReader?.onReaderError(
      errorCode(error),
      error instanceof Error ? error.message : String(error),
    );
  }
}

async function loadBookBytes(url: string): Promise<ArrayBuffer> {
  try {
    const response = await fetch(url, { cache: "no-store" });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    return await response.arrayBuffer();
  } catch (fetchError) {
    debugLog("book-fetch-fallback", fetchError instanceof Error ? fetchError.message : fetchError);
    return await new Promise<ArrayBuffer>((resolve, reject) => {
      const request = new XMLHttpRequest();
      request.open("GET", url, true);
      request.responseType = "arraybuffer";
      request.onload = () => {
        if (request.status >= 200 && request.status < 300 && request.response instanceof ArrayBuffer) {
          resolve(request.response);
        } else {
          reject(new Error(`Failed to load EPUB: HTTP ${request.status}`));
        }
      };
      request.onerror = () => reject(new Error("Failed to load EPUB through the WebView asset loader"));
      request.send();
    });
  }
}

export async function nextPage(): Promise<void> {
  await carousel?.next();
}

export async function previousPage(): Promise<void> {
  await carousel?.previous();
}

export function resizeReader(): void {
  carousel?.resize(applyMeasuredLayout());
}

export function closeBook(): void {
  carousel?.destroy();
  carousel = null;
  activeBook?.destroy();
  activeBook = null;
  document.getElementById("viewer")?.replaceChildren();
}

function parseLocator(locator: string | null): PagePosition {
  const direct = locator?.match(/^helium:(\d+):(\d+)$/);
  if (direct) return { section: Number(direct[1]), page: Number(direct[2]) };
  if (locator?.startsWith("epubcfi(")) {
    try {
      return { section: new EpubCFI(locator).spinePos, page: 0, cfi: locator };
    } catch {
      // Invalid or stale CFI: open the first spine section.
    }
  }
  return { section: 0, page: 0 };
}

export function showDiagnosticPattern(
  background: string,
  foreground: string,
  accent: string,
): void {
  void openBook("", null, background, foreground, accent);
}

function applyMeasuredLayout(): ViewportSize {
  const size = {
    width: Math.max(1, Math.round(window.innerWidth)),
    height: Math.max(1, Math.round(window.innerHeight)),
  };
  const css = measuredBoxCss(size, currentBackground);
  document.documentElement.style.cssText = css;
  document.body.style.cssText = css;
  requireViewer().style.cssText = css;
  return size;
}

function measuredBoxCss(size: ViewportSize, background: string): string {
  return `display:block;position:absolute;left:0;top:0;width:${size.width}px;height:${size.height}px;margin:0;padding:0;border:0;overflow:hidden;background:${background};visibility:visible;opacity:1`;
}

function requireViewer(): HTMLElement {
  const viewer = document.getElementById("viewer");
  if (!viewer) throw new Error("The carousel viewer surface is missing");
  return viewer;
}
