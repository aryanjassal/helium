import type { RenderedPage, ViewportSize } from '../viewport/reader-viewport';

import { clamp } from '../shared/math';

// Hit slop combines a fixed physical allowance with a font-relative component.
const LINK_HIT_SLOP_HORIZONTAL_PX = 3;
const LINK_HIT_SLOP_VERTICAL_PX = 2;
const LINK_HIT_SLOP_HORIZONTAL_FONT_RATIO = 0.18;
const LINK_HIT_SLOP_VERTICAL_FONT_RATIO = 0.12;

type Candidate = RenderedPage['semantics']['actions'][number] & {
  linkIndex: number;
  rawLeft: number;
  rawTop: number;
  rawRight: number;
  rawBottom: number;
};

/** Capture native hit regions from the exact DOM layout used for the bitmap. */
export function extractPageSemantics(
  document: Document,
  sourceSection: number,
  size: ViewportSize,
): RenderedPage['semantics'] {
  const candidates: Candidate[] = [];
  const anchors = document.querySelectorAll<HTMLAnchorElement>('a[href]');
  for (const [linkIndex, anchor] of Array.from(anchors).entries()) {
    const target = anchor.getAttribute('href')?.trim();
    if (!target || /^javascript:/i.test(target)) continue;
    const type = /^(?:https?:|mailto:|tel:|\/\/)/i.test(target)
      ? 'external-link'
      : 'internal-link';
    const fontSize = Number.parseFloat(
      document.defaultView?.getComputedStyle(anchor).fontSize ?? '',
    ) || 0;
    const horizontalSlop = LINK_HIT_SLOP_HORIZONTAL_PX +
      fontSize * LINK_HIT_SLOP_HORIZONTAL_FONT_RATIO;
    const verticalSlop = LINK_HIT_SLOP_VERTICAL_PX +
      fontSize * LINK_HIT_SLOP_VERTICAL_FONT_RATIO;
    for (const rect of anchor.getClientRects()) {
      const left = clamp(rect.left - horizontalSlop, 0, size.width);
      const top = clamp(rect.top - verticalSlop, 0, size.height);
      const right = clamp(rect.right + horizontalSlop, 0, size.width);
      const bottom = clamp(rect.bottom + verticalSlop, 0, size.height);
      if (right - left < 1 || bottom - top < 1) continue;
      candidates.push({
        type,
        target,
        sourceSection,
        linkIndex,
        rawLeft: clamp(rect.left, 0, size.width),
        rawTop: clamp(rect.top, 0, size.height),
        rawRight: clamp(rect.right, 0, size.width),
        rawBottom: clamp(rect.bottom, 0, size.height),
        left,
        top,
        right,
        bottom,
      });
    }
  }
  preventFeatheringOverlap(candidates);
  return {
    actions: candidates.map(({
      linkIndex: _linkIndex,
      rawLeft: _rawLeft,
      rawTop: _rawTop,
      rawRight: _rawRight,
      rawBottom: _rawBottom,
      ...action
    }) => action),
  };
}

/** Keep hit slop from crossing into a different link's original territory. */
function preventFeatheringOverlap(regions: Candidate[]): void {
  for (let firstIndex = 0; firstIndex < regions.length; firstIndex += 1) {
    const first = regions[firstIndex];
    for (let secondIndex = firstIndex + 1; secondIndex < regions.length; secondIndex += 1) {
      const second = regions[secondIndex];
      if (first.linkIndex === second.linkIndex ||
        first.right <= second.left || second.right <= first.left ||
        first.bottom <= second.top || second.bottom <= first.top) continue;

      const horizontalGap = first.rawRight <= second.rawLeft
        ? second.rawLeft - first.rawRight
        : second.rawRight <= first.rawLeft
          ? first.rawLeft - second.rawRight
          : -1;
      const verticalGap = first.rawBottom <= second.rawTop
        ? second.rawTop - first.rawBottom
        : second.rawBottom <= first.rawTop
          ? first.rawTop - second.rawBottom
          : -1;
      if (horizontalGap < 0 && verticalGap < 0) continue;
      if (verticalGap >= horizontalGap) {
        if (first.rawBottom <= second.rawTop) {
          const boundary = (first.rawBottom + second.rawTop) / 2;
          first.bottom = Math.min(first.bottom, boundary);
          second.top = Math.max(second.top, boundary);
        } else {
          const boundary = (second.rawBottom + first.rawTop) / 2;
          second.bottom = Math.min(second.bottom, boundary);
          first.top = Math.max(first.top, boundary);
        }
      } else if (first.rawRight <= second.rawLeft) {
        const boundary = (first.rawRight + second.rawLeft) / 2;
        first.right = Math.min(first.right, boundary);
        second.left = Math.max(second.left, boundary);
      } else {
        const boundary = (second.rawRight + first.rawLeft) / 2;
        second.right = Math.min(second.right, boundary);
        first.left = Math.max(first.left, boundary);
      }
    }
  }
}
