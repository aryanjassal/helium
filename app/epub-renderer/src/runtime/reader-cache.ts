// Persistence is intentionally isolated from publication/layout code. Callers own
// cache identity and invalidation; this module only stores bounded JSON records.
const CACHE_PREFIX = 'helium-reader-v1';
const CACHE_INDEX_KEY = `${CACHE_PREFIX}:index`;
const MAX_CACHE_ENTRIES = 24;

type PaginationRecord = {
  counts: Array<number | null>;
};

/** Read page counts only when they match the current spine exactly. */
export function loadPageCounts(
  bookKey: string | undefined,
  layoutKey: string,
  sectionCount: number,
): Array<number | null> | null {
  if (!bookKey) return null;
  const record = read<PaginationRecord>(cacheKey('pages', bookKey, layoutKey));
  if (
    !record ||
    !Array.isArray(record.counts) ||
    record.counts.length !== sectionCount ||
    record.counts.some(count => count !== null && (!Number.isInteger(count) || count < 1))
  ) return null;
  return record.counts;
}

export function savePageCounts(
  bookKey: string | undefined,
  layoutKey: string,
  counts: Array<number | null>,
): void {
  if (!bookKey) return;
  const key = cacheKey('pages', bookKey, layoutKey);
  const existing = read<PaginationRecord>(key)?.counts;
  const merged = counts.map((count, index) => count ?? existing?.[index] ?? null);
  write(key, { counts: merged });
}

export function loadLocations(bookKey: string | undefined): string | null {
  const locations = bookKey ? read<unknown>(cacheKey('locations', bookKey, '1000')) : null;
  return typeof locations === 'string' ? locations : null;
}

export function saveLocations(bookKey: string | undefined, locations: string): void {
  if (bookKey) write(cacheKey('locations', bookKey, '1000'), locations);
}

function cacheKey(kind: string, bookKey: string, variant: string): string {
  return `${CACHE_PREFIX}:${kind}:${bookKey}:${hash(variant)}`;
}

function read<T>(key: string): T | null {
  try {
    const value = localStorage.getItem(key);
    if (value === null) return null;
    touch(key);
    return JSON.parse(value) as T;
  } catch {
    return null;
  }
}

function write(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
    touch(key);
  } catch {
    // Reading remains functional when WebView storage is unavailable or full.
  }
}

/** Keep persistent location data bounded across books, sizes, and font settings. */
function touch(key: string): void {
  try {
    const stored = localStorage.getItem(CACHE_INDEX_KEY);
    const parsed: unknown = stored ? JSON.parse(stored) : [];
    const keys = Array.isArray(parsed) ? parsed.filter((key): key is string => typeof key === 'string') : [];
    const next = [key, ...keys.filter(entry => entry !== key)];
    for (const expired of next.slice(MAX_CACHE_ENTRIES)) localStorage.removeItem(expired);
    localStorage.setItem(CACHE_INDEX_KEY, JSON.stringify(next.slice(0, MAX_CACHE_ENTRIES)));
  } catch {
    // Cache maintenance must never prevent a book from opening.
  }
}

function hash(value: string): string {
  let result = 2166136261;
  for (let index = 0; index < value.length; index += 1) {
    result ^= value.charCodeAt(index);
    result = Math.imul(result, 16777619);
  }
  return (result >>> 0).toString(36);
}
