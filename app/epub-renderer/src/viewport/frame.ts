import type { ViewportSize } from './contracts';

let frameLoadSequence = 0;

/** Replace iframe HTML, ignoring the initial navigation of newly attached frames. */
export function loadFrame(frame: HTMLIFrameElement, html: string): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    const marker = String(++frameLoadSequence);
    const cleanup = (): void => {
      frame.removeEventListener('load', loaded);
      frame.removeEventListener('error', failed);
    };
    const loaded = (): void => {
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
export function createFrame(size: ViewportSize): HTMLIFrameElement {
  const frame = document.createElement('iframe');
  frame.className = 'helium-page-frame';
  frame.setAttribute('scrolling', 'no');
  frame.setAttribute('sandbox', 'allow-same-origin');
  sizeFrame(frame, size);
  return frame;
}

export function sizeFrame(frame: HTMLIFrameElement, size: ViewportSize): void {
  frame.width = String(size.width);
  frame.height = String(size.height);
}

/** Resolve after two frames so translated iframe content has been painted. */
export function nextPaint(): Promise<void> {
  return new Promise(resolve =>
    requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
  );
}
