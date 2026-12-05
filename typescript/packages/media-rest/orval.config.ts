import { defineConfig } from 'orval';

// The only input is the checked-in public contract of the media API. The path is
// read-only: orval never writes back into the Java tree. Regenerate with
// `pnpm openapi` (workspace root forwards to this package).
const input = {
  target: '../../../java/modules/media/media-api/openapi/media-public.yaml',
};

export default defineConfig({
  axios: {
    input,
    output: {
      client: 'axios-functions',
      // One file per OpenAPI tag: upload.ts, read.ts, status.ts, plus the shared
      // mediaRest.schemas.ts. New tags (e.g. a future live-stream tag) arrive as new
      // files without touching the existing ones.
      mode: 'tags',
      target: './src/generated/client',
      override: {
        mutator: {
          path: './src/axiosClient.ts',
          name: 'axiosClient',
        },
      },
    },
  },
  zod: {
    input,
    output: {
      client: 'zod',
      mode: 'tags',
      target: './src/generated/validation',
    },
  },
});
