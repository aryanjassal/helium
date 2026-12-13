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
  onReaderError(code: string, message: string): void;
  onReaderSettled?(): void;
  onBitmapPageReady?(requestId: number, generation: number, pageJson: string): void;
  onBitmapPageError?(requestId: number, generation: number, message: string): void;
  onBitmapPaginationComplete?(): void;
  onBitmapBoundary?(requestId: number, generation: number): void;
}
