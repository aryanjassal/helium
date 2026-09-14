export interface ParsedEpubMetadata {
  title: string | null;
  creator: unknown;
  language: string | null;
  identifier: string | null;
  description: string | null;
  publisher: string | null;
  series: Array<{ name: string; position: number | null }>;
  raw: Record<string, unknown>;
}

export interface HeliumAndroidBridge {
  onReady(): void;
  onMetadataSuccess(requestId: string, json: string): void;
  onMetadataError(requestId: string, code: string, message: string): void;
}

export interface HeliumReaderBridge {
  onBookReady(): void;
  onPagination(current: number, total: number): void;
  onRelocated(locator: string, progress: number): void;
  onToggleControls(): void;
  onReaderError(code: string, message: string): void;
  onCurlBegin?(direction: string): void;
  onCurlProgress?(progress: number): void;
  onCurlRelease?(commit: boolean, velocityX: number): void;
  onReaderSettled?(): void;
  onStagingPageReady?(requestId: number, generation: number, pageNumber: number): void;
  onStagingPageError?(requestId: number, generation: number, message: string): void;
  onBitmapPageReady?(requestId: number, generation: number, pageJson: string): void;
  onBitmapPageError?(requestId: number, generation: number, message: string): void;
  onBitmapPaginationComplete?(): void;
}
