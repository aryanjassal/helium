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
