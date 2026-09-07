# Renderer code conventions

Run `npm run lint` to check the renderer, tests, and tooling. Use
`npm run lint:fix` to fix quote style and split inline type imports.
Lint also runs before the production renderer build, including Gradle builds.

- Class methods, constructors, fields, and parameter properties declare
  `public`, `protected`, or `private`. JavaScript `#private` members are already
  explicit. Interfaces and top-level functions cannot use access modifiers;
  top-level functions are public to other modules only when exported.
- Named nested functions use `const` bindings. Arrow functions are the default;
  a function expression bound to `const` can retain dynamic `this` or generator
  behavior when needed. Inline callbacks remain valid.
- Strings prefer single quotes, allowing double quotes when they avoid escaping
  apostrophes. Prettier uses the same convention.
- Type imports use separate `import type` declarations before value imports.
  Inline `import { type Book, open }` is split by the fixer. Ordering is checked
  but not automatically changed, to avoid detaching import comments.
  This syntax check does not infer whether an ordinary import is used only as a type.

For a necessary exception, use a narrow ESLint disable comment with a reason,
for example when a nested declaration genuinely depends on hoisting:

```ts
// eslint-disable-next-line helium/const-local-functions -- Called before its declaration.
function initialize() {}
```

The Babel parser reads TypeScript syntax without using the project's compiler.
The local rules avoid a dependency on typescript-eslint, whose current peer
dependency range does not include this project's TypeScript 7.
Run `npm test` to check rule behavior and the reader navigation regression tests.
