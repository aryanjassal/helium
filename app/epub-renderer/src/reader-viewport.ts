import { debugLog } from "./debug";

export type ViewportSize = { width: number; height: number };
export type PublicationLocation = { section: number; page?: number | "last"; cfi?: string };
export type RenderedPage = {
  section: number;
  page: number;
  pageCount: number;
  locator: string;
  progress: number;
};

export type ReaderAction = "forward" | "backward" | "toggle-controls";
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
  adjacent(page: RenderedPage, direction: "forward" | "backward"): PublicationLocation | null;
}

export type ReaderState = "opening" | "ready" | "dragging" | "turning" | "reflowing" | "destroyed";
type Slot = { frame: HTMLIFrameElement; page: RenderedPage | null; loadId: number };

export interface PageTransition {
  run(track: HTMLElement, width: number, direction: "forward" | "backward"): Promise<void>;
  cancel(track: HTMLElement): void;
}

export class SlideTransition implements PageTransition {
  async run(track: HTMLElement, width: number, direction: "forward" | "backward"): Promise<void> {
    const destination = direction === "forward" ? -2 * width : 0;
    const animation = track.animate(
      [
        { transform: `translate3d(${-width}px,0,0)` },
        { transform: `translate3d(${destination}px,0,0)` },
      ],
      { duration: 260, easing: "cubic-bezier(.2,.75,.2,1)", fill: "forwards" },
    );
    await animation.finished;
  }

  cancel(track: HTMLElement): void {
    track.getAnimations().forEach((animation) => animation.cancel());
  }
}

export class ReaderViewport {
  private readonly track: HTMLDivElement;
  private readonly slots: Slot[] = [];
  private state: ReaderState = "opening";
  private generation = 0;

  constructor(
    private readonly viewer: HTMLElement,
    private size: ViewportSize,
    private readonly publication: Publication,
    private readonly transition: PageTransition = new SlideTransition(),
  ) {
    this.track = document.createElement("div");
    this.track.id = "helium-page-track";
    this.viewer.replaceChildren(this.track);
    this.applySize(size);
    for (let index = 0; index < 3; index += 1) {
      const slot = { frame: createFrame(size), page: null, loadId: 0 };
      this.slots.push(slot);
      this.track.append(slot.frame);
    }
  }

  async open(location: PublicationLocation): Promise<RenderedPage> {
    this.setState("opening");
    const page = await this.populate(location);
    this.setState("ready");
    this.report(page);
    return page;
  }

  async next(): Promise<void> {
    await this.turn("forward");
  }

  async previous(): Promise<void> {
    await this.turn("backward");
  }

  resize(size: ViewportSize): void {
    if (size.width === this.size.width && size.height === this.size.height) return;
    const current = this.slots[1]?.page;
    if (!current || this.state === "destroyed") return;
    this.size = size;
    this.applySize(size);
    this.slots.forEach((slot) => sizeFrame(slot.frame, size));
    void this.reflow({ section: current.section, cfi: current.locator });
  }

  destroy(): void {
    this.generation += 1;
    this.setState("destroyed");
    this.transition.cancel(this.track);
    this.track.remove();
    this.slots.length = 0;
  }

  private async reflow(location: PublicationLocation): Promise<void> {
    if (this.state === "turning") return;
    this.setState("reflowing");
    const generation = ++this.generation;
    try {
      await this.publication.prepare?.(this.size);
      if (generation !== this.generation || this.isDestroyed()) return;
      const page = await this.populate(location);
      if (generation !== this.generation || this.isDestroyed()) return;
      this.setState("ready");
      this.report(page);
    } catch (error) {
      this.setState("ready");
      debugLog("reader-reflow-error", String(error));
    }
  }

  private async populate(location: PublicationLocation): Promise<RenderedPage> {
    const current = await this.load(this.slots[1], location);
    const previous = this.publication.adjacent(current, "backward");
    const next = this.publication.adjacent(current, "forward");
    await Promise.all([
      previous ? this.load(this.slots[0], previous) : this.blank(this.slots[0]),
      next ? this.load(this.slots[2], next) : this.blank(this.slots[2]),
    ]);
    return current;
  }

  private async turn(direction: "forward" | "backward"): Promise<void> {
    if (this.state !== "ready") return;
    const destination = this.slots[direction === "forward" ? 2 : 0];
    if (!destination?.page) return;
    this.setState("turning");
    try {
      await this.transition.run(this.track, this.size.width, direction);
      await this.settleTurn(direction);
    } catch (error) {
      if (!this.isDestroyed()) this.setState("ready");
      throw error;
    }
  }

