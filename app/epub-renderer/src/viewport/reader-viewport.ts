import type {
  Publication,
  PublicationLocation,
  RenderedPage,
  TurnDirection,
  ViewportSize,
} from './contracts';

import { debugLog } from '../shared/debug';
import { createFrame, nextPaint } from './frame';

export type {
  PageActionRegion,
  PageSemantics,
  Publication,
  PublicationLocation,
  RenderedPage,
  TurnDirection,
  ViewportSize,
} from './contracts';

export type ReaderState = 'opening' | 'ready' | 'reflowing' | 'destroyed';

type Slot = {
  shell: HTMLDivElement;
  page: RenderedPage | null;
  loading?: Promise<RenderedPage>;
};

/**
 * Stages one page for native bitmap capture. Android owns navigation and prefetch.
 * The opening page is retained until a requested snapshot has finished loading.
 */
export class ReaderViewport {
  private readonly removePaginationListener: () => void;
  private readonly track: HTMLDivElement;
  private initialSlot: Slot | null = null;
  private state: ReaderState = 'opening';
  private generation = 0;
  private pendingSize: ViewportSize | null = null;
  private pendingConfigure: (() => void) | null = null;
  private pendingPagination = false;
  private bitmapSlot: Slot | null = null;
  private settledPage: RenderedPage | null = null;

  public constructor(
    private readonly viewer: HTMLElement,
    private size: ViewportSize,
    private readonly publication: Publication,
    private readonly backgroundPagination = true,
  ) {
    this.track = document.createElement('div');
    this.track.id = 'helium-page-track';
    this.viewer.replaceChildren(this.track);
    this.applySize();
    this.removePaginationListener = this.publication.observePagination?.(
      () => this.paginationChanged(),
    ) ?? (() => {});
  }

  public async open(location: PublicationLocation): Promise<RenderedPage> {
    this.setState('opening');
    await this.publication.prepare(this.size, location);
    const page = await this.populate(location);
    if (this.isDestroyed()) throw new Error('Reader closed');
    this.setState('ready');
    if (this.backgroundPagination) {
      this.publication.startPagination?.(this.size);
      this.reportPaginationComplete();
    }
    return page;
  }

  /**
   * Position a non-interactive staging viewport on an absolute, one-based page.
   * Unlike normal navigation this does not animate or publish a relocation.
   */
  public async prepareSnapshotPage(number: number): Promise<RenderedPage | null> {
    if (this.state !== 'ready' || !Number.isFinite(number)) return null;
    const target = Math.max(1, Math.min(Math.round(number), Number(this.viewer.dataset.totalPages)));
    // Resolve ordinals on demand because background pagination can revise them.
    // Snapshot reuse is keyed by publication location within the current layout.
    const page = await this.prepareBitmapLocation(this.publication.locationForPage(target));
    if (this.isDestroyed()) return null;
    return page;
  }

  /** Return the settled current page after its viewport-local pixels are painted. */
  public async prepareCurrentBitmapPage(): Promise<RenderedPage | null> {
    if (this.state !== 'ready') return null;
    const page = this.settledPage;
    if (!page) return null;
    return this.prepareBitmapLocation({ section: page.section, cfi: page.locator });
  }

  /** Resolve an adjacent page from this worker's settled stable page identity. */
  public async prepareAdjacentBitmapPage(
    anchor: PublicationLocation,
    direction: TurnDirection,
  ): Promise<RenderedPage | null> {
    if (this.state !== 'ready') throw new Error('Bitmap worker is not ready');
    const current = await this.prepareBitmapLocation(anchor);
    const location = this.publication.adjacent?.(current, direction);
    if (!location) return null;
    return this.prepareBitmapLocation(location);
  }

  /** Render an exact stable location without translating through global page indices. */
  public async prepareBitmapLocation(
    location: PublicationLocation,
  ): Promise<RenderedPage> {
    if (this.state !== 'ready') throw new Error('Bitmap worker is not ready');
    const cached = this.bitmapSlot?.page;
    if (cached && location.cfi && cached.locator === location.cfi) return cached;
    this.bitmapSlot?.shell.remove();
    const slot = this.createSlot();
    this.bitmapSlot = slot;
    const page = await this.loadSlot(slot, location);
    if (this.isDestroyed() || this.bitmapSlot !== slot) throw new Error('Stale bitmap location');
    if (this.initialSlot) this.initialSlot.shell.style.visibility = 'hidden';
    slot.shell.style.left = '0px';
    slot.shell.style.visibility = 'visible';
    this.track.style.width = `${this.size.width}px`;
    this.updatePosition(page);
    await nextPaint();
    if (this.isDestroyed() || this.bitmapSlot !== slot || this.state !== 'ready')
      throw new Error('Stale bitmap location');
    this.settledPage = page;
    return page;
  }

  /** Resolve an EPUB-local link and render the page containing its target. */
  public async prepareBitmapHref(
    sourceSection: number,
    href: string,
  ): Promise<RenderedPage | null> {
    if (this.state !== 'ready') return null;
    const location = await this.publication.resolveHref?.(
      sourceSection,
      href,
      this.size,
    );
    return location ? this.prepareBitmapLocation(location) : null;
  }


  public resize(size: ViewportSize): void {
    this.pendingSize = size.width === this.size.width && size.height === this.size.height ? null : size;
    // Different native pixel sizes can round to the same CSS viewport.
    // Android still waits for settlement and an exact count after a resize.
    if (!this.drainUpdates() && this.state === 'ready') {
      window.HeliumReader?.onReaderSettled?.();
      if (this.backgroundPagination) this.reportPaginationComplete();
    }
  }

