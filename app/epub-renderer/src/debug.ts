import type { Book, Rendition, Section } from "@likecoin/epub-ts";

interface PaintView {
  iframe?: HTMLIFrameElement;
  frame?: HTMLDivElement;
  document: Document;
  displayed: boolean;
  rendered: boolean;
  axis: string;
  writingMode: string;
  elementBounds: { width: number; height: number };
  _width: number | undefined;
  _height: number | undefined;
  _contentWidth: number | undefined;
  _contentHeight: number | undefined;
  width(): number;
  height(): number;
}

const chunkSize = 3000;
const contentLimit = 12000;

export function debugLog(label: string, value: unknown): void {
  let text: string;
  try {
    text = typeof value === "string" ? value : JSON.stringify(value, null, 2);
  } catch {
    text = String(value);
  }
  if (!text) text = "<empty>";
  for (let offset = 0; offset < text.length; offset += chunkSize) {
    const part = Math.floor(offset / chunkSize) + 1;
    const total = Math.ceil(text.length / chunkSize);
    console.debug(`[HeliumEpub] ${label} (${part}/${total})\n${text.slice(offset, offset + chunkSize)}`);
  }
}

export async function logParsedBook(book: Book): Promise<void> {
  debugLog("metadata", book.packaging.metadata);
  debugLog("book", {
    archived: book.archived,
    spineLength: book.spine.length,
    navigationLength: book.navigation.length,
    layout: book.packaging.metadata.layout,
    flow: book.packaging.metadata.flow,
    direction: book.packaging.metadata.direction,
  });
  debugLog("spine", book.spine.spineItems.map((section) => ({
    index: section.index,
    idref: section.idref,
    href: section.href,
    linear: section.linear,
    properties: section.properties,
    mediaType: section.mediaType,
  })));
  const manifestEntries = Object.entries(book.packaging.manifest);
  debugLog("image-resources", manifestEntries
    .filter(([, item]) => item.type.startsWith("image/"))
    .map(([id, item]) => ({ id, href: item.href, type: item.type, properties: item.properties })));
  debugLog("manifest-summary", {
    resourceCount: manifestEntries.length,
    imageCount: manifestEntries.filter(([, item]) => item.type.startsWith("image/")).length,
  });
  debugLog("table-of-contents", book.navigation.toc);

  for (const section of book.spine.spineItems.slice(0, 3)) {
    try {
      const html = await section.render(book.request);
      debugLog(
        `parsed-section index=${section.index} href=${section.href}`,
        html.slice(0, contentLimit) + (html.length > contentLimit ? "\n…[truncated]" : ""),
      );
      section.unload();
    } catch (error) {
      debugLog(`parsed-section-error index=${section.index}`, error);
    }
  }
}

export function logRendition(rendition: Rendition): void {
  rendition.on("started", () => debugLog("rendition-started", rendition.settings));
  rendition.on("displayed", (section) => debugLog("section-displayed", {
    index: section.index,
    href: section.href,
    outputLength: section.output?.length ?? 0,
  }));
  rendition.on("rendered", (section, view) => {
    debugLog("section-rendered", {
      index: section.index,
      href: section.href,
      output: section.output?.slice(0, contentLimit) ?? "<no serialized output>",
    });
    installImageDiagnostics(section, view);
    logPaintSnapshot("immediate", section, view);
    window.setTimeout(() => logPaintSnapshot("after-250ms", section, view), 250);
    window.setTimeout(() => logPaintSnapshot("after-1000ms", section, view), 1000);
  });
  rendition.on("displayerror", (error) => debugLog("display-error", error));
  rendition.on("layout", (layout, changed) => debugLog("layout", { layout, changed }));
  rendition.on("resized", (size, locator) => debugLog("resized", { size, locator }));
}

function rect(element: Element | undefined | null): Record<string, number> | null {
  if (!element) return null;
  const bounds = element.getBoundingClientRect();
  return {
    x: bounds.x,
    y: bounds.y,
    width: bounds.width,
    height: bounds.height,
    top: bounds.top,
    right: bounds.right,
    bottom: bounds.bottom,
    left: bounds.left,
  };
}

