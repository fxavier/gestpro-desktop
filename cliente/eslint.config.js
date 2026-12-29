import js from '@eslint/js';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  { ignores: ['dist', 'src-tauri/target', 'src-tauri/gen'] },
  js.configs.recommended,
  ...tseslint.configs.strict,
  { files: ['e2e/*.mjs'], languageOptions: { globals: { console: 'readonly', fetch: 'readonly', URL: 'readonly', Buffer: 'readonly' } } },
);
