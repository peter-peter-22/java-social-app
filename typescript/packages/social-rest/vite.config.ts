import { defineConfig } from 'vite';

export default defineConfig({
  build: {
    lib: {
      entry: 'src/index.ts',
      name: 'SocialAppSocialRest',
      fileName: 'social-rest',
      formats: ['es'],
    },
    rollupOptions: {
      external: ['axios', 'zod'],
    },
  },
});
