import { debugLog } from './debug';
import { installReaderInput } from './reader-input';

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
  // Text semantics will add ordered grapheme geometry here without changing
  // the bitmap or action-region contracts.
};
export type RenderedPage = {
  section: number;
  page: number;
  pageCount: number;
  locator: string;
  progress: number;
  semantics: PageSemantics;
};

export type ReaderAction = 'forward' | 'backward' | 'toggle-controls';
export type ReaderInput = {
  begin?: () => void;
  end?: () => void;
  action: (action: ReaderAction) => void;
  drag: (deltaX: number) => void;
  release: (deltaX: number, velocityX: number) => void;
  cancel: () => void;
  curlEnabled?: () => boolean;
  curlBegin?: (direction: TurnDirection) => void;
  curlProgress?: (progress: number) => void;
  curlRelease?: (commit: boolean, velocityX: number) => void;
};

export interface Publication {
  prepare(size: ViewportSize, location?: PublicationLocation): Promise<void>;
  pagePosition(page: RenderedPage): { current: number; total: number };
  pageNumber(location: PublicationLocation): number;
  locationForPage(number: number): PublicationLocation;
  render(frame: HTMLIFrameElement, location: PublicationLocation, size: ViewportSize, input: ReaderInput): Promise<RenderedPage>;
  adjacent?(page: RenderedPage, direction: TurnDirection): PublicationLocation | null;
  resolveHref?(
    sourceSection: number,
    href: string,
    size: ViewportSize,
  ): Promise<PublicationLocation | null>;
  observePagination?(listener: () => void): () => void;
  paginationComplete?(): boolean;
  startPagination?(size: ViewportSize): void;
}

const PRELOAD_RADIUS = 16;
const MAX_RENDERED_PAGES = PRELOAD_RADIUS * 2 + 1;
const SEEK_ANIMATION_DURATION_MS = 500;
const OVERVIEW_COAST_MIN_DISTANCE_RATIO = 0.1;
let frameLoadSequence = 0;

type TurnDirection = 'forward' | 'backward';
export type ReaderState = 'opening' | 'ready' | 'dragging' | 'scrubbing' | 'turning' | 'reflowing' | 'destroyed';
type Slot = {
  shell: HTMLDivElement;
  frame: HTMLIFrameElement | null;
  page: RenderedPage | null;
  loading?: Promise<RenderedPage>;
  failed?: boolean;
};

