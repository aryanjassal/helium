import { InlineView } from "@likecoin/epub-ts";

// epub-ts 0.7 exports InlineView, but its constructor creates numeric width and
// height fields while the bundled managers call width() and height(). Adapt
// that mismatched contract without changing the library in node_modules.
const InlineViewBase = InlineView as unknown as new (...args: any[]) => any;

export class HeliumInlineView extends InlineViewBase {
  constructor(...args: any[]) {
    super(...args);
    Reflect.deleteProperty(this, "width");
    Reflect.deleteProperty(this, "height");
  }

  width(): number {
    return this._width > 0
      ? this._width
      : this.frame?.scrollWidth || this.elementBounds?.width || this.settings.width || 0;
  }

  height(): number {
    return this._height > 0
      ? this._height
      : this.frame?.scrollHeight || this.elementBounds?.height || this.settings.height || 0;
  }

  async render(request: unknown, show?: boolean): Promise<void> {
    await super.render(request, show);
    this.expand(true);

    const width = this.width();
    const height = Math.max(this.settings.height || 0, this.height());
    if (width > 0) this.element.style.width = `${width}px`;
    if (height > 0) this.element.style.height = `${height}px`;
    this.elementBounds = this.element.getBoundingClientRect();
  }
}
