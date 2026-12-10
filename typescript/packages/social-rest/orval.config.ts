import { defineConfig } from 'orval';

// The social service's browser contract. The input is read-only: orval never writes into the
// Java tree. Regenerate with `pnpm openapi` from the workspace root.
const input = {
  target: '../../../java/modules/social/social-api/openapi/social-public.yaml',
};

export default defineConfig({
  axios: {
    input,
    output: {
      client: 'axios-functions',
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
