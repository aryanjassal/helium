import ePub from '@likecoin/epub-ts';
import { errorCode } from '../shared/errors';

/**
 * Renders and exports the cover image of an EPUB as a base64 string
 * (without the `data:image/...;base64,` prefix).
 *
 * The base64 value is what the native side expects in
 * `HeliumAndroid.onMetadataSuccess`. Everything here runs in the browser, so
 * the cover is decoded into an <img>, drawn onto a canvas, and re-encoded as a
 * JPEG before being serialised.
 */

// Largest cover dimension allowed after export, in pixels. Bigger covers are
// downscaled.
const MAX_COVER_PX = 1600;

// JPEG quality (0-1) used when re-encoding the cover to a blob.
const COVER_JPEG_QUALITY = 0.9;

/**
 * Pull the cover image out of an already-opened book and return it as a
 * base64 string (or `null` if the book has no cover).
 */
async function extractCover(
  book: ReturnType<typeof ePub>,
): Promise<string | null> {
  const coverUrl = await book.coverUrl();
  if (!coverUrl) return null;

  const image = await loadImage(coverUrl);
  const canvas = drawCoverToCanvas(image);
  return canvasToBase64(canvas);
}

/**
 * Build an <img> from a URL and resolve once the pixel data has fully decoded.
 * Rejects if the image fails to load, which surfaces to the native side as a
 * cover error instead of silently producing a blank canvas.
 */
function loadImage(src: string): Promise<HTMLImageElement> {
  const image = new Image();
  image.src = src;
  return image.decode().then(() => image);
}

/**
 * Draw a cover image onto a canvas, scaled to fit within {@link MAX_COVER_PX}
 * per side while preserving aspect ratio. A solid white background is painted
 * first so images with transparency don't render against a transparent canvas.
 */
function drawCoverToCanvas(image: HTMLImageElement): HTMLCanvasElement {
  const scale = Math.min(
    1,
    MAX_COVER_PX / Math.max(image.naturalWidth, image.naturalHeight),
  );
  const width = Math.max(1, Math.round(image.naturalWidth * scale));
  const height = Math.max(1, Math.round(image.naturalHeight * scale));

  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;

  const context = canvas.getContext('2d');
  if (!context) throw new Error('The EPUB cover could not be rendered');

  context.fillStyle = '#ffffff';
  context.fillRect(0, 0, width, height);
  context.drawImage(image, 0, 0, width, height);

  return canvas;
}

/**
 * Encode a canvas to a base64 string, stripped of its `data:...;base64,`
 * prefix so it can be passed straight to the native bridge. Resolves with an
 * empty string when the blob cannot be produced or read.
 */
function canvasToBase64(canvas: HTMLCanvasElement): Promise<string | null> {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (!blob)
          return reject(new Error('The EPUB cover could not be encoded'));

        const reader = new FileReader();
        reader.onerror = () =>
          reject(new Error('The EPUB cover could not be read'));
        reader.onload = () => {
          const result = reader.result;
          const value = typeof result === 'string' ? result : '';
          // Keep only the base64 payload, dropping the "data:...;base64," prefix.
          resolve(value.substring(value.indexOf(',') + 1) || null);
        };
        reader.readAsDataURL(blob);
      },
      'image/jpeg',
      COVER_JPEG_QUALITY,
    );
  });
}

/**
 * Load an EPUB from a URL, extract its cover, and return the base64 payload.
 * Throws on a failed download or an unparseable EPUB (handled by
 * {@link parseCoverForAndroid}).
 */
export async function parseCoverFromUrl(url: string): Promise<string | null> {
  const response = await fetch(url);
  if (!response.ok)
    throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  const book = ePub(await response.arrayBuffer());
  try {
    await book.opened;
    return await extractCover(book);
  } finally {
    book.destroy();
  }
}

/**
 * Map a cover failure to a native error code.
 *
 * Differs from {@link errorCode}: a valid EPUB whose cover image fails to
 * decode or render is reported as `COVER_INVALID` rather than a generic
 * renderer error, because the EPUB itself is fine, only the cover is broken.
 * Only a failed download or unparseable EPUB surfaces as `SOURCE_UNAVAILABLE`.
 */
function coverErrorCode(error: unknown): string {
  const code = errorCode(error);
  return code === 'SOURCE_UNAVAILABLE' ? code : 'COVER_INVALID';
}

/**
 * Wrapper used by the Android bridge: extracts the cover and reports success or
 * a mapped error back through `HeliumAndroid`. Never throws.
 */
export async function parseCoverForAndroid(
  requestId: string,
  url: string,
): Promise<void> {
  try {
    window.HeliumAndroid?.onMetadataSuccess(
      requestId,
      (await parseCoverFromUrl(url)) ?? '',
    );
  } catch (error) {
    window.HeliumAndroid?.onMetadataError(
      requestId,
      coverErrorCode(error),
      error instanceof Error ? error.message : String(error),
    );
  }
}
