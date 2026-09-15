// Metadata flows from EPUB bytes to a normalized result, then to the Android payload.
// Series parsing supports both Calibre metadata and EPUB collection refinements.

import type { ParsedEpubMetadata } from '../bridge/types';

import ePub from '@likecoin/epub-ts';
import { errorCode } from '../shared/errors';

/** Open EPUB bytes, collect package metadata, and release the book before returning. */
export async function parseMetadata(
  data: ArrayBuffer,
): Promise<ParsedEpubMetadata> {
  const book = ePub(data);
  try {
    await book.opened;
    const metadata = (await book.loaded.metadata) as unknown as Record<
      string,
      unknown
    >;
    const packageDocument = book.path
      ? ((await book.load(book.path.toString())) as Document)
      : null;
    return buildMetadata(metadata, packageDocument);
  } finally {
    // Parsing owns the book, including cleanup after failed loads.
    book.destroy();
  }
}

/** Convert library metadata into the renderer's stable result shape, including series. */
function buildMetadata(
  metadata: Record<string, unknown>,
  packageDocument: Document | null,
): ParsedEpubMetadata {
  return {
    title: stringOrNull(metadata.title),
    creator: metadata.creator ?? null,
    language: stringOrNull(metadata.language),
    identifier: stringOrNull(metadata.identifier),
    description: stringOrNull(metadata.description),
    publisher: stringOrNull(metadata.publisher),
    series: packageDocument ? parseSeries(packageDocument) : [],
    raw: JSON.parse(JSON.stringify(metadata)) as Record<string, unknown>,
  };
}

/** Download an EPUB and pass its bytes through the same metadata parser. */
export async function parseMetadataFromUrl(
  url: string,
): Promise<ParsedEpubMetadata> {
  const response = await fetch(url);
  if (!response.ok)
    throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  return parseMetadata(await response.arrayBuffer());
}

/** Accept author names supplied as text or as common metadata object shapes. */
function authorName(value: unknown): string | null {
  if (typeof value === 'string') return value.trim() || null;
  if (value && typeof value === 'object') {
    const author = value as Record<string, unknown>;
    const candidate = author.name ?? author.value ?? author['#text'];
    return typeof candidate === 'string' ? candidate.trim() || null : null;
  }
  return null;
}

/** Convert one or many creator values into the Android bridge's author list. */
function normalizeAuthors(value: unknown): Array<{ name: string }> {
  return (Array.isArray(value) ? value : [value])
    .map(authorName)
    .filter((name): name is string => name !== null)
    .map((name) => ({ name }));
}

// Reports parsing failures through the native bridge rather than rejecting.
/** Parse a URL and send either the serialized result or a mapped error to Android. */
export async function parseMetadataForAndroid(
  requestId: string,
  url: string,
): Promise<void> {
  try {
    const result = await parseMetadataFromUrl(url);
    window.HeliumAndroid?.onMetadataSuccess(
      requestId,
      /** Build the native payload while retaining the original parsed result under raw. */
      serializeAndroidMetadata(result),
    );
  } catch (error) {
    window.HeliumAndroid?.onMetadataError(
      requestId,
      errorCode(error),
      error instanceof Error ? error.message : String(error),
    );
  }
}

function serializeAndroidMetadata(result: ParsedEpubMetadata): string {
  return JSON.stringify({
    title: result.title,
    authors: normalizeAuthors(result.creator),
    identifier: result.identifier,
    language: result.language,
    description: result.description,
    publisher: result.publisher,
    series: result.series,
    raw: result,
  });
}

// Match local names because OPF metadata may use namespace prefixes.
/** Collect OPF meta elements regardless of their XML namespace prefix. */
function metadataElements(document: Document): Element[] {
  return Array.from(document.getElementsByTagName('*')).filter(
    (element) => element.localName.toLowerCase() === 'meta',
  );
}

/** Read a metadata value from content, falling back to the element's text. */
function metadataValue(element: Element): string | null {
  return (
    /** Trim text values and represent missing, blank, or non-text values as null. */
    stringOrNull(element.getAttribute('content')) ??
    stringOrNull(element.textContent)
  );
}

/** Trim and lowercase an attribute used to recognize a metadata convention. */
function normalizedAttribute(element: Element, name: string): string | null {
  return stringOrNull(element.getAttribute(name))?.toLowerCase() ?? null;
}

type Series = { name: string; position: number | null };

/** Merge Calibre and EPUB collection series, deduplicating names case-insensitively. */
export function parseSeries(document: Document): Series[] {
  const metadata = metadataElements(document);
  const calibre = parseCalibreSeries(metadata);
  const collections = metadata
    .filter(
      (element) =>
        normalizedAttribute(element, 'property') === 'belongs-to-collection',
    )
    .map((element) => parseCollectionSeries(element, metadata))
    .filter((series): series is Series => series !== null);

  // Calibre wins when both formats name the same series.
  const results = calibre ? [calibre, ...collections] : collections;
  return results.filter(
    (series, index) =>
      results.findIndex(
        (candidate) =>
          candidate.name.toLowerCase() === series.name.toLowerCase(),
      ) === index,
  );
}

/** Read the legacy Calibre series name and optional numeric index. */
function parseCalibreSeries(metadata: Element[]): Series | null {
  const nameElement = findMetadata(metadata, 'name', 'calibre:series');
  const name = nameElement ? metadataValue(nameElement) : null;
  if (!name) return null;
  return {
    name,
    position: seriesPosition(
      /** Find the first element whose normalized attribute matches the requested value. */
      findMetadata(metadata, 'name', 'calibre:series_index'),
    ),
  };
}

/** Read a collection and its ID-linked type and position refinements. */
function parseCollectionSeries(
  element: Element,
  metadata: Element[],
): Series | null {
  const name = metadataValue(element);
  if (!name) return null;
  const refinements = element.id
    ? metadata.filter(
        (item) => item.getAttribute('refines')?.trim() === `#${element.id}`,
      )
    : [];
  const typeElement = findMetadata(refinements, 'property', 'collection-type');
  const type = typeElement ? metadataValue(typeElement)?.toLowerCase() : null;
  // Untyped collections are accepted as series for compatibility with existing imports.
  if (type && type !== 'series') return null;
  return {
    name,
    position: seriesPosition(
      findMetadata(refinements, 'property', 'group-position'),
    ),
  };
}

function findMetadata(
  elements: Element[],
  attribute: string,
  value: string,
): Element | undefined {
  return elements.find(
    (element) => normalizedAttribute(element, attribute) === value,
  );
}

/** Convert an existing position element to a finite number, or return null. */
function seriesPosition(element: Element | undefined): number | null {
  const position = Number(element ? metadataValue(element) : null);
  return element && Number.isFinite(position) ? position : null;
}

function stringOrNull(value: unknown): string | null {
  return typeof value === 'string' && value.trim().length > 0
    ? value.trim()
    : null;
}
