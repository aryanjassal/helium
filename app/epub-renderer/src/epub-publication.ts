import { EpubCFI, type Book } from "@likecoin/epub-ts";
import { debugLog } from "./debug";
import {
  loadFrame,
  type Publication,
  type PublicationLocation,
  type ReaderInput,
  type RenderedPage,
  type ViewportSize,
} from "./reader-viewport";

export class EpubPublication implements Publication {
  private readonly sectionHtml = new Map<number, Promise<string>>();

  constructor(
    private readonly book: Book,
    private readonly background: string,
    private readonly foreground: string,
    private readonly accent: string,
  ) {}

  async render(
    frame: HTMLIFrameElement,
    location: PublicationLocation,
    size: ViewportSize,
    input: ReaderInput,
  ): Promise<RenderedPage> {
    const sectionIndex = clamp(location.section, 0, this.book.spine.length - 1);
    await loadFrame(frame, await this.renderSection(sectionIndex));
    const childDocument = frame.contentDocument;
    if (!childDocument) throw new Error(`Unable to access spine section ${sectionIndex}`);

    applyReadingStyle(childDocument, size, this.background, this.foreground, this.accent);
    await waitForResources(childDocument);

    const pageCount = measurePageCount(childDocument, size);
    const cfiPage = location.cfi ? pageFromCfi(location.cfi, childDocument, size) : null;
    const requested = cfiPage ?? (location.page === "last" ? pageCount - 1 : location.page ?? 0);
    const page = clamp(requested, 0, pageCount - 1);
    const locator = locatorForPage(this.book, sectionIndex, page, childDocument, size);

    childDocument.body.style.transformOrigin = "top left";
    childDocument.body.style.transform = `translate3d(${-page * size.width}px,0,0)`;
    installReaderInput(childDocument, input);

    debugLog("publication-page-rendered", { section: sectionIndex, page, pageCount, locator });
    return {
      section: sectionIndex,
      page,
      pageCount,
      locator,
      progress: this.book.locations.percentageFromCfi(locator) ?? 0,
    };
  }

  adjacent(page: RenderedPage, direction: "forward" | "backward"): PublicationLocation | null {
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
      rendered = section.render(this.book.load.bind(this.book));
      this.sectionHtml.set(index, rendered);
    }
    return rendered;
  }
}

function applyReadingStyle(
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
  viewport.content = "width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no";

  const style = document.createElement("style");
  style.dataset.helium = "reader";
  style.textContent = `
    :root { color-scheme: light dark; background:${background} !important; color:${foreground}; }
    html {
      width:${size.width}px !important;
      height:${size.height}px !important;
      margin:0 !important;
      overflow:hidden !important;
      touch-action:pan-y pinch-zoom !important;
    }
    body {
      --helium-gutter:clamp(18px,5vw,30px);
      display:block !important;
      width:${size.width}px !important;
      height:${size.height}px !important;
      margin:0 !important;
      padding:var(--helium-gutter) !important;
      box-sizing:border-box !important;
      overflow:visible !important;
      column-width:calc(100vw - var(--helium-gutter) - var(--helium-gutter)) !important;
      column-gap:calc(var(--helium-gutter) + var(--helium-gutter)) !important;
      column-fill:auto !important;
      background:${background} !important;
      color:${foreground} !important;
      transform-origin:top left;
      transition:none;
      -webkit-user-select:text;
      user-select:text;
      touch-action:pan-y pinch-zoom !important;
    }
    a { color:${accent} !important; }
    img, svg, video { max-width:100% !important; max-height:calc(100vh - var(--helium-gutter) - var(--helium-gutter)) !important; object-fit:contain; break-inside:avoid; }
    pre, table { max-width:100%; overflow-wrap:anywhere; }
  `;
  document.head.append(style);
}

function measurePageCount(document: Document, size: ViewportSize): number {
  const width = Math.max(document.documentElement.scrollWidth, document.body?.scrollWidth ?? 0);
  return Math.max(1, Math.ceil((width - 1) / size.width));
}

function pageFromCfi(cfi: string, document: Document, size: ViewportSize): number | null {
  try {
    const range = new EpubCFI(cfi).toRange(document);
    if (!range) return null;
    return Math.max(0, Math.floor(Math.max(0, range.getBoundingClientRect().left) / size.width));
  } catch {
    return null;
  }
}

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
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
    acceptNode: (node) => node.textContent?.trim() ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT,
  });
  let node: Node | null;
  while ((node = walker.nextNode())) {
    const range = document.createRange();
    range.selectNodeContents(node);
    const rects = Array.from(range.getClientRects());
    if (rects.some((rect) => rect.right > pageLeft + 1 && rect.left < pageLeft + size.width)) {
      return new EpubCFI(rangeAtPageStart(document, node, pageLeft), section.cfiBase).toString();
    }
  }
  const visual = Array.from(document.body.querySelectorAll("img,svg,video,figure"))
    .find((element) => {
      const rect = element.getBoundingClientRect();
      return rect.right > pageLeft + 1 && rect.left < pageLeft + size.width;
    });
  if (visual) return new EpubCFI(visual, section.cfiBase).toString();
  return new EpubCFI(document.body, section.cfiBase).toString();
}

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

function installReaderInput(document: Document, input: ReaderInput): void {
  let startX = 0;
  let startY = 0;
  let startedAt = 0;
  let moved = false;
  let lastX = 0;
  let lastTime = 0;
  let velocityX = 0;
  document.addEventListener("pointerdown", (event) => {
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
  }, { passive: true });
  document.addEventListener("pointermove", (event) => {
    const dx = event.screenX - startX;
    const dy = event.screenY - startY;
    const now = performance.now();
    const elapsedSinceSample = now - lastTime;
    if (elapsedSinceSample > 0) {
      const instantaneousVelocity = (event.screenX - lastX) / elapsedSinceSample;
      velocityX = velocityX * 0.55 + instantaneousVelocity * 0.45;
      lastX = event.screenX;
      lastTime = now;
    }
    moved ||= Math.abs(dx) > 12 || Math.abs(dy) > 12;
    if (Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.15) {
      event.preventDefault();
      input.drag(dx);
    }
  }, { passive: false });
  document.addEventListener("pointerup", (event) => {
    const selection = document.getSelection();
    if (selection && !selection.isCollapsed) {
      input.cancel();
      return;
    }
    const dx = event.screenX - startX;
    const dy = event.screenY - startY;
    const elapsed = performance.now() - startedAt;
    if (moved && Math.abs(dx) > Math.abs(dy) * 1.15) {
      const finalElapsed = performance.now() - lastTime;
      if (finalElapsed > 0 && finalElapsed < 80) {
        velocityX = velocityX * 0.7 + ((event.screenX - lastX) / finalElapsed) * 0.3;
      }
      input.release(dx, velocityX);
      return;
    }
    if (moved || elapsed > 450 || (event.target as Element | null)?.closest("a,button,input,textarea,select")) return;
    const screenWidth = document.defaultView?.screen.width || document.documentElement.clientWidth;
    if (event.screenX < screenWidth / 3) input.action("backward");
    else if (event.screenX > screenWidth * 2 / 3) input.action("forward");
    else input.action("toggle-controls");
  }, { passive: true });
  document.addEventListener("pointercancel", input.cancel, { passive: true });
}

async function waitForResources(document: Document): Promise<void> {
  await Promise.allSettled(Array.from(document.images).map((image) => image.decode()));
  await document.fonts?.ready;
  await new Promise<void>((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
}

function clamp(value: number, minimum: number, maximum: number): number {
  return Math.max(minimum, Math.min(value, maximum));
}