  private async settleTurn(direction: "forward" | "backward"): Promise<void> {
    try {
      const recycled = direction === "forward" ? this.slots.shift()! : this.slots.pop()!;
      if (direction === "forward") {
        this.slots.push(recycled);
        this.track.append(recycled.frame);
      } else {
        this.slots.unshift(recycled);
        this.track.prepend(recycled.frame);
      }
      this.track.style.transform = `translate3d(${-this.size.width}px,0,0)`;
      this.transition.cancel(this.track);

      const current = this.slots[1].page!;
      this.report(current);
      const far = this.publication.adjacent(current, direction);
      if (far) await this.load(recycled, far);
      else await this.blank(recycled);
    } finally {
      if (!this.isDestroyed()) this.setState("ready");
    }
  }

  private async load(slot: Slot, location: PublicationLocation): Promise<RenderedPage> {
    const loadId = ++slot.loadId;
    slot.page = null;
    const page = await this.publication.render(slot.frame, location, this.size, this.input);
    if (loadId !== slot.loadId || this.isDestroyed()) throw new Error("Stale page load");
    slot.page = page;
    return page;
  }

  private async blank(slot: Slot): Promise<void> {
    slot.loadId += 1;
    slot.page = null;
    await loadFrame(slot.frame, "<!doctype html><html><body style='margin:0;background:transparent'></body></html>");
  }

  private readonly handleAction = (action: ReaderAction): void => {
    if (action === "forward") void this.next();
    else if (action === "backward") void this.previous();
    else window.HeliumReader?.onToggleControls();
  };

  private readonly input: ReaderInput = {
    action: this.handleAction,
    drag: (deltaX) => this.drag(deltaX),
    release: (deltaX, velocityX) => { void this.releaseDrag(deltaX, velocityX); },
    cancel: () => { void this.releaseDrag(0, 0); },
  };

  private drag(deltaX: number): void {
    if (this.state !== "ready" && this.state !== "dragging") return;
    const direction = deltaX < 0 ? "forward" : "backward";
    const destination = this.slots[direction === "forward" ? 2 : 0];
    if (!destination?.page) return;
    if (this.state === "ready") this.setState("dragging");
    const bounded = Math.max(-this.size.width, Math.min(deltaX, this.size.width));
    this.track.style.transform = `translate3d(${-this.size.width + bounded}px,0,0)`;
  }

  private async releaseDrag(deltaX: number, velocityX: number): Promise<void> {
    if (this.state !== "dragging") return;
    const width = this.size.width;
    const bounded = Math.max(-width, Math.min(deltaX, width));
    const isFlick = Math.abs(velocityX) >= 0.5;
    const directionSignal = isFlick ? velocityX : bounded;
    const direction = directionSignal < 0 ? "forward" : "backward";
    const commit = Math.abs(bounded) >= width * 0.5 || isFlick;
    const destination = commit ? (direction === "forward" ? -2 * width : 0) : -width;
    this.setState("turning");
    const animation = this.track.animate(
      [
        { transform: `translate3d(${-width + bounded}px,0,0)` },
        { transform: `translate3d(${destination}px,0,0)` },
      ],
      {
        duration: commit ? 170 : 190,
        easing: "cubic-bezier(.16,.86,.24,1.06)",
        fill: "forwards",
      },
    );
    await animation.finished;
    if (!commit) {
      this.track.style.transform = `translate3d(${-width}px,0,0)`;
      animation.cancel();
      if (!this.isDestroyed()) this.setState("ready");
      return;
    }
    await this.settleTurn(direction);
  }

  private report(page: RenderedPage): void {
    window.HeliumReader?.onRelocated(page.locator, page.progress);
  }

  private setState(state: ReaderState): void {
    this.state = state;
    this.viewer.dataset.readerState = state;
    debugLog("reader-state", state);
  }

  private isDestroyed(): boolean {
    return this.state === "destroyed";
  }

  private applySize(size: ViewportSize): void {
    Object.assign(this.track.style, {
      display: "flex", position: "absolute", left: "0", top: "0",
      width: `${size.width * 3}px`, height: `${size.height}px`, margin: "0", padding: "0",
      overflow: "visible", transform: `translate3d(${-size.width}px,0,0)`, willChange: "transform",
    });
  }
}

export function loadFrame(frame: HTMLIFrameElement, html: string): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    frame.addEventListener("load", () => resolve(), { once: true });
    frame.addEventListener("error", () => reject(new Error("EPUB iframe failed to load")), { once: true });
    frame.srcdoc = html;
  });
}

function createFrame(size: ViewportSize): HTMLIFrameElement {
  const frame = document.createElement("iframe");
  frame.className = "helium-page-frame";
  frame.setAttribute("scrolling", "no");
  // Publisher scripts stay disabled. The trusted parent can still install input listeners.
  frame.setAttribute("sandbox", "allow-same-origin");
  sizeFrame(frame, size);
  return frame;
}

function sizeFrame(frame: HTMLIFrameElement, size: ViewportSize): void {
  Object.assign(frame.style, {
    display: "block", flex: `0 0 ${size.width}px`, width: `${size.width}px`, height: `${size.height}px`,
    margin: "0", padding: "0", border: "0", overflow: "hidden", background: "transparent",
    willChange: "transform",
  });
  frame.width = String(size.width);
  frame.height = String(size.height);
}
