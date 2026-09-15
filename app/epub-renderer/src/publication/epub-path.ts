/** Normalize a package-relative EPUB resource path for spine comparisons. */
export function normalizeEpubPath(path: string): string {
  try {
    return decodeURIComponent(new URL(path, 'https://epub.invalid/').pathname)
      .replace(/^\//, '');
  } catch {
    return path.replace(/^\.\//, '').replace(/^\//, '');
  }
}

/** Resolve a link relative to the section that contains it. */
export function resolveEpubPath(source: string, target: string): string {
  try {
    return decodeURIComponent(
      new URL(target, `https://epub.invalid/${source.replace(/^\//, '')}`).pathname,
    ).replace(/^\//, '');
  } catch {
    return normalizeEpubPath(target);
  }
}
