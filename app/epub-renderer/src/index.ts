import ePub from "@likecoin/epub-ts";

export interface ParsedEpubMetadata {
  title: string | null;
  creator: unknown;
  language: string | null;
  identifier: string | null;
  description: string | null;
  publisher: string | null;
  raw: Record<string, unknown>;
}

function stringOrNull(value: unknown): string | null {
  return typeof value === "string" && value.trim().length > 0
    ? value.trim()
    : null;
}

async function parseMetadata(data: ArrayBuffer): Promise<ParsedEpubMetadata> {
  const book = ePub(data);

  try {
    await book.opened;
    const metadata = (await book.loaded.metadata) as unknown as Record<string, unknown>;
    return {
      title: stringOrNull(metadata.title),
      creator: metadata.creator ?? null,
      language: stringOrNull(metadata.language),
      identifier: stringOrNull(metadata.identifier),
      description: stringOrNull(metadata.description),
      publisher: stringOrNull(metadata.publisher),
      raw: JSON.parse(JSON.stringify(metadata)) as Record<string, unknown>,
    };
  } finally {
    book.destroy();
  }
}

async function parseCover(data: ArrayBuffer): Promise<string | null> {
  const book = ePub(data);
  try {
    await book.opened;
    return await extractCover(book);
  } finally {
    book.destroy();
  }
}

async function extractCover(book: ReturnType<typeof ePub>): Promise<string | null> {
  const coverUrl = await book.coverUrl();
  if (!coverUrl) return null;

  const image = new Image();
  image.src = coverUrl;
  await image.decode();

  const maxDimension = 1600;
  const scale = Math.min(1, maxDimension / Math.max(image.naturalWidth, image.naturalHeight));
  const width = Math.max(1, Math.round(image.naturalWidth * scale));
  const height = Math.max(1, Math.round(image.naturalHeight * scale));
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;

  const context = canvas.getContext("2d");
  if (!context) throw new Error("The EPUB cover could not be rendered");
  context.fillStyle = "#ffffff";
  context.fillRect(0, 0, width, height);
  context.drawImage(image, 0, 0, width, height);

  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (!blob) {
        reject(new Error("The EPUB cover could not be encoded"));
        return;
      }

      const reader = new FileReader();
      reader.onerror = () => reject(new Error("The EPUB cover could not be read"));
      reader.onload = () => {
        const dataUrl = typeof reader.result === "string" ? reader.result : "";
        resolve(dataUrl.substring(dataUrl.indexOf(",") + 1) || null);
      };
      reader.readAsDataURL(blob);
    }, "image/jpeg", 0.9);
  });
}

async function parseMetadataFromUrl(url: string): Promise<ParsedEpubMetadata> {
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  }

  return parseMetadata(await response.arrayBuffer());
}

async function parseCoverFromUrl(url: string): Promise<string | null> {
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  }
  return parseCover(await response.arrayBuffer());
}

function errorCode(error: unknown): string {
  const message = error instanceof Error ? error.message.toLowerCase() : "";
  if (message.includes("cover")) return "COVER_INVALID";
  if (message.includes("http")) return "SOURCE_UNAVAILABLE";
  if (message.includes("zip") || message.includes("container") || message.includes("package")) {
    return "INVALID_EPUB";
  }
  return "RENDERER_ERROR";
}

function authorName(value: unknown): string | null {
  // Author is plain string
  if (typeof value === "string") {
    return value.trim() || null;
  }

  // Author is a record
  if (value && typeof value === "object") {
    const author = value as Record<string, unknown>;
    const candidate = author.name ?? author.value ?? author["#text"];

    return typeof candidate === "string" ? candidate.trim() || null : null;
  }

  // No author
  return null;
}

function normalizeAuthors(value: unknown): Array<{ name: string }> {
  const values = Array.isArray(value) ? value : [value];
  return values
    .map(authorName)
    .filter((name): name is string => name !== null)
    .map((name) => ({ name }));
}

async function parseMetadataForAndroid(
  requestId: string,
  url: string,
): Promise<void> {
  try {
    const result = await parseMetadataFromUrl(url);
    const metadata = result as unknown as Record<string, unknown>;

    const normalized = {
      title: typeof metadata.title === "string" ? metadata.title : null,
      authors: normalizeAuthors(metadata.creator),
      identifier:
        typeof metadata.identifier === "string" ? metadata.identifier : null,
      language:
        typeof metadata.language === "string" ? metadata.language : null,
      description:
        typeof metadata.description === "string" ? metadata.description : null,
      publisher:
        typeof metadata.publisher === "string" ? metadata.publisher : null,
      raw: metadata,
    };

    window.HeliumAndroid?.onMetadataSuccess(
      requestId,
      JSON.stringify(normalized),
    );
  } catch (e) {
    window.HeliumAndroid?.onMetadataError(
      requestId,
      errorCode(e),
      e instanceof Error ? e.message : String(e),
    );
  }
}

async function parseCoverForAndroid(requestId: string, url: string): Promise<void> {
  try {
    const cover = await parseCoverFromUrl(url);
    window.HeliumAndroid?.onMetadataSuccess(requestId, cover ?? "");
  } catch (e) {
    const code = errorCode(e);
    window.HeliumAndroid?.onMetadataError(
      requestId,
      code === "SOURCE_UNAVAILABLE" ? code : "COVER_INVALID",
      e instanceof Error ? e.message : String(e),
    );
  }
}

interface HeliumAndroidBridge {
  onReady(): void;
  onMetadataSuccess(requestId: string, json: string): void;
  onMetadataError(requestId: string, code: string, message: string): void;
}

declare global {
  interface Window {
    HeliumAndroid?: HeliumAndroidBridge;
    HeliumEpub: {
      parseMetadata: typeof parseMetadata;
      parseMetadataFromUrl: typeof parseMetadataFromUrl;
      parseMetadataForAndroid: typeof parseMetadataForAndroid;
      parseCoverForAndroid: typeof parseCoverForAndroid;
    };
  }
}

window.HeliumEpub = {
  parseMetadata,
  parseMetadataFromUrl,
  parseMetadataForAndroid,
  parseCoverForAndroid,
};

window.dispatchEvent(new CustomEvent("helium-epub-ready"));
window.HeliumAndroid?.onReady();
