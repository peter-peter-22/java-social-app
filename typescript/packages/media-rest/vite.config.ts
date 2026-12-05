import { defineConfig } from 'vite';

// Library mode (the Vite library template shape): the package builds to a single
// importable bundle plus type declarations. React is not a dependency of this module,
// but the JSX transform stays enabled so the future React application consumes this
// package without a config change.
export default defineConfig({
  build: {
    lib: {
      entry: 'src/index.ts',
      name: 'SocialAppMediaRest',
      fileName: 'media-rest',
      formats: ['es'],
    },
    rollupOptions: {
      external: ['axios', 'zod'],
    },
  },
});
