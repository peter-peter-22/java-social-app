# Media download auth + nginx proxy plan

Status: planned, not implemented. Saved from plan mode on act-mode toggle per task request.
Date: 2026-11-29

## 1. Goal

Decide how download authentication should be updated/removed, fix the known
breakages with minimal throwaway work, and prepare for raw uploads + live
streams without building those features.

Non-goals: raw uploads, live streams, variant replacement, per-object
content-type, Minio-direct proxy, edge cache, OpenAPI/TS client. See
`java/modules/media/AGENTS.md` Future work and `java/planning/roadmap.md`.

## 2. Current state (verified)

- Edge PoC: `java/modules/media/deployment/nginx.conf` (`/cdn/` +
  `js_access download_token.authorize`) + `download_token.js` (njs).
  Token in query: `?e={expires}&s={signature}&k={keyId}`.
  Canonical: `"m1\nread\n"+keyId+"\n"+uploadKey+"\n"+version+"\n"+expires`,
  `signature = base64url(HMAC-SHA256(secret, canonical))`.
- API authority: `media-api/.../security/DownloadTokenService.java`
  (`issue()` binds `Upload.version()` = `createdAt.toEpochMilli()`,
  `authorizeRead()` enforces PUBLIC=allow, PRIVATE=require current version +
  valid signature + not expired). Edge cannot know current version (no DB),
  so API is already authoritative.
- Read endpoints (`media-api/.../web/MediaReadController.java`):
  - `GET /api/get/{image|video}/{uploadKey}/{version}.{ext}` (original)
  - `GET /api/get/{image|video}/{uploadKey}/{transformation}/{version}.{ext}` (variant entry)
  - `GET /api/get/{image|video}/{uploadKey}/{transformation}/{version}/{*relativePath}` (variant file, HLS)
- Issuance: `.../web/AdminDownloadPermissionController.java` returns
  `version, e, s, k, /cdn/{key}`.
- Docs explicitly mark edge as PoC, frozen, to be overwritten:
  `deployment/AGENTS.md`, `media/AGENTS.md`, `planning/roadmap.md`.
  Edge currently proxies only to `/api/get/image/`, verifier reads version
  from last path segment, covers image entry reads only.

## 3. Problems (confirmed)

1. `readVersion(uri)` in `download_token.js:87-91` takes stem of last
   segment. For `/{transformation}/{version}/{relativePath}` the last
   segment is e.g. `chunk0.ts`, not `version`. Nested reads can never verify.
   Roadmap already notes this.
2. `nginx.conf:52-62` strips `/cdn/` and proxies to `/api/get/image/` only.
   No `video`, no `{image|video}` prefix preservation, no
   `{version}/{relativePath}`. Video + nested must go direct to API today.
3. `ReadVariant.java:72` validates `upload.version()`, not variant/asset
   version. Goal is one immutable URL per file; upload `createdAt` does not
   change if a variant asset is replaced (no such feature yet, but model
   implies it).
4. Delete then re-upload same key: currently safe only because version is
   `createdAt` millis. Any move to prefix-only (`/get/{type}/{key}`) without
   version/id binding re-opens old tokens. Same-millis recreate + clock skew
   is the edge case. Fix is `uploadId` binding, not timestamp comparison.

User proposals considered:
- Hash + key-id in headers + CDN checks URL prefix only (`/get/{type}/{key}`):
  cleaner logs, but breaks `<img>/<video>`, native HLS, shareable URLs
  without JS fetch+blob + custom loader. Edge still needs HMAC code, just
  different transport. Does not reduce drift.
- Read variant should use variant version: agree, see Phase 1.
- Permission created before upload invalid: agree, implement as `uploadId`
  binding (or `issuedAt < upload.createdAt` reject).

## 4. Decision: remove auth from edge, harden in API

