import ePub from "@likecoin/epub-ts";
import { errorCode } from "./errors";

async function extractCover(book: ReturnType<typeof ePub>): Promise<string | null> {
  const coverUrl = await book.coverUrl();
  if (!coverUrl) return null;
  const image = new Image();
  image.src = coverUrl;
  await image.decode();
  const scale = Math.min(1, 1600 / Math.max(image.naturalWidth, image.naturalHeight));
  const canvas = document.createElement("canvas");
  canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
  canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
  const context = canvas.getContext("2d");
  if (!context) throw new Error("The EPUB cover could not be rendered");
  context.fillStyle = "#ffffff";
  context.fillRect(0, 0, canvas.width, canvas.height);
  context.drawImage(image, 0, 0, canvas.width, canvas.height);
  return new Promise((resolve, reject) => canvas.toBlob((blob) => {
    if (!blob) return reject(new Error("The EPUB cover could not be encoded"));
    const reader = new FileReader();
    reader.onerror = () => reject(new Error("The EPUB cover could not be read"));
    reader.onload = () => {
      const value = typeof reader.result === "string" ? reader.result : "";
      resolve(value.substring(value.indexOf(",") + 1) || null);
    };
    reader.readAsDataURL(blob);
  }, "image/jpeg", 0.9));
}

export async function parseCoverFromUrl(url: string): Promise<string | null> {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  const book = ePub(await response.arrayBuffer());
  try {
    await book.opened;
    return await extractCover(book);
  } finally {
    book.destroy();
  }
}

export async function parseCoverForAndroid(requestId: string, url: string): Promise<void> {
  try {
    window.HeliumAndroid?.onMetadataSuccess(requestId, (await parseCoverFromUrl(url)) ?? "");
  } catch (error) {
    const code = errorCode(error);
    window.HeliumAndroid?.onMetadataError(
      requestId,
      code === "SOURCE_UNAVAILABLE" ? code : "COVER_INVALID",
      error instanceof Error ? error.message : String(error),
    );
  }
}
