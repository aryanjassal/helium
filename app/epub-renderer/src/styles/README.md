# Reader styles

Start with the variables at the top of **book.css**. For example:

```css
--book-font-family: Arial, sans-serif;
--book-font-size: 20px;
--book-line-height: 1.8;
--book-text-align: justify;
--book-text-color: #e8e0d0;
--book-paragraph-spacing: 1em;
```

Other settings control word/letter spacing, paragraph indentation, page gutters,
background, and link color. Line height is unitless so it scales with text size.
The initial defaults are 18px serif text, 1.6 line height, and start alignment.

Colors normally reference the Android theme variables. Replacing a color's
`var(...)` expression with a literal overrides the theme for book contents.
Keep the variable expression to follow light/dark theme changes automatically.
Fonts must be available in the WebView; listing a font family does not install it.

The rules below the variables apply preferences to common prose elements so
publisher styles do not simply override inherited settings. Alignment is an exception:
it is a low-priority, inherited default on the document root. Publisher alignment
on paragraphs, separators, or the document itself takes precedence, even
without `!important`. Unstyled text inherits the reader selection; separator symbols
such as `---` are not detected or given special alignment. Headings and semantic
EPUB titles are explicitly centered independently of the prose preference. Heading sizes,
bold/italic emphasis, and monospace code remain distinct. EPUBs with unusually
specific or inline `!important` declarations may need additional targeted rules.
Add those rules here without changing the renderer TypeScript.

- **book.css**: book typography and colors, injected into each chapter iframe.
- **publication-layout.css**: column pagination, viewport sizing, and media limits,
  injected after book.css. Keep layout rules separate from appearance changes.
- **reader.css**: outer document, carousel track, and iframe boxes. Loaded normally
  by index.html; it does not style the contents of the iframes.
- **blank-page.css**: transparent empty iframe at book boundaries.

TypeScript supplies `--reader-width`, `--reader-height`, and the theme variables
on the relevant document root. Iframe documents do not inherit parent variables.
Calculated page offsets and animation transforms remain in TypeScript.

Iframe styles use Vite's `?raw` imports and are installed before fonts/images are
awaited and pages are measured. They are bundled strings at runtime, but normal
CSS files in the editor. Raw imports do not process relative `url(...)` or CSS
`@import`; keep these files self-contained or explicitly wire up new assets.

Run `npm run build` from app/epub-renderer, or rebuild the Android app (its Gradle
build includes stylesheet changes), then reopen the book to see edits. A standalone
renderer build must still be packaged and installed to update the Android app.