| Option | Cost | Verdict |
| A. Fix njs for all new shapes, keep edge authoritative | High, throwaway per endpoint, overwritten by real CDN | Don't do |
| B. Headers-only + prefix-only edge check | Medium-high, breaks clients, still needs edge HMAC | Don't do exclusively |
| C. Edge becomes dumb proxy, API single authority | Low, future-proof, no per-endpoint njs | Do this |

Recommendation C details:
- Keep `e,s,k` query as primary (required for HLS relative resolution,
  direct open, S3/CloudFront convention). Accept same triple via headers as
  alternative (`X-Download-Expires/Signature/Key-Id` or
  `Authorization: Download <k>:<e>:<s>`), don't force migration.
- Edge if kept only routes by `/{type}/{uploadKey}` prefix, never authorizes.
  Future cache needs `auth_request` to API 204/403, key `$uri` (version in
  it, never `e,s,k`), token-less private never cached.
- Token stays version-bound, but version becomes file-set version
  (`asset.createdAt` millis or `assetId`), not `upload.createdAt`. One token
  still opens all objects of one HLS asset (player needs this).
- Bind `uploadId` (UUID) in canonical string (or add `issuedAt` and reject
  if `upload.createdAt > issuedAt`) to kill delete/recreate reuse.

## 5. Phases

### Phase 0 — Freeze PoC (0.5 session, docs only)
- Mark `nginx.conf` / `download_token.js` frozen PoC in
  `deployment/AGENTS.md`. No further njs parser fixes.
- No code change.

### Phase 1 — API auth hardening (1 session)
Files:
- `security/DownloadTokenService.java`: canonical += `uploadId` + file
  version; `authorizeRead` variant overload checks variant asset version.
- `read/ReadOriginal.java`: use original `asset.createdAt` as version.
- `read/ReadVariant.java`: resolve variant first, then authorize against
  variant asset version (`read` + `readFile` share `resolve()`).
- `web/MediaReadController.java`: accept `e,s,k` from query OR headers,
  update `credential()` helper.
- `web/AdminDownloadPermissionController.java`: return `uploadId`, file
  version, keep `e,s,k` for compat.
- `client/MediaClient.java`: add header alternative, keep query builder.
- Tests: `DownloadTokenServiceTest`, `MediaReadControllerTest` update;
  `EndToEndTest` add delete/recreate rejection, variant-version mismatch.

### Phase 2 — Edge simplification (1 session)
Files:
- `deployment/nginx.conf`: remove `js_access`, `js_var_*`, keep `proxy_pass`
  for all `/api/get/*` (or `/cdn/` -> preserve `/get/{image|video}/...`),
  keep `$uri`-only log + `no-referrer`.
- `deployment/nginx.Dockerfile`, `compose.yaml`, `deployment/AGENTS.md`:
  remove secrets `MEDIA_DOWNLOAD_TOKEN_*` from edge, keep
  `MEDIA_API_BASE_URL`.
- `deployment/download_token.js`: delete or keep as reference (prefer
  delete + note in AGENTS.md).
- `EndToEndTest`: keep CDN journeys as proxy-through, move 403 asserts to
  API direct; add nested-file via CDN test to lock old bug gone by removal.

### Phase 3 — Future hooks (deferred, reserve only)
- Raw: reuse original shape, no new auth.
- Live: new `version=live` / generation token type, short TTL,
  `private, max-age=0` + `auth_request` before cache. Reserve field only.

## 6. Validation

- `./gradlew :media-api:test` (unit: token, controller).
- `./gradlew :media-api:integrationTest` (compose + CDN journeys, needs
  docker, builds worker jars + dev images).
- Manual: `deployment/test-transformations.bash` unchanged (no auth impact).

## 7. Risks / open questions

- Real CDN/gateway unknown: any nginx change may be overwritten — reason to
  prefer removal over fix.
- Header-only would break HLS relative fetch: keep query primary.
- `Asset.createdAt` vs `AssetId` as version: `AssetId` is stable immutable,
  `createdAt` millis keeps numeric `{version:[0-9]+}` route; decide in Phase 1.
- No revocation (stateless): documented, accepted; short TTL mitigates.
