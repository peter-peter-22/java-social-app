# @social-app/media-rest

The generated TypeScript client for the media service public web API: image, video, and
raw uploads, original/variant/variant-file reads, and queued-upload status polling.

## Source of truth

The checked-in `media-public.yaml` of the Java build
(`../../../java/modules/media/media-api/openapi/`). Regenerate after any Java API change:

```bash
pnpm openapi        # from the typescript/ workspace root, or from this package
```

`src/generated/` is build output (gitignored): orval `axios-functions` per tag
(`upload`, `read`, `status`) plus `zod` validators. Never hand-edit it.

## Why a hand-written facade

`src/client.ts` (`MediaRestClient`) sits over the generated functions:

- The generated upload functions send an empty `FormData`: the Java spec models the
  multipart body as `type: object` with `encoding`, and springdoc cannot see into the
  `body` JSON part and the `file` binary part. The facade builds the real two-part form.
- The facade validates the upload boundary with zod (`UploadRequest.java` has no
  bean-validation, so the spec marks everything optional) and normalizes errors to
  `MediaRestError` (status only — token-bearing URLs are never logged).
- The facade pins the generated-function → URL mapping. orval names overloaded paths
  positionally (`readOriginal`, `readOriginal1`, `readOriginal2` = video, raw, image);
  `test/client.test.ts` locks that mapping so a reshuffling regeneration fails loudly.

## Commands

- `pnpm build` — vite library bundle (`dist/`) plus type declarations.
- `pnpm test` — unit tests against a stubbed axios adapter (no stack needed).
- `pnpm test:e2e` — the smoke journey (upload → read → variant-file → status, plus the
  private-token flow) against a running stack. Skipped without a reachable API at
  `MEDIA_API_URL` (default `http://localhost:8090`).

Start the stack with `modules/media/deployment/run.bash up -d` in `../../../java` (or leave
it up after `./gradlew :media-api:integrationTest` there). The admin key comes from
`MEDIA_ADMIN_KEY` (default `dev-admin-key`); the browser base URL from `VITE_MEDIA_API_URL`
(browser) or `MEDIA_API_URL` (Node/e2e).

## Adding the next module

Copy this package directory to `packages/<name>`, change `name`/`description`, point its
`orval.config.ts` at the next `openapi/*.yaml` audience file, and run `pnpm install`.
No workspace-root change is needed.
