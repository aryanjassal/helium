import type { ReaderInput } from './reader-viewport';

const DRAG_THRESHOLD_PX = 12;
const HORIZONTAL_DRAG_RATIO = 1.15;
const MAX_TAP_DURATION_MS = 450;
const RELEASE_VELOCITY_WINDOW_MS = 80;

/** Listeners belong to the current iframe document and disappear when srcdoc is replaced. */
export function installReaderInput(document: Document, input: ReaderInput): () => void {
  const handlers = createPointerHandlers(document, input);
  document.addEventListener('pointerdown', handlers.onPointerDown, {
    passive: true,
  });
  // Horizontal drags suppress native scrolling; other gestures retain browser behavior.
  document.addEventListener('pointermove', handlers.onPointerMove, {
    passive: false,
  });
  document.addEventListener('pointerup', handlers.onPointerUp, {
    passive: true,
  });
  document.addEventListener('pointercancel', handlers.onPointerCancel, { passive: true });
  return () => {
    document.removeEventListener('pointerdown', handlers.onPointerDown);
    document.removeEventListener('pointermove', handlers.onPointerMove);
    document.removeEventListener('pointerup', handlers.onPointerUp);
    document.removeEventListener('pointercancel', handlers.onPointerCancel);
  };
}

/** Keep gesture position, timing, and smoothed velocity together for one chapter document. */
function createPointerHandlers(document: Document, input: ReaderInput) {
  let activePointer: number | null = null;
  let dragging = false;
  let startX = 0;
  let startY = 0;
  let startedAt = 0;
  let moved = false;
  let lastX = 0;
  let lastTime = 0;
  let velocityX = 0;
  let curling = false;

  /** Start a gesture and reset its movement and velocity history. */
  const onPointerDown = (event: PointerEvent): void => {
    if (event.button !== 0 || !event.isPrimary || activePointer !== null) return;
    if ((event.target as Element | null)?.closest('a,button,input,textarea,select')) return;
    activePointer = event.pointerId;
    dragging = false;
    document.documentElement.setPointerCapture(event.pointerId);
    // Convert iframe coordinates before moving the page. Chromium touch screenX
    // can be iframe-relative when a scaled frame has pointer capture.
    const point = pointerPosition(document, event);
    startX = point.x;
    startY = point.y;
    startedAt = performance.now();
    lastX = point.x;
    lastTime = startedAt;
    velocityX = 0;
    curling = false;
    moved = false;
    input.begin?.();
  };

  /** Update drag velocity and hand predominantly horizontal movement to the carousel. */
  const onPointerMove = (event: PointerEvent): void => {
    if (event.pointerId !== activePointer) return;
    const point = pointerPosition(document, event);
    const dx = point.x - startX;
    const dy = point.y - startY;
    const now = performance.now();
    const elapsedSinceSample = now - lastTime;
    if (elapsedSinceSample > 0) {
      const instantaneousVelocity =
        (point.x - lastX) / elapsedSinceSample;
      velocityX = velocityX * 0.55 + instantaneousVelocity * 0.45;
      lastX = point.x;
      lastTime = now;
    }
    moved ||=
      Math.abs(dx) > DRAG_THRESHOLD_PX || Math.abs(dy) > DRAG_THRESHOLD_PX;
    if (
      dragging || (Math.abs(dx) > DRAG_THRESHOLD_PX &&
      Math.abs(dx) > Math.abs(dy) * HORIZONTAL_DRAG_RATIO)
    ) {
      dragging = true;
      event.preventDefault();
      if (input.curlEnabled?.()) {
        if (!curling) {
          curling = true;
          input.curlBegin?.(dx < 0 ? 'forward' : 'backward');
        }
        input.curlProgress?.(Math.min(1, Math.abs(dx) / document.documentElement.clientWidth));
      } else input.drag(dx);
    }
  };

  /** Finish a swipe or dispatch a short tap, leaving selection and interactive elements alone. */
  const onPointerCancel = (): void => {
    activePointer = null;
    dragging = false;
    if (curling) input.curlRelease?.(false, 0);
    curling = false;
    input.end?.();
    input.cancel();
  };

  const onPointerUp = (event: PointerEvent): void => {
    if (event.pointerId !== activePointer) return;
    activePointer = null;
    input.end?.();
    const selection = document.getSelection();
    if (selection && !selection.isCollapsed) {
      input.cancel();
      return;
    }
    const point = pointerPosition(document, event);
    const dx = point.x - startX;
    const dy = point.y - startY;
    const elapsed = performance.now() - startedAt;
    if (dragging) {
      dragging = false;
      const finalElapsed = performance.now() - lastTime;
      if (finalElapsed > 0 && finalElapsed < RELEASE_VELOCITY_WINDOW_MS) {
        velocityX =
          velocityX * 0.7 + ((point.x - lastX) / finalElapsed) * 0.3;
      }
      if (finalElapsed >= RELEASE_VELOCITY_WINDOW_MS) velocityX = 0;
      if (curling) {
        const commit = Math.abs(dx) >= document.documentElement.clientWidth * 0.22 ||
          Math.abs(velocityX) >= 0.5;
        input.curlRelease?.(commit, velocityX);
        curling = false;
      } else input.release(dx, velocityX);
      return;
    }
    if (
      moved ||
      elapsed > MAX_TAP_DURATION_MS ||
      (event.target as Element | null)?.closest(
        'a,button,input,textarea,select',
      )
    )
      return;
    /** Map the left, middle, and right screen thirds to previous page, controls, and next page. */
    dispatchTap(document, input, point.x);
  };

  return { onPointerDown, onPointerMove, onPointerUp, onPointerCancel };
}

function dispatchTap(
  document: Document,
  input: ReaderInput,
  viewportX: number,
): void {
  let view: Window | null = document.defaultView;
  while (view?.frameElement) view = view.parent;
  const screenWidth = view?.innerWidth || document.documentElement.clientWidth;
  if (viewportX < screenWidth / 3) input.action('backward');
  else if (viewportX > (screenWidth * 2) / 3) input.action('forward');
  else input.action('toggle-controls');
}


/** Map a captured pointer through scaled iframe bounds into the outer viewport. */
function pointerPosition(document: Document, event: PointerEvent): { x: number; y: number } {
  let x = event.clientX;
  let y = event.clientY;
  let view: Window | null = document.defaultView;
  while (view?.frameElement) {
    const frame = view.frameElement;
    const bounds = frame.getBoundingClientRect();
    x = bounds.left + x * bounds.width / frame.clientWidth;
    y = bounds.top + y * bounds.height / frame.clientHeight;
    view = view.parent;
  }
  return { x, y };
}
