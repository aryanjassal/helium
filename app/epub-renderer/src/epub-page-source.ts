import { EpubCFI, type Book } from "@likecoin/epub-ts";
import { debugLog } from "./debug";
import type { LoadedPage, PagePosition, PageProvider, ViewportSize } from "./page-carousel";

export class EpubPageSource implements PageProvider {
  private sectionHtml = new Map<number, Promise<string>>();
  private pageCounts: number[] = [];
  private sectionStarts: number[] = [];
  private totalPages = 0;
  private preparedSize = "";

  constructor(
    private book: Book,
    private background: string,
    private foreground: string,
    private accent: string,
  ) {}

  async prepare(size: ViewportSize): Promise<void> {
    const sizeKey = `${size.width}x${size.height}`;
    if (this.preparedSize === sizeKey && this.totalPages > 0) return;
    const frame = createMeasurementFrame(size);
    document.body.append(frame);
    try {
      const counts: number[] = [];
      for (let section = 0; section < this.book.spine.length; section += 1) {
        frame.srcdoc = await this.renderSection(section);
        await waitForLoad(frame);
        const childDocument = frame.contentDocument;
        if (!childDocument) throw new Error(`Unable to measure spine section ${section}`);
        applyPagination(childDocument, size, this.background, this.foreground, this.accent);
        await waitForResources(childDocument);
        counts.push(measurePageCount(childDocument, size));
      }
      this.pageCounts = counts;
      this.sectionStarts = [];
      this.totalPages = counts.reduce((total, count, section) => {
        this.sectionStarts[section] = total;
        return total + count;
      }, 0);
      this.preparedSize = sizeKey;
      debugLog("pagination-map-ready", {
        viewport: size,
        sectionPageCounts: this.pageCounts,
        totalPages: this.totalPages,
      });
    } finally {
      frame.remove();
    }
  }

  async load(frame: HTMLIFrameElement, position: PagePosition, size: ViewportSize): Promise<LoadedPage> {
    const sectionIndex = Math.max(0, Math.min(position.section, this.book.spine.length - 1));
    frame.srcdoc = await this.renderSection(sectionIndex);
    await waitForLoad(frame);
    const document = frame.contentDocument;
    const childWindow = frame.contentWindow;
    if (!document || !childWindow) throw new Error(`Unable to access spine section ${sectionIndex}`);

    applyPagination(document, size, this.background, this.foreground, this.accent);
    await waitForResources(document);
    const scrollWidth = Math.max(document.documentElement.scrollWidth, document.body?.scrollWidth ?? 0);
    const pageCount = measurePageCount(document, size);
    const cfiPage = position.cfi ? pageFromCfi(position.cfi, document, size) : null;
    const requestedPage = cfiPage ?? (position.page === "last" ? pageCount - 1 : position.page);
    const page = Math.max(0, Math.min(requestedPage, pageCount - 1));
    childWindow.scrollTo(0, 0);
    document.body.style.transformOrigin = "top left";
    document.body.style.transform = `translate3d(${-page * size.width}px, 0, 0)`;
    document.body.style.transition = "none";

    debugLog("epub-slot-laid-out", {
      section: sectionIndex,
      page,
      pageCount,
      iframeViewport: { width: childWindow.innerWidth, height: childWindow.innerHeight },
      scrollWidth,
      scrollLeft: childWindow.scrollX,
      bodyTransform: childWindow.getComputedStyle(document.body).transform,
      bodyColumnWidth: childWindow.getComputedStyle(document.body).columnWidth,
      bodyColumnGap: childWindow.getComputedStyle(document.body).columnGap,
    });

    const globalPage = (this.sectionStarts[sectionIndex] ?? 0) + page + 1;
    const totalPages = Math.max(1, this.totalPages || this.pageCounts.reduce((sum, count) => sum + count, 0));
    return {
      section: sectionIndex,
      page,
      pageCount,
      globalPage,
      totalPages,
      locator: `helium:${sectionIndex}:${page}`,
      progress: Math.min(1, globalPage / totalPages),
    };
  }

  adjacent(page: LoadedPage, direction: "forward" | "backward"): PagePosition | null {
    if (direction === "forward") {
      if (page.page + 1 < page.pageCount) return { section: page.section, page: page.page + 1 };
      return page.section + 1 < this.book.spine.length ? { section: page.section + 1, page: 0 } : null;
    }
    if (page.page > 0) return { section: page.section, page: page.page - 1 };
    return page.section > 0 ? { section: page.section - 1, page: "last" } : null;
  }

