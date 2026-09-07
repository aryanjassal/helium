// Owns the three-slot carousel: previous page, current page, and next page.
// A turn animates the track, rotates slots, then loads the newly exposed neighbor.

import { debugLog } from './debug';
import blankPageCss from './styles/blank-page.css?raw';

export type ViewportSize = { width: number; height: number };
export type PublicationLocation = {
  section: number;
  page?: number | 'last';
  cfi?: string;
};
export type RenderedPage = {
  section: number;
  page: number;
  pageCount: number;
  locator: string;
  progress: number;
};

type TurnDirection = 'forward' | 'backward';

export type ReaderAction = 'forward' | 'backward' | 'toggle-controls';
export type ReaderInput = {
  action: (action: ReaderAction) => void;
  drag: (deltaX: number) => void;
  release: (deltaX: number, velocityX: number) => void;
  cancel: () => void;
};

export interface Publication {
  prepare?(size: ViewportSize): Promise<void>;
  render(
    frame: HTMLIFrameElement,
    location: PublicationLocation,
    size: ViewportSize,
    input: ReaderInput,
  ): Promise<RenderedPage>;
  adjacent(
    page: RenderedPage,
    direction: TurnDirection,
  ): PublicationLocation | null;
}

export type ReaderState =
  | 'opening'
  | 'ready'
  | 'dragging'
  | 'turning'
  | 'reflowing'
  | 'destroyed';
type Slot = {
  frame: HTMLIFrameElement;
  page: RenderedPage | null;
  loadId: number;
};

export interface PageTransition {
  run(
    track: HTMLElement,
    width: number,
    direction: TurnDirection,
  ): Promise<void>;
  cancel(track: HTMLElement): void;
}

export class SlideTransition implements PageTransition {
  /** Slide the track by one page and resolve when the animation finishes. */
  public async run(
    track: HTMLElement,
    width: number,
    direction: TurnDirection,
  ): Promise<void> {
    const destination = direction === 'forward' ? -2 * width : 0;
    const animation = track.animate(
      [
        { transform: `translate3d(${-width}px,0,0)` },
        { transform: `translate3d(${destination}px,0,0)` },
      ],
      { duration: 260, easing: 'cubic-bezier(.2,.75,.2,1)', fill: 'forwards' },
    );
    await animation.finished;
  }

  /** Remove active track animations and their retained visual effects. */
  public cancel(track: HTMLElement): void {
    track.getAnimations().forEach((animation) => animation.cancel());
  }
}

export class ReaderViewport {
  private readonly track: HTMLDivElement;
  // Slots stay ordered previous/current/next; completed turns recycle the far slot.
  private readonly slots: Slot[] = [];
  private state: ReaderState = 'opening';
  private generation = 0;
  private heldDirection: TurnDirection | null = null;

  public constructor(
    private readonly viewer: HTMLElement,
    private size: ViewportSize,
    private readonly publication: Publication,
    private readonly transition: PageTransition = new SlideTransition(),
  ) {
    this.track = document.createElement('div');
    this.track.id = 'helium-page-track';
    this.viewer.replaceChildren(this.track);
    this.applySize(size);
    for (let index = 0; index < 3; index += 1) {
      const slot = { frame: createFrame(size), page: null, loadId: 0 };
      this.slots.push(slot);
      this.track.append(slot.frame);
    }
  }

  /** Populate the current page and its neighbors, then report the initial reading position. */
  public async open(location: PublicationLocation): Promise<RenderedPage> {
    this.setState('opening');
    const page = await this.populate(location);
    this.setState('ready');
    this.report(page);
    return page;
  }

  /** Request a forward turn; the turn guard ignores requests while the viewport is busy. */
  public async next(): Promise<void> {
    await this.turn('forward');
  }

  /** Request a backward turn through the same readiness and boundary checks. */
  public async previous(): Promise<void> {
    await this.turn('backward');
  }

  /** Remember the currently held direction, or clear it without interrupting an active turn. */
  public setHeldDirection(direction: TurnDirection | null): void {
    if (this.isDestroyed()) return;
    this.heldDirection = direction;
    this.continueHeldTurn();
  }

  /** Start one turn if a direction is held and the viewport is ready. */
  private continueHeldTurn(): void {
    if (this.state !== 'ready' || this.heldDirection === null) return;
    void this.turn(this.heldDirection).catch((error) => {
      debugLog('reader-held-turn-error', String(error));
    });
  }

