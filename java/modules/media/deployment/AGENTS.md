# Compose deployment for the media service
This directory contains a docker compose file and some bash scripts for starting the image worker, the video worker, the database, and the object storage.

Starting the media API in addition makes the whole network work together, making the end-to-end test runnable.

## Usage
- Build the docker image the stack runs — the JDK + libvips/ffmpeg worker image (`media.Dockerfile`) — with `./build.bash` (the end-to-end test and the transformation test scripts build it automatically).
- Build the media API and both worker jars and start the compose file with the `run.bash` in this directory.
- Start the `media-api` application or run the end-to-end integration test in it (`EndToEndTest` in `media-api`).

## The workers
- `image-worker` runs on the fixed host port `8082` (container `8092`) and consumes `media.worker.image-transform`.
- `video-worker` runs on the fixed host port `8084` (container `8093`) and consumes `media.worker.video-transform`. It mounts its own jar into the same dev image, because that image already installs ffmpeg next to libvips.
- Both call the API's completion endpoint through the host gateway (`host.docker.internal`) after an async transform.

## Database

- The `db` service starts `cockroachdb/cockroach:v25.3.2` as a single node with
  `start-single-node --insecure --locality=region=test`. The API deployment sets `MEDIA_REGION=test`;
  on startup the registry bootstrap configures the shared `defaultdb` as a one-region multi-region
  database (`PRIMARY REGION test`, `SURVIVE ZONE FAILURE`) before Liquibase runs. `media.database.primary-region`
  and `media.database.regions` default to the deployment region.
- The dev/test database is shared with the social API (both use `defaultdb`): the media bootstrap
  makes the whole database multi-region, and social's normal tables remain readable/writable there
  as regional-by-table-in-primary-region tables. Production deployments use a dedicated media
  database, set `MEDIA_REGION`, `MEDIA_DATABASE_PRIMARY_REGION` and a comma-separated
  `MEDIA_DATABASE_REGIONS`, and connect each regional deployment to its own locality node.

## Object storage buckets
- `minio-defaults.yaml` names the regional `staging` bucket (temporary upload/worker objects, expire-all lifecycle, unversioned) and the versioned `media` bucket (permanent objects of finalized assets). The workers receive the same names through `MINIO_STAGING_BUCKET_NAME`, `MINIO_STAGING_EXPIRATION_DAYS`, and `MINIO_MEDIA_BUCKET_NAME`.
- Reconciliation runs only against the local region's site; the compose `minio` service sets the server-global `MINIO_API_STALE_UPLOADS_EXPIRY`/`MINIO_API_STALE_UPLOADS_CLEANUP_INTERVAL` settings because the pinned image drops `AbortIncompleteMultipartUpload` from bucket lifecycle rules.

## Tests
- `./gradlew :media-api:integrationTest` (from the Gradle root) runs the end-to-end test: it builds both worker jars and this directory's dev image, boots this compose file with Testcontainers, and drives the API through the `media-client` module over HTTP only (the API boots in-process in the test; the edge is gone, so there are no CDN journeys).
- `./test-transformations.bash` runs the image transformation output tests in the dev image (the tests need the native libvips library).
- `./test-video-transformations.bash` runs the video transformation output tests in the dev image (the tests need the ffmpeg/ffprobe binaries).
- The compose file must not set `container_name:` — Testcontainers rejects fixed names.

## Download tokens (query only, per file)

Reads carry the download credential in the `e`, `s`, `k` query parameters; there is no header
authentication. A private read is 403 without a valid token for the file being read.

- The signature is base64url HMAC-SHA256 (no padding) over `"m2\nread\n" + keyId + "\n" +
  uploadId + "\n" + version + "\n" + expires`, where `uploadId` is the finalized upload row
  (its primary key, the upload's one identity) and `version` is the file asset's
  `createdAt.toEpochMilli()` as a decimal string. One URL of one file version is immutable; one token opens every object of one file asset
  (an HLS variant needs this), while the original and each variant have different assets and need
  their own tokens (`POST /api/admin/download-permission` with an optional `transformation`).
- Deleting the upload row invalidates its tokens: the row (and the read) is gone and the upload
  id is never reused. There is intentionally no revocation: a token stays valid until it expires;
  keep the TTL short.
- Key rotation is an overlap: the API signs with its current key, and
  `MEDIA_DOWNLOAD_TOKEN_PREVIOUS_KEY_ID`/`_SECRET` still verify tokens minted before the switch. Set
  both or neither; an unknown `k` is rejected. Rotate by moving the current pair to previous, setting
  new current values, and dropping the previous pair once the old tokens expired.
- Cache headers come from the API: `public, max-age=31536000, immutable` for public reads, `private,
  max-age=300` for private reads, and `Cache-Control: no-store` only on the permission/token issuance
  responses. Private media stays cacheable and there is no edge cache, so browser caching works and no
  cached private response can leak. The API answers `Referrer-Policy: no-referrer`.
- Secrets: `MEDIA_DOWNLOAD_TOKEN_SECRET` (base64; its decoded bytes must be at least 32 and are the
  HMAC key), `MEDIA_DOWNLOAD_TOKEN_KEY_ID`, and the optional previous pair are the values the API
  signs with. `MEDIA_DOWNLOAD_TOKEN_CLOCK_SKEW_SECONDS` is the API's `media.download-token.clock-skew`
  expressed in seconds. The upload permission tokens are Ed25519-signed (`up3_`): the issuer holds
  `MEDIA_UPLOAD_PERMISSION_PRIVATE_KEY` (base64, the 32-byte seed) with `MEDIA_UPLOAD_PERMISSION_KEY_ID`,
  and every verifier holds `MEDIA_UPLOAD_PERMISSION_PUBLIC_KEY` (base64, the 32-byte compressed
  point) plus the optional previous rotation pair `MEDIA_UPLOAD_PERMISSION_PREVIOUS_KEY_ID`/
  `_PREVIOUS_PUBLIC_KEY`; `MEDIA_UPLOAD_PERMISSION_CLOCK_SKEW` is the tolerated clock difference and
  a blank private key turns issuance off (verifier-only deployment). The optional social outcome
  webhook uses `MEDIA_SOCIAL_WEBHOOK_URL`/`_SECRET`/`_KEY_ID`/`_PREVIOUS_*`; workers receive `MEDIA_ADMIN_KEY`
  for the completion callback, and the social API allowlists/verifies the webhook with
  `SOCIAL_MEDIA_WEBHOOK_ALLOWED_CALLERS` and `SOCIAL_MEDIA_WEBHOOK_SECRET`/`_KEY_ID`. The defaults
  serve local development; production must inject them through the environment.
- Log redaction: never log the query string (`e`, `s`, `k`); the version travels in the path and is
  not a secret. Keep token-bearing URLs out of error and debug logs.

## Legacy nginx edge (frozen, not tested)

`legacy-nginx/` keeps the old edge as reference: `nginx.conf` (`/cdn/` + `js_access
download_token.authorize`), `download_token.js` (njs), `nginx.Dockerfile`, and a copy of the legacy
compose file (`compose.yaml.legacy`). It is not built (`build.bash` skips it), not part of
`compose.yaml`, and not covered by any test. Do not update its token logic; it predates the
`uploadId`-bound, per-file tokens and is intentionally stale.

## Deferred: CDN caching and direct Minio reads

Both are deferred and documented in `../AGENTS.md` (Future work). If edge caching is added,
authorization must run in the access phase before the cache lookup (`auth_request` to an API
endpoint that answers 204/403), the cache key must be the versioned path (never `e`, `s`, or `k`),
and a token-less private read must never be served from the cache.