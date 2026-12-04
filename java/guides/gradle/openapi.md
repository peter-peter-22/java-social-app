# OpenAPI rules

## Generation

OpenAPI documentations are always generated from java code
with the springdoc library (`libs.springdoc-openapi-starter-webmvc-ui`).

[springdoc documentation](https://springdoc.org/)

## Splitting

One file per audience per module, not one file per module:

- `<module>/openapi/media-public.yaml` — the browser and sibling services. The only orval input.
- `<module>/openapi/media-admin.yaml` — the backend-only endpoints (`X-Admin-Key`).
- `<module>/openapi/media-internal.yaml` — service-to-service callbacks (worker completion).

Tags mirror the same split so orval `mode: "tags"` divides the client per tag
(`upload`, `read`, `status`, `admin-*`, `completion`).

## Format and storage

- YAML is the single canonical format (reviewable diffs; orval reads it natively). Never check
  in a parallel JSON copy.
- The checked-in `openapi/*.yaml` files are the contract; `verifyOpenApi` fails on drift.
- The TypeScript client reads the YAML read-only via a relative path; no build writes into the
  frontend tree (unlike the `java_tutorials/api_tools` prototype, whose backend wrote into
  `frontend/src/api/generated/`).

## Slices and mocks

- `@WebMvcTest` excludes auto-configurations, including springdoc's. A generation test must add
  `@ImportAutoConfiguration` for `SpringDocConfiguration`, `SpringDocConfigProperties`,
  `SpringDocWebMvcConfiguration`, and `MultipleOpenApiSupportConfiguration` (or the slice
  serves 404 on `/v3/api-docs/{group}`).
- The generation test needs every controller of the groups plus `@MockitoBean` for their use
  cases; the output goes to `build/generated/openapi/` and is copied over `openapi/` on purpose.
- `generateOpenApiDocs` is a `Test` task that includes only `*.OpenApiGenerationTest`; the normal
  `test` task excludes it.