  /** Update carousel dimensions and request repagination around the current saved location. */
  public resize(size: ViewportSize): void {
    if (size.width === this.size.width && size.height === this.size.height)
      return;
    const current = this.slots[1]?.page;
    if (!current || this.state === 'destroyed') return;
    this.size = size;
    this.applySize(size);
    this.slots.forEach((slot) => sizeFrame(slot.frame, size));
    void this.reflow({ section: current.section, cfi: current.locator });
  }

  /** Invalidate pending work, stop animations, and remove the carousel from the document. */
  public destroy(): void {
    this.heldDirection = null;
    this.generation += 1;
    this.setState('destroyed');
    this.transition.cancel(this.track);
    this.track.remove();
    this.slots.length = 0;
  }

  /** Rebuild pages for the new size, ignoring stale results; requests during a turn are skipped. */
  private async reflow(location: PublicationLocation): Promise<void> {
    if (this.state === 'turning') return;
    this.setState('reflowing');
    const generation = ++this.generation;
    try {
      await this.publication.prepare?.(this.size);
      if (generation !== this.generation || this.isDestroyed()) return;
      const page = await this.populate(location);
      if (generation !== this.generation || this.isDestroyed()) return;
      this.setState('ready');
      this.report(page);
    } catch (error) {
      this.setState('ready');
      debugLog('reader-reflow-error', String(error));
    }
  }

  /** Load the current page first, then prepare both neighboring slots in parallel. */
  private async populate(location: PublicationLocation): Promise<RenderedPage> {
    const current = await this.load(this.slots[1], location);
    const previous = this.publication.adjacent(current, 'backward');
    const next = this.publication.adjacent(current, 'forward');
    await Promise.all([
      previous ? this.load(this.slots[0], previous) : this.blank(this.slots[0]),
      next ? this.load(this.slots[2], next) : this.blank(this.slots[2]),
    ]);
    return current;
  }

  /** Guard against busy or boundary turns, animate, and settle the carousel into its new position. */
  private async turn(direction: TurnDirection): Promise<void> {
    if (this.state !== 'ready') return;
    const destination = this.slots[direction === 'forward' ? 2 : 0];
    if (!destination?.page) return;
    this.setState('turning');
    try {
      await this.transition.run(this.track, this.size.width, direction);
      if (this.isDestroyed()) return;
      await this.settleTurn(direction);
    } catch (error) {
      this.heldDirection = null;
      if (!this.isDestroyed()) this.setState('ready');
      throw error;
    }
  }

  /** Commit a completed turn, report its location, and refill the recycled slot before becoming ready. */
  private async settleTurn(direction: TurnDirection): Promise<void> {
    try {
      const recycled = this.rotateSlots(direction);
      this.resetTrack();
      this.transition.cancel(this.track);

      const current = this.slots[1].page!;
      this.report(current);
      const far = this.publication.adjacent(current, direction);
      if (far) await this.load(recycled, far);
      else await this.blank(recycled);
    } catch (error) {
      this.heldDirection = null;
      throw error;
    } finally {
      // Readiness includes preparing the next neighbor, not just finishing the animation.
      if (!this.isDestroyed()) this.setState('ready');
    }
  }

  /** Reorder slots and their DOM frames so the destination becomes the center page. */
  private rotateSlots(direction: TurnDirection): Slot {
    const recycled =
      direction === 'forward' ? this.slots.shift()! : this.slots.pop()!;
    if (direction === 'forward') {
      this.slots.push(recycled);
      this.track.append(recycled.frame);
    } else {
      this.slots.unshift(recycled);
      this.track.prepend(recycled.frame);
    }
    return recycled;
  }

  /** Center the track on the current slot after slot rotation. */
  private resetTrack(): void {
    this.track.style.transform = `translate3d(${-this.size.width}px,0,0)`;
  }

  /** Render a page into a slot and reject results superseded by recycling or destruction. */
  private async load(
    slot: Slot,
    location: PublicationLocation,
  ): Promise<RenderedPage> {
    // A recycled slot may have a newer request by the time rendering completes.
    const loadId = ++slot.loadId;
    slot.page = null;
    const page = await this.publication.render(
      slot.frame,
      location,
      this.size,
      this.input,
    );
    if (loadId !== slot.loadId || this.isDestroyed())
      throw new Error('Stale page load');
    slot.page = page;
    return page;
  }

  /** Invalidate a slot's pending render and replace its contents with a transparent empty page. */
  private async blank(slot: Slot): Promise<void> {
    slot.loadId += 1;
    slot.page = null;
    await loadFrame(
      slot.frame,
      `<!doctype html><html><head><style>${blankPageCss}</style></head><body></body></html>`,
    );
  }