  private renderSection(index: number): Promise<string> {
    let rendered = this.sectionHtml.get(index);
    if (!rendered) {
      const section = this.book.spine.get(index);
      if (!section) return Promise.reject(new Error(`Missing EPUB spine section ${index}`));
      // Section hrefs point inside the EPUB archive. book.load() resolves and
      // reads those paths from the ZIP; book.request() would incorrectly send
      // them to the WebView network stack.
      rendered = section.render(this.book.load.bind(this.book));
      this.sectionHtml.set(index, rendered);
    }
    return rendered;
  }
}

function measurePageCount(document: Document, size: ViewportSize): number {
  const scrollWidth = Math.max(document.documentElement.scrollWidth, document.body?.scrollWidth ?? 0);
  return Math.max(1, Math.ceil(scrollWidth / size.width));
}

function pageFromCfi(cfi: string, document: Document, size: ViewportSize): number | null {
  try {
    const range = new EpubCFI(cfi).toRange(document);
    if (!range) return null;
    return Math.max(0, Math.floor(range.getBoundingClientRect().left / size.width));
  } catch {
    return null;
  }
}

function createMeasurementFrame(size: ViewportSize): HTMLIFrameElement {
  const frame = document.createElement("iframe");
  frame.setAttribute("sandbox", "allow-same-origin");
  frame.style.cssText = `position:fixed;left:${-size.width * 2}px;top:0;width:${size.width}px;height:${size.height}px;border:0;visibility:hidden`;
  frame.width = String(size.width);
  frame.height = String(size.height);
  return frame;
}

function applyPagination(
  document: Document,
  size: ViewportSize,
  background: string,
  foreground: string,
  accent: string,
): void {
  let viewport = document.head.querySelector<HTMLMetaElement>('meta[name="viewport"]');
  if (!viewport) {
    viewport = document.createElement("meta");
    viewport.name = "viewport";
    document.head.prepend(viewport);
  }
  viewport.content = "width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=1, user-scalable=no";

  const style = document.createElement("style");
  style.textContent = `
    html { width:${size.width}px !important; height:${size.height}px !important; margin:0 !important; overflow:hidden !important; background:${background} !important; color:${foreground} !important; }
    body {
      --helium-page-padding: clamp(1rem, 4vw, 1.75rem);
      display:block !important;
      width:${size.width}px !important;
      min-width:${size.width}px !important;
      max-width:${size.width}px !important;
      height:${size.height}px !important;
      min-height:${size.height}px !important;
      max-height:${size.height}px !important;
      margin:0 !important;
      padding-block:var(--helium-page-padding) !important;
      padding-inline:var(--helium-page-padding) !important;
      box-sizing:border-box !important;
      overflow:visible !important;
      column-count:auto !important;
      -webkit-column-count:auto !important;
      column-width:calc(100vw - var(--helium-page-padding) - var(--helium-page-padding)) !important;
      -webkit-column-width:calc(100vw - var(--helium-page-padding) - var(--helium-page-padding)) !important;
      column-gap:calc(var(--helium-page-padding) + var(--helium-page-padding)) !important;
      -webkit-column-gap:calc(var(--helium-page-padding) + var(--helium-page-padding)) !important;
      column-fill:auto !important;
      -webkit-column-fill:auto !important;
      background:${background} !important;
      color:${foreground} !important;
    }
    body * { color:${foreground} !important; }
    body a, body a * { color:${accent} !important; }
    img, svg { max-width:100% !important; max-height:calc(100vh - var(--helium-page-padding) - var(--helium-page-padding)) !important; object-fit:contain !important; }
  `;
  document.head.append(style);
  document.addEventListener("click", (event) => event.preventDefault());
}

async function waitForLoad(frame: HTMLIFrameElement): Promise<void> {
  await new Promise<void>((resolve, reject) => {
    const done = () => resolve();
    frame.addEventListener("load", done, { once: true });
    frame.addEventListener("error", () => reject(new Error("EPUB page iframe failed to load")), { once: true });
  });
}

async function waitForResources(document: Document): Promise<void> {
  await Promise.allSettled(Array.from(document.images).map((image) => image.decode()));
  await document.fonts?.ready;
  await new Promise<void>((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
}
