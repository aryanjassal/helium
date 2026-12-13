/** User-controlled values that can change EPUB pagination and presentation. */
export type ReadingStyle = {
  fontFamily: string;
  fontSize: number;
  lineHeight: number;
  alignment: string;
  background: string;
  foreground: string;
};

/** Colors repaint existing layout; these values determine page boundaries. */
export function sameTypography(first: ReadingStyle | undefined, second: ReadingStyle): boolean {
  return first?.fontFamily === second.fontFamily && first.fontSize === second.fontSize &&
    first.lineHeight === second.lineHeight && first.alignment === second.alignment;
}
