# Renderer modules

`index.ts` is the only application entry point. It assembles the public
`window.HeliumEpub` bridge; implementation modules should not add globals.

- `bridge/` defines the Android/JavaScript boundary.
- `epub/` handles standalone EPUB metadata and cover parsing.
- `publication/` adapts an EPUB spine to paginated, semantic pages. DOM layout,
  path resolution, CSP rewriting, and page semantics live beside the adapter
  but remain independently testable.
- `viewport/` owns the offscreen page working set and iframe mechanics. Visible
  input, overview motion, and page-turn animation are native Android concerns.
- `runtime/` owns the long-lived reader instance, native bridge commands, and
  persistent caches.
- `shared/` contains dependency-free utilities used across subsystems.
- `styles/` contains host and injected publication styles.

Keep publication locations and CFIs as the stable content identity. Global page
numbers are layout-dependent presentation data and should not cross subsystem
boundaries without the matching layout/pagination revision.
