import babelParser from '@babel/eslint-parser';
import stylistic from '@stylistic/eslint-plugin';
import conventions from './tooling/eslint-conventions.mjs';

export default [
  { ignores: ['playwright-report/**', 'test-results/**'] },
  {
    files: ['**/*.{js,mjs,ts}'],
    ignores: ['node_modules/**'],
    plugins: { '@stylistic': stylistic, helium: conventions },
    linterOptions: { reportUnusedDisableDirectives: 'error' },
    rules: {
      '@stylistic/quotes': ['error', 'single', { avoidEscape: true }],
      'helium/const-local-functions': 'error',
      'helium/type-imports-first': 'error',
    },
  },
  {
    files: ['**/*.ts'],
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
    rules: { 'helium/explicit-member-accessibility': 'error' },
  },
];