  /** Preserve page identities and exact counts when only paint colors change. */
  public repaint(update: () => void): void {
    if (this.state !== 'ready') {
      this.configure(update);
      return;
    }
    this.generation += 1;
    update();
    for (const slot of [this.initialSlot, this.bitmapSlot]) {
      // A prefetch frame can have a document but no root while srcdoc loads.
      if (!slot?.page) continue;
      const document = slot.shell.querySelector('iframe')?.contentDocument;
      if (document?.documentElement) this.publication.repaint?.(document);
    }
    this.setState('ready');
  }

  public configure(update: () => void): void {
    this.pendingConfigure = update;
    this.drainUpdates();
  }

  private drainUpdates(): boolean {
    if (this.state !== 'ready') return false;
    if (this.pendingSize || this.pendingConfigure) {
      void this.reflow();
      return true;
    }
    if (this.pendingPagination) {
      this.pendingPagination = false;
      this.refreshPagination();
    }
    return false;
  }

  public destroy(): void {
    this.generation += 1;
    this.setState('destroyed');
    this.settledPage = null;
    this.removePaginationListener();
    this.bitmapSlot?.shell.remove();
    this.bitmapSlot = null;
    this.track.remove();
    this.initialSlot = null;
  }

  private async reflow(): Promise<void> {
    const current = this.settledPage;
    if (!current) return;
    this.setState('reflowing');
    try {
      // Let pending chapter renders finish before changing their shared styles.
      await Promise.allSettled([this.initialSlot, this.bitmapSlot].flatMap(slot => slot?.loading ? [slot.loading] : []));
      if (this.isDestroyed()) return;
      this.generation += 1;
      if (this.pendingSize) { this.size = this.pendingSize; this.pendingSize = null; }
      const configure = this.pendingConfigure;
      this.pendingConfigure = null;
      configure?.();
      this.applySize();
      const location = { section: current.section, cfi: current.locator };
      await this.publication.prepare(this.size, location);
      if (this.isDestroyed()) return;
      await this.populate(location);
      if (this.isDestroyed()) return;
      this.setState('ready');
      if (this.backgroundPagination) {
        this.publication.startPagination?.(this.size);
        this.reportPaginationComplete();
      }
    } catch (error) { this.fail(error); }
  }

  private createSlot(): Slot {
    const shell = document.createElement('div');
    shell.className = 'helium-page-slot';
    shell.style.left = '0px';
    this.track.append(shell);
    return { shell, page: null };
  }

  private async populate(location: PublicationLocation): Promise<RenderedPage> {
    if (this.isDestroyed()) throw new Error('Reader closed');
    this.bitmapSlot?.shell.remove();
    this.bitmapSlot = null;
    this.track.replaceChildren();
    const initial = this.createSlot();
    this.initialSlot = initial;
    const page = await this.loadSlot(initial, location);
    if (this.isDestroyed()) throw new Error('Reader closed');
    this.settledPage = page;
    this.updatePosition(page);
    return page;
  }

  /** Re-index the existing visible page when exact background counts arrive. */
  private paginationChanged(): void {
    if (this.isDestroyed()) return;
    if (this.state !== 'ready') {
      this.pendingPagination = true;
      return;
    }
    this.refreshPagination();
    this.reportPaginationComplete();
  }

  private reportPaginationComplete(): void {
    if (this.publication.paginationComplete?.()) {
      window.HeliumReader?.onBitmapPaginationComplete?.();
    }
  }

  private refreshPagination(): void {
    const page = this.settledPage;
    if (page) this.updatePosition(page);
  }

  private updatePosition(page: RenderedPage): void {
    const position = this.publication.pagePosition(page);
    this.viewer.dataset.currentPage = String(position.current);
    this.viewer.dataset.totalPages = String(position.total);
    const slot = this.bitmapSlot ?? this.initialSlot;
    if (slot) slot.shell.dataset.page = String(position.current);
  }

  private loadSlot(slot: Slot, location: PublicationLocation): Promise<RenderedPage> {
    const generation = this.generation;
    const frame = createFrame(this.size);
    frame.style.visibility = 'hidden';
    slot.shell.append(frame);
    slot.loading = this.publication.render(frame, location, this.size).then(page => {
      if (generation !== this.generation || this.isDestroyed()) throw new Error('Stale page load');
      slot.page = page;
      frame.style.visibility = 'visible';
      return page;
    }).catch(error => {
      frame.remove();
      throw error;
    }).finally(() => { slot.loading = undefined; });
    return slot.loading;
  }

  private setState(state: ReaderState): void {
    this.state = state;
    this.viewer.dataset.readerState = state;
    if (state === 'ready' && !this.drainUpdates()) {
      window.HeliumReader?.onReaderSettled?.();
    }
  }

  private fail(error: unknown): void {
    if (this.isDestroyed()) return;
    debugLog('reader-error', String(error));
    window.HeliumReader?.onReaderError('RENDER_FAILED', String(error));
    this.setState('ready');
  }

  private isDestroyed(): boolean { return this.state === 'destroyed'; }

  private applySize(): void {
    this.track.style.setProperty('--reader-width', `${this.size.width}px`);
    this.track.style.setProperty('--reader-height', `${this.size.height}px`);
  }
}
