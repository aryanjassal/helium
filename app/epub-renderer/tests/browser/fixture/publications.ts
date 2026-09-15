import type { Book } from '@likecoin/epub-ts';
import type { ReadingStyle } from '../../../src/publication/reading-style';
import type { Publication, PublicationLocation, RenderedPage } from '../../../src/viewport/reader-viewport';

import { EpubPublication } from '../../../src/publication/epub-publication';
import alignmentHtml from './alignment.html?raw';

export const defaultStyle: ReadingStyle = {
  fontFamily: 'serif', fontSize: 18, lineHeight: 1.6,
  alignment: 'left', background: '#181818', foreground: '#dadada',
};

export type PublisherAlignment = 'none' | 'body-right' | 'body-left-important' | 'html-center';
export type ResourceFixture = 'large-image' | 'delayed-font' | 'style-csp';

/** Supply already-loaded chapter markup; EPUB archive parsing is outside these layout tests. */
export function prosePublication(
  style: ReadingStyle,
  alignment?: PublisherAlignment,
  cacheKey?: string,
  backgroundGate?: Promise<void>,
  resourceFixture?: ResourceFixture,
): EpubPublication {
  const markup = resourceFixture
    ? [resourceChapter(resourceFixture)]
    : alignment === undefined ? [140, 90, 110].map(paragraphs) : [alignmentChapter(alignment)];
  const chapters = markup.map((html, index) => ({
    cfiBase: `/6/${(index + 1) * 2}`,
    render: async () => {
      if (index > 0) await backgroundGate;
      return html;
    },
  }));
  // This fixture implements the small loaded-book contract consumed by EpubPublication.
  const book = {
    spine: { length: chapters.length, get: (index: number) => chapters[index] },
    load() {},
    locations: { percentageFromCfi: () => 0.5 },
  } as unknown as Book;
  const publication = new EpubPublication(
    book,
    style.background,
    style.foreground,
    '#bb99ff',
    cacheKey,
  );
  publication.setStyle(style);
  return publication;
}

function resourceChapter(resource: ResourceFixture): string {
  const chapter = document.implementation.createHTMLDocument('Resource readiness fixture');
  if (resource === 'large-image') {
    const image = chapter.createElement('img');
    image.src = '/delayed-large-image.png';
    image.alt = 'Delayed large illustration';
    chapter.body.append(image);
  } else if (resource === 'delayed-font') {
    const style = chapter.createElement('style');
    style.textContent = '@font-face { font-family: delayed; src: url("/delayed-font.woff2"); } ' +
      'body { font-family: delayed !important; }';
    chapter.head.append(style);
  } else {
    const policy = chapter.createElement('meta');
    policy.httpEquiv = 'Content-Security-Policy';
    policy.content = "default-src 'none'; style-src 'self' 'unsafe-inline'; script-src 'none'";
    chapter.head.append(policy);
  }
  chapter.body.append(...Array.from({ length: 20 }, (_, index) => {
    const paragraph = chapter.createElement('p');
    paragraph.textContent = `Resource paragraph ${index + 1}. Layout must wait until its assets settle.`;
    return paragraph;
  }));
  return chapter.documentElement.outerHTML;
}

function paragraphs(count: number): string {
  const chapter = document.implementation.createHTMLDocument('Pagination fixture');
  for (let index = 0; index < count; index += 1) {
    const paragraph = chapter.createElement('p');
    paragraph.textContent = `Paragraph ${index + 1}. The quiet reader turned a page and continued through the story.`;
    chapter.body.append(paragraph);
  }
  return chapter.documentElement.outerHTML;
}

function alignmentChapter(alignment: PublisherAlignment): string {
  const chapter = new DOMParser().parseFromString(alignmentHtml, 'text/html');
  const rules = {
    none: '', 'body-right': 'body { text-align: right; }',
    'body-left-important': 'body { text-align: left !important; }',
    'html-center': 'html { text-align: center; }',
  };
  const stylesheet = chapter.createElement('style');
  stylesheet.textContent = rules[alignment];
  chapter.head.append(stylesheet);
  return chapter.documentElement.outerHTML;
}

/** Cheap pages isolate cache/navigation behavior from font, image, and chapter layout cost. */
export class LargePublication implements Publication {
  private readonly gates = new Map<number, { wait: Promise<void>; release: () => void }>();

  public async prepare(): Promise<void> {}

  public async render(_frame: HTMLIFrameElement, location: PublicationLocation): Promise<RenderedPage> {
    const page = typeof location.page === 'number' ? location.page : 0;
    await this.gates.get(page + 1)?.wait;
    return {
      section: 0,
      page,
      pageCount: 1001,
      locator: `page-${page}`,
      progress: page / 1000,
      semantics: { actions: [] },
    };
  }

  public pagePosition(page: RenderedPage): { current: number; total: number } {
    return { current: page.page + 1, total: 1001 };
  }

  public pageNumber(location: PublicationLocation): number {
    return Number(location.page ?? 0) + 1;
  }

  public locationForPage(number: number): PublicationLocation {
    return { section: 0, page: number - 1 };
  }

  public block(page: number): void {
    let release!: () => void;
    const wait = new Promise<void>(resolve => { release = resolve; });
    this.gates.set(page, { wait, release });
  }

  public release(page: number): void {
    this.gates.get(page)?.release();
    this.gates.delete(page);
  }

  public destroy(): void {
    for (const gate of this.gates.values()) gate.release();
    this.gates.clear();
  }
}