  /** Route chapter tap actions to navigation or the native controls callback. */
  private readonly handleAction = (action: ReaderAction): void => {
    if (action === 'forward') void this.next();
    else if (action === 'backward') void this.previous();
    else window.HeliumReader?.onToggleControls();
  };

  private readonly input: ReaderInput = {
    action: this.handleAction,
    drag: (deltaX) => this.drag(deltaX),
    release: (deltaX, velocityX) => {
      void this.releaseDrag(deltaX, velocityX);
    },
    cancel: () => {
      void this.releaseDrag(0, 0);
    },
  };

  /** Move the track with the pointer, bounded to one page and only toward a loaded neighbor. */
  private drag(deltaX: number): void {
    if (this.state !== 'ready' && this.state !== 'dragging') return;
    const direction = deltaX < 0 ? 'forward' : 'backward';
    const destination = this.slots[direction === 'forward' ? 2 : 0];
    if (!destination?.page) return;
    if (this.state === 'ready') this.setState('dragging');
    const bounded = Math.max(
      -this.size.width,
      Math.min(deltaX, this.size.width),
    );
    this.track.style.transform = `translate3d(${-this.size.width + bounded}px,0,0)`;
  }

  /** Decide whether to commit the swipe, animate its remainder, and settle or restore the page. */
  private async releaseDrag(deltaX: number, velocityX: number): Promise<void> {
    if (this.state !== 'dragging') return;
    const width = this.size.width;
    const { bounded, direction, commit, destination } = resolveDrag(
      deltaX,
      velocityX,
      width,
    );
    this.setState('turning');
    const animation = this.animateDragRelease(bounded, destination, commit);
    await animation.finished;
    if (!commit) {
      this.track.style.transform = `translate3d(${-width}px,0,0)`;
      animation.cancel();
      if (!this.isDestroyed()) this.setState('ready');
      return;
    }
    await this.settleTurn(direction);
  }

  /** Animate from the dragged offset to either the next page or the original center. */
  private animateDragRelease(
    bounded: number,
    destination: number,
    commit: boolean,
  ): Animation {
    const width = this.size.width;
    return this.track.animate(
      [
        { transform: `translate3d(${-width + bounded}px,0,0)` },
        { transform: `translate3d(${destination}px,0,0)` },
      ],
      {
        duration: commit ? 170 : 190,
        easing: 'cubic-bezier(.16,.86,.24,1.06)',
        fill: 'forwards',
      },
    );
  }

  /** Send the current locator and progress to Android for reading-position persistence. */
  private report(page: RenderedPage): void {
    window.HeliumReader?.onRelocated(page.locator, page.progress);
  }

  /** Publish the viewport state and resume held navigation whenever it becomes ready. */
  private setState(state: ReaderState): void {
    this.state = state;
    this.viewer.dataset.readerState = state;
    // Resume from actual readiness, never queue key-repeat events or use a timer.
    if (state === 'ready') this.continueHeldTurn();
  }

  /** Check whether this viewport has been permanently disposed. */
  private isDestroyed(): boolean {
    return this.state === 'destroyed';
  }

  /** Update carousel CSS dimensions and reset its offset to the center slot. */
  private applySize(size: ViewportSize): void {
    this.track.style.setProperty('--reader-width', `${size.width}px`);
    this.track.style.setProperty('--reader-height', `${size.height}px`);
    this.track.style.transform = `translate3d(${-size.width}px,0,0)`;
  }
}

/** Use swipe distance and velocity to choose direction, commitment, and final track position. */
function resolveDrag(deltaX: number, velocityX: number, width: number) {
  const bounded = Math.max(-width, Math.min(deltaX, width));
  const isFlick = Math.abs(velocityX) >= 0.5;
  const directionSignal = isFlick ? velocityX : bounded;
  const direction: TurnDirection = directionSignal < 0 ? 'forward' : 'backward';
  const commit = Math.abs(bounded) >= width * 0.5 || isFlick;
  const destination = commit
    ? direction === 'forward'
      ? -2 * width
      : 0
    : -width;
  return { bounded, direction, commit, destination };
}

// Replacing srcdoc discards the previous document and its input listeners.
/** Replace an iframe's HTML and resolve on load, or reject on a frame loading error. */
export function loadFrame(
  frame: HTMLIFrameElement,
  html: string,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    frame.addEventListener('load', () => resolve(), { once: true });
    frame.addEventListener(
      'error',
      () => reject(new Error('EPUB iframe failed to load')),
      { once: true },
    );
    frame.srcdoc = html;
  });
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
