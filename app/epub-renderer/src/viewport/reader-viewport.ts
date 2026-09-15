import type {
  Publication,
  PublicationLocation,
  RenderedPage,
  TurnDirection,
  ViewportSize,
} from './contracts';

import { debugLog } from '../shared/debug';
import { createFrame, nextPaint, sizeFrame } from './frame';

export type {
  PageActionRegion,
  PageSemantics,
  Publication,
  PublicationLocation,
  RenderedPage,
  TurnDirection,
  ViewportSize,
} from './contracts';

const PRELOAD_RADIUS = 16;
const MAX_RENDERED_PAGES = PRELOAD_RADIUS * 2 + 1;

export type ReaderState = 'opening' | 'ready' | 'reflowing' | 'destroyed';

type Slot = {
  shell: HTMLDivElement;
  frame: HTMLIFrameElement | null;
  page: RenderedPage | null;
  loading?: Promise<RenderedPage>;
  failed?: boolean;
};

/**
 * Maintains the bounded iframe working set used by offscreen bitmap workers.
 *
 * The page-track structure is retained for pagination and preloading, but all
 * visible gestures, overview motion, and page-turn animation belong to Android.
 */
export class ReaderViewport {
  private readonly removePaginationListener: () => void;
  private readonly track: HTMLDivElement;
  private slots: Slot[] = [];
  private state: ReaderState = 'opening';
  private generation = 0;
  private currentIndex = 0;
  private visualIndex = 0;
  private targetIndex = 0;
  private pendingSize: ViewportSize | null = null;
  private pendingConfigure: (() => void) | null = null;
  private pendingPagination = false;
  private bitmapSlot: Slot | null = null;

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
    this.warm();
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
    const target = Math.max(1, Math.min(Math.round(number), this.slots.length));
    // Absolute bitmap requests must not reuse the mutable carousel slot at the
    // same ordinal. Pagination reconciliation can reindex those slots while an
    // old page object is still attached. Resolve the ordinal to a publication
    // location and render it through the identity-keyed bitmap slot instead.
    const page = await this.prepareBitmapLocation(this.publication.locationForPage(target));
    if (this.isDestroyed()) return null;
    return page;
  }

  /** Return the settled current page after its viewport-local pixels are painted. */
  public async prepareCurrentBitmapPage(): Promise<RenderedPage | null> {
    if (this.state !== 'ready') return null;
    const page = this.slots[this.currentIndex]?.page;
    if (!page) return null;
    await nextPaint();
    return page;
  }

  /** Resolve an adjacent page from this worker's settled stable page identity. */
  public async prepareAdjacentBitmapPage(
    anchor: PublicationLocation,
    direction: TurnDirection,
  ): Promise<RenderedPage | null> {
    if (this.state !== 'ready') return null;
    const current = await this.prepareBitmapLocation(anchor);
    const location = this.publication.adjacent?.(current, direction);
    if (!location) return null;
    return this.prepareBitmapLocation(location);
  }

  /** Render an exact stable location without translating through global page indices. */
  public async prepareBitmapLocation(
    location: PublicationLocation,
  ): Promise<RenderedPage> {
    const cached = this.bitmapSlot?.page;
    if (cached && location.cfi && cached.locator === location.cfi) return cached;
    this.bitmapSlot?.shell.remove();
    const slot = this.createSlot(0);
    this.bitmapSlot = slot;
    const page = await this.loadSlot(slot, location);
    if (this.isDestroyed() || this.bitmapSlot !== slot) throw new Error('Stale bitmap location');
    this.slots.forEach(item => { item.shell.style.visibility = 'hidden'; });
    slot.shell.style.left = '0px';
    slot.shell.style.visibility = 'visible';
    this.track.style.width = `${this.size.width}px`;
    this.track.style.transform = 'none';
    await nextPaint();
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
    this.drainUpdates();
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
    this.removePaginationListener();
    this.bitmapSlot?.shell.remove();
    this.bitmapSlot = null;
    this.track.remove();
    this.slots = [];
  }

  private async reflow(): Promise<void> {
    const current = this.slots[this.currentIndex]?.page;
    if (!current) return;
    this.setState('reflowing');
    try {
      // Let pending chapter renders finish before changing their shared styles.
      await Promise.allSettled(this.slots.flatMap(slot => slot.loading ? [slot.loading] : []));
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
      const page = await this.populate(location);
      if (this.isDestroyed()) return;
      this.setState('ready');
      this.warm();
      if (this.backgroundPagination) {
        this.publication.startPagination?.(this.size);
        this.reportPaginationComplete();
      }
    } catch (error) { this.fail(error); }
  }

  private createSlot(index: number): Slot {
    const shell = document.createElement('div');
    shell.className = 'helium-page-slot';
    shell.dataset.page = String(index + 1);
    shell.style.left = `${index * this.size.width}px`;
    this.track.append(shell);
    return { shell, frame: null, page: null };
  }

  private async populate(location: PublicationLocation): Promise<RenderedPage> {
    if (this.isDestroyed()) throw new Error('Reader closed');
    this.track.replaceChildren();
    const initial = this.createSlot(0);
    this.slots = [initial];
    const page = await this.loadSlot(initial, location);
    if (this.isDestroyed()) throw new Error('Reader closed');
    const position = this.publication.pagePosition(page);
    this.currentIndex = this.targetIndex = position.current - 1;
    initial.shell.style.left = `${this.currentIndex * this.size.width}px`;
    initial.shell.dataset.page = String(position.current);
    this.slots = Array.from({ length: position.total }, (_, index) => index === this.currentIndex ? initial : this.createSlot(index));
    this.track.style.width = `${position.total * this.size.width}px`;
    this.paint(this.currentIndex);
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
    const current = this.slots[this.currentIndex];
    const page = current?.page;
    if (!current || !page) return;
    const position = this.publication.pagePosition(page);
    if (position.current - 1 === this.currentIndex && position.total === this.slots.length) return;
    const rendered = this.slots.filter(
      (slot): slot is Slot & { page: RenderedPage } => slot.page !== null,
    );
    this.generation += 1;
    for (const slot of this.slots) {
      if (!slot.page) slot.shell.remove();
    }
    this.currentIndex = this.targetIndex = position.current - 1;
    this.slots = Array.from(
      { length: position.total },
      (_, index) => this.createSlot(index),
    );
    for (const slot of rendered) {
      const index = this.publication.pagePosition(slot.page).current - 1;
      if (index < 0 || index >= this.slots.length) continue;
      const placeholder = this.slots[index];
      placeholder.shell.remove();
      slot.shell.style.left = `${index * this.size.width}px`;
      slot.shell.dataset.page = String(index + 1);
      this.slots[index] = slot;
    }
    this.track.style.width = `${position.total * this.size.width}px`;
    this.paint(this.currentIndex);
    this.warm();
  }

  private ensure(index: number): Promise<RenderedPage> {
    const slot = this.slots[index];
    if (slot.page) return Promise.resolve(slot.page);
    if (slot.loading) return slot.loading;
    return this.loadSlot(slot, this.publication.locationForPage(index + 1));
  }

  private loadSlot(slot: Slot, location: PublicationLocation): Promise<RenderedPage> {
    const generation = this.generation;
    slot.failed = false;
    const frame = createFrame(this.size);
    frame.style.visibility = 'hidden';
    slot.frame = frame;
    slot.shell.append(frame);
    slot.loading = this.publication.render(frame, location, this.size).then(page => {
      if (generation !== this.generation || this.isDestroyed()) throw new Error('Stale page load');
      slot.page = page;
      frame.style.visibility = 'visible';
      return page;
    }).catch(error => {
      slot.failed = true;
      frame.remove();
      slot.frame = null;
      throw error;
    }).finally(() => { slot.loading = undefined; });
    return slot.loading;
  }

  private neighborhood(center: number, radius: number): number[] {
    const result: number[] = [];
    for (let distance = 0; distance <= radius; distance += 1) {
      for (const index of distance ? [center - distance, center + distance] : [center]) {
        if (index >= 0 && index < this.slots.length) result.push(index);
      }
    }
    return result;
  }

  /** Prioritize the destination, then visible pages. Never queue the whole crossed distance. */
  private warm(): void {
    if (this.isDestroyed() || this.state === 'opening' || this.state === 'reflowing') return;
    const visible = Math.round(this.visualIndex);
    const preloadRadius = this.backgroundPagination && this.state === 'ready'
      ? PRELOAD_RADIUS
      : 1;
    const wanted = [...new Set([
      ...this.neighborhood(this.targetIndex, 1),
      ...this.neighborhood(visible, this.backgroundPagination ? 3 : 1),
      ...this.neighborhood(this.targetIndex, preloadRadius),
    ])];
    let loading = this.slots.filter(slot => slot.loading).length;
    for (const index of wanted) {
      const slot = this.slots[index];
      if (loading >= 3) break;
      if (slot.page || slot.loading || slot.failed) continue;
      loading += 1;
      void this.ensure(index).catch(error => debugLog('preview-load-error', String(error))).finally(() => this.warm());
    }
    // Preserve already-rendered pages along the route until the cache needs space.
    const cached = this.slots.map((slot, index) => ({ slot, index })).filter(({ slot }) => slot.frame);
    const distance = (index: number): number => Math.min(Math.abs(index - visible), Math.abs(index - this.targetIndex));
    cached.sort((a, b) => distance(b.index) - distance(a.index));
    let excess = cached.length - (this.backgroundPagination ? MAX_RENDERED_PAGES : 3);
    for (const { slot, index } of cached) {
      if (excess <= 0) break;
      if (slot.loading || distance(index) <= 3) continue;
      slot.frame?.remove();
      slot.frame = null;
      slot.page = null;
      excess -= 1;
    }
  }

  private paint(index: number): void {
    this.visualIndex = index;
    this.track.style.transform = `translate3d(${-index * this.size.width}px,0,0)`;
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