// Every page has a permanent lightweight shell. Only a bounded neighborhood owns
// chapter iframes; loaded frames never move in the DOM during navigation.
export class ReaderViewport {
  private readonly removeInput: () => void;
  private readonly removePaginationListener: () => void;
  private readonly track: HTMLDivElement;
  private slots: Slot[] = [];
  private state: ReaderState = 'opening';
  private generation = 0;
  private motionId = 0;
  private animationFrame = 0;
  private cancelMotion: (() => void) | null = null;
  private currentIndex = 0;
  private visualIndex = 0;
  private targetIndex = 0;
  private dragOrigin = 0;
  private pendingSize: ViewportSize | null = null;
  private pendingConfigure: (() => void) | null = null;
  private pendingLocation: (() => PublicationLocation) | null = null;
  private heldDirection: TurnDirection | null = null;
  private pendingPagination = false;
  private inputActive = false;
  private curlEnabled = false;
  private curlDirection: TurnDirection | null = null;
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
    this.removeInput = installReaderInput(viewer.ownerDocument, this.input);
    this.removePaginationListener = this.publication.observePagination?.(
      () => this.paginationChanged(),
    ) ?? (() => {});
  }

  public async open(location: PublicationLocation): Promise<RenderedPage> {
    this.setState('opening');
    await this.publication.prepare(this.size, location);
    const page = await this.populate(location);
    if (this.isDestroyed()) throw new Error('Reader closed');
    this.report(page);
    this.setState('ready');
    this.warm();
    if (this.backgroundPagination) {
      this.publication.startPagination?.(this.size);
      this.reportPaginationComplete();
    }
    return page;
  }

  public async next(): Promise<void> { await this.turn('forward'); }
  public async previous(): Promise<void> { await this.turn('backward'); }

  public setPageAnimation(animation: 'slide' | 'curl'): void {
    this.curlEnabled = animation === 'curl';
  }

  /**
   * Position a non-interactive staging viewport on an absolute, one-based page.
   * Unlike normal navigation this does not animate or publish a relocation.
   */
  public async prepareSnapshotPage(number: number): Promise<RenderedPage | null> {
    if (this.state !== 'ready' || this.inputActive || !Number.isFinite(number)) return null;
    const target = Math.max(1, Math.min(Math.round(number), this.slots.length));
    this.stopMotion();
    const motion = this.motionId;
    // Absolute bitmap requests must not reuse the mutable carousel slot at the
    // same ordinal. Pagination reconciliation can reindex those slots while an
    // old page object is still attached. Resolve the ordinal to a publication
    // location and render it through the identity-keyed bitmap slot instead.
    const page = await this.prepareBitmapLocation(this.publication.locationForPage(target));
    if (this.isDestroyed() || motion !== this.motionId) return null;
    return page;
  }

  /** Return the settled current page after its viewport-local pixels are painted. */
  public async prepareCurrentBitmapPage(): Promise<RenderedPage | null> {
    if (this.state !== 'ready' || this.inputActive) return null;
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
    if (this.state !== 'ready' || this.inputActive) return null;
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
    if (this.state !== 'ready' || this.inputActive) return null;
    const location = await this.publication.resolveHref?.(
      sourceSection,
      href,
      this.size,
    );
    return location ? this.prepareBitmapLocation(location) : null;
  }

  /** Commit a curl only after the native overlay has reached its final frame. */
  public commitCurl(direction: TurnDirection): void {
    const target = this.currentIndex + (direction === 'forward' ? 1 : -1);
    if (target < 0 || target >= this.slots.length) return;
    const page = this.slots[target]?.page;
    if (!page) return;
    this.currentIndex = this.targetIndex = target;
    this.paint(target);
    this.report(page);
    this.setState('ready');
    this.warm();
  }

  public cancelCurl(): void {
    this.curlDirection = null;
    if (this.state === 'dragging') this.setState('ready');
  }

  /** Leaving overview cancels momentum and fixes the nearest page in place immediately. */
  public setOverview(visible: boolean): void {
    this.viewer.classList.toggle('reader-overview', visible);
    if (!visible) this.focusPage(Math.round(this.visualIndex));
  }

  public setHeldDirection(direction: TurnDirection | null): void {
    if (this.isDestroyed()) return;
    this.heldDirection = direction;
    this.continueHeldTurn();
  }

  private continueHeldTurn(): void {
    if (this.state === 'ready' && this.heldDirection) void this.turn(this.heldDirection);
  }

  public resize(size: ViewportSize): void {
    this.pendingSize = size.width === this.size.width && size.height === this.size.height ? null : size;
    this.drainUpdates();
  }

  public configure(update: () => void): void {
    this.pendingConfigure = update;
    this.drainUpdates();
  }

  /** Slider seeks may retarget a running slide immediately from its visible position. */
  public goTo(location: () => PublicationLocation): void {
    if (this.isDestroyed()) return;
    if (this.state === 'opening' || this.state === 'reflowing' || this.pendingConfigure || this.pendingSize) {
      this.pendingLocation = location;
      return;
    }
    void this.navigate(this.publication.pageNumber(location()) - 1, SEEK_ANIMATION_DURATION_MS);
  }

  /** Scrubbing follows fractional pages immediately; releasing applies only the final spring. */
  public scrubTo(page: number, finished = false): void {
    if (!Number.isFinite(page) || this.isDestroyed() || this.state === 'opening' || this.state === 'reflowing') return;
    const index = Math.max(0, Math.min(page - 1, this.slots.length - 1));
    if (finished) {
      void this.navigate(Math.round(index), 0, 0);
      return;
    }
    this.stopMotion();
    this.setState('scrubbing');
    this.targetIndex = Math.round(index);
    this.paint(index);
    this.warm();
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
    if (this.pendingLocation) {
      const location = this.pendingLocation;
      this.pendingLocation = null;
      this.goTo(location);
      return true;
    }
    return false;
  }

  public destroy(): void {
    this.heldDirection = null;
    this.generation += 1;
    this.stopMotion();
    this.setState('destroyed');
    this.removeInput();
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
      this.report(page);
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
    if (this.state !== 'ready' || this.inputActive) {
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
    if (position.current - 1 === this.currentIndex && position.total === this.slots.length) {
      this.report(page);
      return;
    }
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
    this.report(page);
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
    slot.loading = this.publication.render(frame, location, this.size, this.input).then(page => {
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

  private async turn(direction: TurnDirection): Promise<void> {
    if (this.state !== 'ready') return;
    const target = this.currentIndex + (direction === 'forward' ? 1 : -1);
    if (target < 0 || target >= this.slots.length) return;
    await this.navigate(target, 260);
  }

  private focusPage(index: number): void {
    if (this.isDestroyed() || this.state === 'opening' || this.state === 'reflowing') return;
    this.stopMotion();
    const motion = this.motionId;
    const target = Math.max(0, Math.min(index, this.slots.length - 1));
    this.targetIndex = target;
    this.setState('turning');
    this.paint(target);
    const loaded = this.ensure(target);
    this.warm();
    void loaded.then(page => {
      if (this.isDestroyed() || motion !== this.motionId) return;
      this.currentIndex = target;
      this.report(page);
      this.setState('ready');
      this.warm();
    }).catch(error => { if (motion === this.motionId) this.fail(error); });
  }

  private async navigate(target: number, duration: number, springVelocity?: number): Promise<void> {
    this.stopMotion();
    const motion = this.motionId;
    this.targetIndex = Math.max(0, Math.min(Math.round(target), this.slots.length - 1));
    this.setState('turning');
    // Start destination text immediately, while the blank page shells can already slide.
    const loaded = this.ensure(this.targetIndex);
    loaded.catch(() => {});
    this.warm();
    try {
      if (springVelocity === undefined) await this.animateMotion(this.targetIndex, duration);
      else await this.animateSpring(this.targetIndex, springVelocity);
      if (motion !== this.motionId || this.isDestroyed()) return;
      const page = await loaded;
      if (motion !== this.motionId || this.isDestroyed()) return;
      this.currentIndex = this.targetIndex;
      this.report(page);
      this.setState('ready');
      this.warm();
    } catch (error) {
      if (motion === this.motionId) this.fail(error);
    }
  }

  /** Ease out over the real page distance; subsequent seeks start at the current frame. */
  private animateMotion(target: number, duration: number): Promise<void> {
    const start = this.visualIndex;
    const started = performance.now();
    return new Promise(resolve => {
      this.cancelMotion = resolve;
      const tick = (now: number): void => {
        const elapsed = Math.min(1, (now - started) / duration);
        const eased = 1 - Math.pow(1 - elapsed, 3);
        this.paint(start + (target - start) * eased);
        this.warm();
        if (elapsed < 1) this.animationFrame = requestAnimationFrame(tick);
        else { this.cancelMotion = null; resolve(); }
      };
      this.animationFrame = requestAnimationFrame(tick);
    });
  }

  private stopMotion(): void {
    this.motionId += 1;
    cancelAnimationFrame(this.animationFrame);
    this.cancelMotion?.();
    this.cancelMotion = null;
  }

  private paint(index: number): void {
    this.visualIndex = index;
    this.track.style.transform = `translate3d(${-index * this.size.width}px,0,0)`;
  }

  private readonly input: ReaderInput = {
    begin: () => { this.inputActive = true; },
    end: () => {
      this.inputActive = false;
      queueMicrotask(() => this.drainUpdates());
    },
    action: action => {
      if ((action === 'forward' || action === 'backward') && this.input.curlEnabled?.()) {
        this.input.curlBegin?.(action);
        if (this.curlDirection) this.input.curlRelease?.(true, action === 'forward' ? -1 : 1);
      } else if (action === 'forward') void this.next();
      else if (action === 'backward') void this.previous();
      else window.HeliumReader?.onToggleControls();
    },
    drag: deltaX => this.drag(deltaX),
    release: (deltaX, velocityX) => this.releaseDrag(deltaX, velocityX),
    cancel: () => { if (this.state === 'dragging') void this.navigate(Math.round(this.visualIndex), 190, this.viewer.classList.contains('reader-overview') ? 0 : undefined); },
    curlEnabled: () => this.curlEnabled && !this.viewer.classList.contains('reader-overview'),
    curlBegin: direction => {
      if (this.state !== 'ready') return;
      const target = this.currentIndex + (direction === 'forward' ? 1 : -1);
      if (target < 0 || target >= this.slots.length || !this.slots[target]?.page) return;
      this.curlDirection = direction;
      this.setState('dragging');
      window.HeliumReader?.onCurlBegin?.(direction);
    },
    curlProgress: progress => {
      if (this.curlDirection) window.HeliumReader?.onCurlProgress?.(progress);
    },
    curlRelease: (commit, velocityX) => {
      if (!this.curlDirection) return;
      window.HeliumReader?.onCurlRelease?.(commit, velocityX);
      this.curlDirection = null;
      if (!commit) this.setState('ready');
    },
  };

  private drag(deltaX: number): void {
    if (this.state !== 'ready' && this.state !== 'dragging' && this.state !== 'turning') return;
    if (this.state !== 'dragging') {
      this.stopMotion();
      this.dragOrigin = this.visualIndex;
      this.setState('dragging');
    }
    const index = this.dragOrigin - deltaX / this.visualScale() / this.size.width;
    this.paint(Math.max(0, Math.min(index, this.slots.length - 1)));
    this.targetIndex = Math.round(this.visualIndex);
    this.warm();
  }

  private releaseDrag(deltaX: number, velocityX: number): void {
    if (this.state !== 'dragging') return;
    const velocity = velocityX / this.visualScale();
    const overview = this.viewer.classList.contains('reader-overview');
    const distance = Math.abs(deltaX / this.visualScale());
    const fastFlick = distance >= this.size.width * OVERVIEW_COAST_MIN_DISTANCE_RATIO &&
      Math.abs(velocityX) > 1.2;
    const longFlick = distance > this.size.width * 0.85 && Math.abs(velocityX) > 0.5;
    if (overview && (fastFlick || longFlick)) {
      void this.coast(-velocity / this.size.width * 1000);
      return;
    }
    const target = Math.abs(velocity) >= 0.5
      ? (velocity < 0 ? Math.floor(this.visualIndex) + 1 : Math.ceil(this.visualIndex) - 1)
      : Math.round(this.visualIndex);
    void this.navigate(target, 220, overview ? -velocity / this.size.width * 1000 : undefined);
  }

  /** Coast with exponential friction, then hand the remaining velocity to a spring. */
  private async coast(initialVelocity: number): Promise<void> {
    this.stopMotion();
    const motion = this.motionId;
    this.setState('turning');
    let velocity = Math.max(-25, Math.min(initialVelocity, 25));
    let last = performance.now();
    await new Promise<void>(resolve => {
      this.cancelMotion = resolve;
      const tick = (now: number): void => {
        const dt = Math.max(0, (now - last) / 1000);
        last = now;
        const decay = Math.exp(-4.2 * dt);
        const next = this.visualIndex + velocity * (1 - decay) / 4.2;
        velocity *= decay;
        const bounded = Math.max(0, Math.min(next, this.slots.length - 1));
        this.paint(bounded);
        this.targetIndex = Math.round(Math.max(0, Math.min(bounded + velocity / 4.2, this.slots.length - 1)));
        this.warm();
        if (next !== bounded || Math.abs(velocity) < 0.16) {
          if (next !== bounded) velocity = 0;
          this.cancelMotion = null;
          resolve();
        } else this.animationFrame = requestAnimationFrame(tick);
      };
      this.animationFrame = requestAnimationFrame(tick);
    });
    if (motion !== this.motionId || this.isDestroyed()) return;
    await this.navigate(Math.round(this.visualIndex), 0, velocity);
  }

  /** Underdamped spring: continuous position and velocity with a small settling overshoot. */
  private animateSpring(target: number, initialVelocity: number): Promise<void> {
    const displacement = this.visualIndex - target;
    const damping = 11.7;
    const frequency = Math.sqrt(18 * 18 - damping * damping);
    const sine = (initialVelocity + damping * displacement) / frequency;
    const started = performance.now();
    return new Promise(resolve => {
      this.cancelMotion = resolve;
      const tick = (now: number): void => {
        const t = (now - started) / 1000;
        const decay = Math.exp(-damping * t);
        const wave = displacement * Math.cos(frequency * t) + sine * Math.sin(frequency * t);
        const offset = decay * wave;
        const velocity = decay * (-damping * wave + frequency * (-displacement * Math.sin(frequency * t) + sine * Math.cos(frequency * t)));
        this.paint(Math.max(0, Math.min(target + offset, this.slots.length - 1)));
        this.warm();
        if ((Math.abs(offset) < 0.0006 && Math.abs(velocity) < 0.015) || t >= 1.2) {
          this.paint(target);
          this.cancelMotion = null;
          resolve();
        } else this.animationFrame = requestAnimationFrame(tick);
      };
      this.animationFrame = requestAnimationFrame(tick);
    });
  }

  private visualScale(): number {
    return this.viewer.getBoundingClientRect().width / this.size.width || 1;
  }

  private report(page: RenderedPage): void {
    window.HeliumReader?.onRelocated(page.locator, page.progress);
    const position = this.publication.pagePosition(page);
    window.HeliumReader?.onPagination(position.current, position.total);
  }

  private setState(state: ReaderState): void {
    this.state = state;
    this.viewer.dataset.readerState = state;
    if (state === 'ready' && !this.drainUpdates()) {
      window.HeliumReader?.onReaderSettled?.();
      this.continueHeldTurn();
    }
  }

  private fail(error: unknown): void {
    if (this.isDestroyed()) return;
    this.heldDirection = null;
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

// Replacing srcdoc discards the previous document and its input listeners.
/** Replace an iframe's HTML and resolve on load, or reject on a frame loading error. */
export function loadFrame(
  frame: HTMLIFrameElement,
  html: string,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    const marker = String(++frameLoadSequence);
    const cleanup = (): void => {
      frame.removeEventListener('load', loaded);
      frame.removeEventListener('error', failed);
    };
    const loaded = (): void => {
      // A newly attached iframe may finish its initial navigation after this
      // listener is installed. Only this marked srcdoc may complete the render.
      const element = frame.contentDocument?.querySelector<HTMLMetaElement>(
        `meta[data-helium-frame-load="${marker}"]`,
      );
      if (!element) return;
      element.remove();
      cleanup();
      resolve();
    };
    const failed = (): void => {
      cleanup();
      reject(new Error('EPUB iframe failed to load'));
    };
    frame.addEventListener('load', loaded);
    frame.addEventListener('error', failed);
    frame.srcdoc = markFrameSource(html, marker);
  });
}

function markFrameSource(html: string, marker: string): string {
  const element = `<meta data-helium-frame-load="${marker}">`;
  return /<head(?:\s[^>]*)?>/iu.test(html)
    ? html.replace(/<head(?:\s[^>]*)?>/iu, match => match + element)
    : element + html;
}

/** Create a sized page iframe with publisher scripts disabled. */
function createFrame(size: ViewportSize): HTMLIFrameElement {
  const frame = document.createElement('iframe');
  frame.className = 'helium-page-frame';
  frame.setAttribute('scrolling', 'no');
  // Publisher scripts stay disabled. The trusted parent can still install input listeners.
  frame.setAttribute('sandbox', 'allow-same-origin');
  /** Update the iframe's intrinsic dimensions to match the viewport. */
  sizeFrame(frame, size);
  return frame;
}

function sizeFrame(frame: HTMLIFrameElement, size: ViewportSize): void {
  frame.width = String(size.width);
  frame.height = String(size.height);
}

/** Resolve after two frames so iframe visibility and its translated column are painted. */
function nextPaint(): Promise<void> {
  return new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
}
