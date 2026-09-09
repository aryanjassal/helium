import { test } from 'node:test';
import { RuleTester } from 'eslint';
import stylistic from '@stylistic/eslint-plugin';
import babelParser from '@babel/eslint-parser';
import conventions from '../tooling/eslint-conventions.mjs';

const tester = new RuleTester({
  languageOptions: {
    parser: babelParser,
    parserOptions: {
      requireConfigFile: false,
      babelOptions: {
        babelrc: false,
        configFile: false,
        parserOpts: { plugins: ['typescript'] },
      },
    },
  },
});

const runRule = (name, rule, cases) => test(name, () => tester.run(name, rule, cases));

runRule(
  'explicit-member-accessibility',
  conventions.rules['explicit-member-accessibility'],
  {
    valid: [
      'class Reader { public constructor(private book: string) {} public open() {} private page = 0; protected close() {} }',
      'interface Reader { open(): void; }',
      'class Reader { #page = 0; }',
      'export function open() {}',
    ],
    invalid: [
      {
        code: 'class Reader { open() {} }',
        errors: [{ messageId: 'explicit' }],
      },
      {
        code: 'class Reader { constructor() {} }',
        errors: [{ messageId: 'explicit' }],
      },
      {
        code: 'class Reader { page = 0; }',
        errors: [{ messageId: 'explicit' }],
      },
      {
        code: 'class Reader { public constructor(readonly page: number) {} }',
        errors: [{ messageId: 'explicit' }],
      },
      {
        code: 'class Reader { get page() { return 1; } }',
        errors: [{ messageId: 'explicit' }],
      },
    ],
  },
);

runRule(
  'const-local-functions',
  conventions.rules['const-local-functions'],
  {
    valid: [
      'const frame = {}; frame.onload = () => {};',
      'function outer() { const inner = () => {}; inner(); }',
      'export function outer() {}',
      'const items = [1].map((item) => item);',
      'function outer() { const inner = function* () { yield 1; }; }',
    ],
    invalid: [
      {
        code: 'function outer() { function inner() {} }',
        errors: [{ messageId: 'declaration' }],
      },
      {
        code: 'class Reader { public open() { function inner() {} } }',
        errors: [{ messageId: 'declaration' }],
      },
      {
        code: 'function outer() { let inner; inner = () => {}; }',
        errors: [{ messageId: 'binding' }],
      },
      {
        code: 'function outer() { let inner = () => {}; }',
        errors: [{ messageId: 'binding' }],
      },
      {
        code: 'function outer() { var inner = function () {}; }',
        errors: [{ messageId: 'binding' }],
      },
    ],
  },
);

runRule('single-quotes', stylistic.rules.quotes, {
  valid: [{ code: "const title = 'Book';", options: ['single'] }],
  invalid: [
    {
      code: 'const title = "Book";',
      output: "const title = 'Book';",
      options: ['single'],
      errors: [{ messageId: 'wrongQuotes' }],
    },
  ],
});

runRule('type-imports-first', conventions.rules['type-imports-first'], {
  valid: [
    "import type { Book } from 'epub'; import { open } from 'epub';",
    "import type { Book as EpubBook } from 'epub';",
  ],
  invalid: [
    {
      code: "import { type Book, open } from 'epub';",
      output: "import type { Book } from 'epub';\nimport { open } from 'epub';",
      errors: [{ messageId: 'separate' }],
    },
    {
      code: "import { type Book as EpubBook } from 'epub';",
      output: "import type { Book as EpubBook } from 'epub';",
      errors: [{ messageId: 'separate' }],
    },
    {
      code: "import { open } from 'epub'; import type { Book } from 'epub';",
      errors: [{ messageId: 'first' }],
    },
    {
      code: "const value = 1; import type { Book } from 'epub';",
      errors: [{ messageId: 'first' }],
    },
  ],
});
