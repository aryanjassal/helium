/** Stable contracts between a publication adapter and the viewport state machine. */
export type ViewportSize = { width: number; height: number };

export type PublicationLocation = {
  section: number;
  page?: number | 'last';
  cfi?: string;
};

export type PageActionRegion = {
  type: 'internal-link' | 'external-link';
  target: string;
  sourceSection: number;
  left: number;
  top: number;
  right: number;
  bottom: number;
};

export type PageSemantics = {
  actions: PageActionRegion[];
  // Ordered grapheme geometry can be added without changing bitmap ownership.
};

export type RenderedPage = {
  section: number;
  page: number;
  pageCount: number;
  locator: string;
  progress: number;
  semantics: PageSemantics;
};

export type TurnDirection = 'forward' | 'backward';

export interface Publication {
  prepare(size: ViewportSize, location?: PublicationLocation): Promise<void>;
  pagePosition(page: RenderedPage): { current: number; total: number };
  pageNumber(location: PublicationLocation): number;
  locationForPage(number: number): PublicationLocation;
  render(frame: HTMLIFrameElement, location: PublicationLocation, size: ViewportSize): Promise<RenderedPage>;
  adjacent?(page: RenderedPage, direction: TurnDirection): PublicationLocation | null;
  resolveHref?(sourceSection: number, href: string, size: ViewportSize): Promise<PublicationLocation | null>;
  observePagination?(listener: () => void): () => void;
  paginationComplete?(): boolean;
  startPagination?(size: ViewportSize): void;
}