function selectedStyle(element: Element | undefined | null): Record<string, string> | null {
  if (!element) return null;
  const style = element.ownerDocument.defaultView?.getComputedStyle(element);
  if (!style) return null;
  return {
    display: style.display,
    visibility: style.visibility,
    opacity: style.opacity,
    position: style.position,
    overflow: style.overflow,
    width: style.width,
    height: style.height,
    color: style.color,
    backgroundColor: style.backgroundColor,
    objectFit: style.objectFit,
    transform: style.transform,
    columnWidth: style.columnWidth,
    columnCount: style.columnCount,
  };
}

function installImageDiagnostics(section: Section, view: PaintView): void {
  const images = Array.from(view.document?.images ?? []);
  images.forEach((image, index) => {
    image.addEventListener("load", () => {
      debugLog("image-load", imageSnapshot(section, image, index));
    }, { once: true });
    image.addEventListener("error", () => {
      debugLog("image-error", imageSnapshot(section, image, index));
    }, { once: true });

    if (image.currentSrc) {
      void fetch(image.currentSrc)
        .then(async (response) => {
          const blob = await response.blob();
          debugLog("image-resource-fetch", {
            sectionIndex: section.index,
            imageIndex: index,
            ok: response.ok,
            status: response.status,
            blobSize: blob.size,
            blobType: blob.type,
          });
        })
        .catch((error) => debugLog("image-resource-fetch-error", String(error)));
    }
  });
}

function imageSnapshot(section: Section, image: HTMLImageElement, index: number): object {
  return {
    sectionIndex: section.index,
    sectionHref: section.href,
    imageIndex: index,
    src: image.src,
    currentSrc: image.currentSrc,
    complete: image.complete,
    naturalWidth: image.naturalWidth,
    naturalHeight: image.naturalHeight,
    clientWidth: image.clientWidth,
    clientHeight: image.clientHeight,
    rect: rect(image),
    style: selectedStyle(image),
  };
}

function logPaintSnapshot(label: string, section: Section, view: PaintView): void {
  const iframe = view.iframe ?? view.frame;
  const document = view.document;
  if (!iframe || !document) {
    debugLog(`paint-snapshot-${label}`, { sectionIndex: section.index, missingDocument: true });
    return;
  }
  const body = document.body;
  const root = document.documentElement;
  const images = Array.from(document.images);
  const centerElement = document.elementFromPoint(
    Math.max(0, document.documentElement.clientWidth / 2),
    Math.max(0, document.documentElement.clientHeight / 2),
  );
  debugLog(`paint-snapshot-${label}`, {
    sectionIndex: section.index,
    sectionHref: section.href,
    view: {
      displayed: view.displayed,
      rendered: view.rendered,
      axis: view.axis,
      writingMode: view.writingMode,
      width: view.width(),
      height: view.height(),
      elementBounds: view.elementBounds,
      internalWidth: view._width,
      internalHeight: view._height,
      contentWidth: view._contentWidth,
      contentHeight: view._contentHeight,
    },
    iframe: {
      isConnected: iframe.isConnected,
      clientWidth: iframe.clientWidth,
      clientHeight: iframe.clientHeight,
      rect: rect(iframe),
      style: selectedStyle(iframe),
    },
    document: {
      visibilityState: document.visibilityState,
      clientWidth: root.clientWidth,
      clientHeight: root.clientHeight,
      scrollWidth: root.scrollWidth,
      scrollHeight: root.scrollHeight,
      rootRect: rect(root),
      rootStyle: selectedStyle(root),
      bodyRect: rect(body),
      bodyStyle: selectedStyle(body),
      bodyChildCount: body?.children.length ?? 0,
      centerElement: centerElement
        ? `${centerElement.tagName.toLowerCase()}#${centerElement.id}.${Array.from(centerElement.classList).join(".")}`
        : null,
    },
    images: images.map((image, index) => imageSnapshot(section, image, index)),
  });
}
