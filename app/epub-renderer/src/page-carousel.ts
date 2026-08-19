import { debugLog } from "./debug";

export type ViewportSize = { width: number; height: number };
export type PagePosition = { section: number; page: number | "last"; cfi?: string };
export type LoadedPage = { section: number; page: number; pageCount: number; globalPage: number; totalPages: number; locator: string; progress: number };

export interface PageProvider {
  prepare?(size: ViewportSize): Promise<void>;
  load(frame: HTMLIFrameElement, position: PagePosition, size: ViewportSize): Promise<LoadedPage>;
  adjacent(page: LoadedPage, direction: "forward" | "backward"): PagePosition | null;
}

type Slot = { frame: HTMLIFrameElement; loaded: LoadedPage | null; loading: Promise<LoadedPage> | null };

export class PageCarousel {
  private track: HTMLDivElement;
  private slots: Slot[] = [];
  private animating = false;

  constructor(private viewer: HTMLElement, private size: ViewportSize, private provider: PageProvider) {
    this.track = document.createElement("div");
    this.track.id = "helium-page-track";
    this.viewer.replaceChildren(this.track);
    this.applySize(size);
    for (let index = 0; index < 3; index += 1) {
      const slot = { frame: createFrame(size), loaded: null, loading: null };
      this.slots.push(slot);
      this.track.append(slot.frame);
    }
  }

  async initialize(position: PagePosition): Promise<LoadedPage> {
    const current = await this.loadSlot(this.slots[1], position);
    const previous = this.provider.adjacent(current, "backward");
    const next = this.provider.adjacent(current, "forward");
    await Promise.all([
      previous ? this.loadSlot(this.slots[0], previous) : this.blankSlot(this.slots[0]),
      next ? this.loadSlot(this.slots[2], next) : this.blankSlot(this.slots[2]),
    ]);
    this.report(current);
    this.log("carousel-ready");
    return current;
  }

  async next(): Promise<void> {
    await this.turn("forward");
  }

  async previous(): Promise<void> {
    await this.turn("backward");
  }

  resize(size: ViewportSize): void {
    if (size.width === this.size.width && size.height === this.size.height) return;
    this.size = size;
    this.applySize(size);
    this.slots.forEach((slot) => sizeFrame(slot.frame, size));
    const current = this.slots[1].loaded;
    if (current) void this.reflow(size, current);
  }

  private async reflow(size: ViewportSize, current: LoadedPage): Promise<void> {
    await this.provider.prepare?.(size);
    await this.initialize({ section: current.section, page: current.page });
  }

  destroy(): void {
    this.track.getAnimations().forEach((animation) => animation.cancel());
    this.track.remove();
    this.slots = [];
  }

  private async turn(direction: "forward" | "backward"): Promise<void> {
    if (this.animating) return;
    const destinationIndex = direction === "forward" ? 2 : 0;
    const destination = this.slots[destinationIndex];
    if (!destination.loading && !destination.loaded) return;
    this.animating = true;
    try {
      if (destination.loading) await destination.loading;
      if (!destination.loaded) return;
      const width = this.size.width;
      const destinationOffset = direction === "forward" ? -2 * width : 0;
      const animation = this.track.animate(
        [
          { transform: `translate3d(${-width}px,0,0)` },
          { transform: `translate3d(${destinationOffset}px,0,0)` },
        ],
        { duration: 280, easing: "cubic-bezier(.2,.7,.2,1)", fill: "forwards" },
      );
      await animation.finished;

      let recycled: Slot;
      if (direction === "forward") {
        recycled = this.slots.shift()!;
        this.slots.push(recycled);
        this.track.append(recycled.frame);
      } else {
        recycled = this.slots.pop()!;
        this.slots.unshift(recycled);
        this.track.prepend(recycled.frame);
      }
      this.track.style.transform = `translate3d(${-width}px,0,0)`;
      animation.cancel();

      const current = this.slots[1].loaded!;
      this.report(current);
      const farDirection = direction === "forward" ? "forward" : "backward";
      const farPage = this.provider.adjacent(current, farDirection);
      if (farPage) void this.loadSlot(recycled, farPage);
      else this.blankSlot(recycled);
      this.log("carousel-page-settled");
    } finally {
      this.animating = false;
    }
  }

  private loadSlot(slot: Slot, position: PagePosition): Promise<LoadedPage> {
    slot.loaded = null;
    slot.loading = this.provider.load(slot.frame, position, this.size).then((loaded) => {
      slot.loaded = loaded;
      slot.loading = null;
      return loaded;
    }).catch((error) => {
      slot.loading = null;
      debugLog("carousel-slot-error", { position, error: String(error) });
      throw error;
    });
    return slot.loading;
  }

  private blankSlot(slot: Slot): Promise<LoadedPage> {
    slot.loaded = null;
    slot.loading = null;
    slot.frame.srcdoc = "<!doctype html><html><body style='margin:0;background:transparent'></body></html>";
    return Promise.resolve({ section: -1, page: 0, pageCount: 0, globalPage: 0, totalPages: 0, locator: "", progress: 0 });
  }

  private report(page: LoadedPage): void {
    window.HeliumReader?.onRelocated(page.locator, page.progress);
  }

  private applySize(size: ViewportSize): void {
    Object.assign(this.track.style, {
      display: "flex",
      position: "absolute",
      left: "0",
      top: "0",
      width: `${size.width * 3}px`,
      height: `${size.height}px`,
      margin: "0",
      padding: "0",
      overflow: "visible",
      transform: `translate3d(${-size.width}px,0,0)`,
      willChange: "transform",
    });
  }

  private log(event: string): void {
    debugLog(event, {
      current: this.slots[1]?.loaded,
      viewport: this.size,
      trackRect: this.track.getBoundingClientRect(),
      slots: this.slots.map((slot) => ({ page: slot.loaded, rect: slot.frame.getBoundingClientRect() })),
    });
  }
}

function createFrame(size: ViewportSize): HTMLIFrameElement {
  const frame = document.createElement("iframe");
  frame.className = "helium-page-frame";
  frame.setAttribute("scrolling", "no");
  frame.setAttribute("sandbox", "allow-same-origin");
  sizeFrame(frame, size);
  return frame;
}

function sizeFrame(frame: HTMLIFrameElement, size: ViewportSize): void {
  Object.assign(frame.style, {
    display: "block",
    flex: `0 0 ${size.width}px`,
    width: `${size.width}px`,
    height: `${size.height}px`,
    margin: "0",
    padding: "0",
    border: "0",
    overflow: "hidden",
    background: "transparent",
  });
  frame.width = String(size.width);
  frame.height = String(size.height);
}
