# EPUB hardening fixtures

These fixtures derive from Project Gutenberg ebook #11, *Alice's Adventures in Wonderland* by
Lewis Carroll. The publication metadata identifies the work as public domain in the USA and the
book contains the Project Gutenberg license and redistribution terms. The source used to build the
fixtures was `alice-in-wonderland.epub`; its local Calibre bookmark file was removed before the
baseline fixture was created.

The fixtures are deliberately progressive. Each damaged archive includes the damage from the row
above it:

| Fixture | Expected purpose |
| --- | --- |
| `alice-valid.epub` | Real-world baseline with a valid container, package, spine, CSS, and cover. |
| `alice-missing-cover.epub` | Recoverable missing optional image referenced by the manifest. |
| `alice-missing-spine.epub` | Missing chapter six XHTML in addition to the missing cover. Opening should remain controlled; navigating into the missing spine item must report an error. |
| `alice-missing-package.epub` | Missing OPF package in addition to the earlier damage. Opening must fail cleanly. |

Do not “fix” damaged fixtures. `EpubFixtureIntegrityTest` documents and verifies the intentional
differences. Tests may copy these resources into temporary files but must never modify them in
place.
