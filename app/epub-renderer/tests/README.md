# Renderer tests

From `app/epub-renderer`:

```sh
npm ci
npx playwright install chromium
npm test
```

To use an installed Chromium-compatible browser instead:

```sh
CHROME_BIN=/path/to/chromium npm test
```

`npm test` runs Node rule tests and the Playwright browser suite. `npm run lint`
and `npm run typecheck` include the browser specs, fixture code, and test configuration.

## What runs where

| Suite | Environment | Coverage |
| --- | --- | --- |
| `lint-conventions.test.mjs` | Node + ESLint RuleTester | Valid/invalid cases for the custom lint rules |
| `browser/pagination.spec.ts` | Chromium | Real column counts, first/last pages, typography, queued resize |
| `browser/alignment.spec.ts` | Chromium | Publisher alignment, separators, centered titles |
| `browser/overview.spec.ts` | Chromium | Rounded cards, gaps, text margins, pointer gestures |
| `browser/navigation.spec.ts` | Chromium + controlled clock | Seeking, retargeting, momentum, spring settling, live scrubbing |
| `browser/cache.spec.ts` | Chromium + synthetic 1,001-page publication | Preloading and bounded iframe residency |
| `browser/volume-navigation.spec.ts` | Chromium + controlled clock | Held direction, release, boundaries, interrupted and delayed navigation |

Android JUnit tests run separately with `./gradlew :app:testDebugUnitTest` from the
repository root. These include preference repository behavior using a fake DAO.
Browser tests do not exercise Compose, system bars, native slider event delivery,
a real Room database, or EPUB archive import.

## How browser tests work

Playwright starts a local Vite server and manages browser startup, fresh contexts,
timeouts, and teardown. Every test gets a new page and reader instance. Failures
produce named results, an HTML report, screenshots, and traces.

`browser/fixture/index.html` loads `fixture/reader.ts` as a normal module through
Vite. The fixture imports the real renderer and CSS. There is no generated test
program, embedded script string, custom DevTools client, or temporary bundle.
Publisher markup lives in `alignment.html`.

`fixture/publications.ts` supplies deterministic chapter markup to the real
`EpubPublication` for layout tests. Its cheap `LargePublication` implements the
public publication interface for navigation/cache tests and can explicitly block
a page load. This tests cache policy, not the memory cost of 1,001 real chapters.

`fixture/reader.ts` calls public renderer methods and observes DOM/bridge outputs.
`support/reader-fixture.ts` handles setup, cleanup, browser errors, and common
actions. Specs do not patch prototypes, replace private methods, or inspect private
viewport fields.

Animation tests advance Playwright's clock to inspect specific points in motion.
Layout tests use real time and retrying assertions for readiness, computed styles,
and loaded frames. Gesture tests send real touch events through Playwright's Chromium session API
(Playwright has a tap helper but no swipe helper), against paginated prose frames. Slider tests exercise
the public scrubbing contract that Android calls.

## Run or debug a scenario

```sh
npm run test:unit
npm run test:browser -- navigation.spec.ts
npm run test:browser -- --grep 'spring overshoot'
npm run test:browser -- --ui
npm run test:browser -- --debug navigation.spec.ts
npx playwright show-report
```

Artifacts go into ignored `test-results/` and `playwright-report/` directories.

## Writing tests

- Give each independent behavior a named test with its own setup. Do not depend
  on pages, styles, or bridge state left by another test.
- Put executable fixture code in a source file. Small `page.evaluate` callbacks
  may call the fixture or inspect DOM values; do not embed a suite in a string.
- Use public APIs or real input, and assert observable results. Avoid private
  fields, prototype patching, and tests that simply repeat implementation.
- Use retrying assertions for loading and controlled time for animation. Do not
  add fixed sleeps as a substitute for readiness.
- Keep expected constants deliberate: cache size and animation duration describe
  behavior. Update those assertions explicitly when changing that behavior.
- Separate data, setup, actions, and assertions. Extract shared helpers, but keep
  one-off assertions visible in the spec.
- RuleTester's short source snippets are linter input data, not generated test
  programs; keep those examples small and focused.
