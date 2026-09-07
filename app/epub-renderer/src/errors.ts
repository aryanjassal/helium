export function errorCode(error: unknown): string {
  const message = error instanceof Error ? error.message.toLowerCase() : '';
  if (message.includes('cover')) return 'COVER_INVALID';
  if (message.includes('http')) return 'SOURCE_UNAVAILABLE';
  if (
    message.includes('zip') ||
    message.includes('container') ||
    message.includes('package')
  ) {
    return 'INVALID_EPUB';
  }
  return 'RENDERER_ERROR';
}
