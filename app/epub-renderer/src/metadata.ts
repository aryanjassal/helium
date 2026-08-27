import ePub from "@likecoin/epub-ts";
import { errorCode } from "./errors";
import type { ParsedEpubMetadata } from "./types";

function stringOrNull(value: unknown): string | null {
  return typeof value === "string" && value.trim().length > 0 ? value.trim() : null;
}

export async function parseMetadata(data: ArrayBuffer): Promise<ParsedEpubMetadata> {
  const book = ePub(data);
  try {
    await book.opened;
    const metadata = (await book.loaded.metadata) as unknown as Record<string, unknown>;
    const packageDocument = book.path
      ? await book.load(book.path.toString()) as Document
      : null;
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
  } finally {
    book.destroy();
  }
}

export async function parseMetadataFromUrl(url: string): Promise<ParsedEpubMetadata> {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`Failed to load EPUB: HTTP ${response.status}`);
  return parseMetadata(await response.arrayBuffer());
}

function authorName(value: unknown): string | null {
  if (typeof value === "string") return value.trim() || null;
  if (value && typeof value === "object") {
    const author = value as Record<string, unknown>;
    const candidate = author.name ?? author.value ?? author["#text"];
    return typeof candidate === "string" ? candidate.trim() || null : null;
  }
  return null;
}

function normalizeAuthors(value: unknown): Array<{ name: string }> {
  return (Array.isArray(value) ? value : [value])
    .map(authorName)
    .filter((name): name is string => name !== null)
    .map((name) => ({ name }));
}

export async function parseMetadataForAndroid(requestId: string, url: string): Promise<void> {
  try {
    const result = await parseMetadataFromUrl(url);
    window.HeliumAndroid?.onMetadataSuccess(requestId, JSON.stringify({
      title: result.title,
      authors: normalizeAuthors(result.creator),
      identifier: result.identifier,
      language: result.language,
      description: result.description,
      publisher: result.publisher,
      series: result.series,
      raw: result,
    }));
  } catch (error) {
    window.HeliumAndroid?.onMetadataError(
      requestId,
      errorCode(error),
      error instanceof Error ? error.message : String(error),
    );
  }
}

function metadataElements(document: Document): Element[] {
  return Array.from(document.getElementsByTagName("*")).filter(
    (element) => element.localName.toLowerCase() === "meta",
  );
}

function metadataValue(element: Element): string | null {
  return stringOrNull(element.getAttribute("content")) ?? stringOrNull(element.textContent);
}

function normalizedAttribute(element: Element, name: string): string | null {
  return stringOrNull(element.getAttribute(name))?.toLowerCase() ?? null;
}

export function parseSeries(document: Document): Array<{ name: string; position: number | null }> {
  const metadata = metadataElements(document);
  const calibreNameElement = metadata.find(
    (element) => normalizedAttribute(element, "name") === "calibre:series",
  );
  const calibrePositionElement = metadata.find(
    (element) => normalizedAttribute(element, "name") === "calibre:series_index",
  );
  const calibreName = calibreNameElement ? metadataValue(calibreNameElement) : null;
  const calibrePosition = Number(calibrePositionElement ? metadataValue(calibrePositionElement) : null);
  const results: Array<{ name: string; position: number | null }> = [];
  if (calibreName) {
    results.push({
      name: calibreName,
      position: calibrePositionElement && Number.isFinite(calibrePosition) ? calibrePosition : null,
    });
  }

  metadata.filter(
    (element) => normalizedAttribute(element, "property") === "belongs-to-collection",
  ).forEach((meta) => {
    const name = metadataValue(meta);
    if (!name) return;
    const id = meta.id;
    const refinement = id
      ? metadata.filter((item) => item.getAttribute("refines")?.trim() === `#${id}`)
      : [];
    const collectionTypeElement = refinement.find(
      (item) => normalizedAttribute(item, "property") === "collection-type",
    );
    const collectionType = collectionTypeElement ? metadataValue(collectionTypeElement)?.toLowerCase() : null;
    if (collectionType && collectionType !== "series") return;
    const positionElement = refinement.find(
      (item) => normalizedAttribute(item, "property") === "group-position",
    );
    const positionValue = Number(positionElement ? metadataValue(positionElement) : null);
    results.push({
      name,
      position: positionElement && Number.isFinite(positionValue) ? positionValue : null,
    });
  });
  return results.filter((series, index) =>
    results.findIndex((candidate) => candidate.name.toLowerCase() === series.name.toLowerCase()) === index
  );
}
