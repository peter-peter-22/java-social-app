# Compose deployment for the media service
This directory contains a docker compose file and some bash scripts for starting the image worker, the video worker, the database, and the object storage.

Starting the media API in addition makes the whole network work together, making the end-to-end test runnable.

## Usage
- Build the docker image the stack runs — the JDK + libvips/ffmpeg worker image (`media.Dockerfile`) — with `./build.bash` (the end-to-end test and the transformation test scripts build it automatically).
- Build the media API and both worker jars and start the compose file with the `run.bash` in this directory.
- Start the `media-api` application or run the end-to-end integration test in it (`EndToEndTest` in `media-api`).

## Observability (developer only)
- The `lgtm` service (Grafana UI, Tempo, Loki, Prometheus, OTel collector) is behind the
  `observability` profile and stays off in the default and integration-test compose runs:
  `OBSERVABILITY_ENABLED=true ./run.bash --profile observability up`. Grafana: `http://localhost:3000`;
  OTLP HTTP ingestion: `http://localhost:4318`.
- The compose services export only when `OBSERVABILITY_ENABLED=true` (their OTLP endpoint is
  `http://host.docker.internal:4318`). Applications started from the IDE export to
  `http://localhost:4318` by default through `classpath:observability-defaults.yaml`; the shared
  configuration and MDC/metric conventions live in the root `AGENTS.md`.
- The LGTM container is ephemeral and not a production deployment. Production observability and
  alerts remain in `../../../planning/production-preparations.md`; the developer observation map is
  in `../../../planning/observability.md`.

## The workers
- `image-worker` runs on the fixed host port `8082` (container `8092`) and consumes `media.worker.image-transform`.
- `video-worker` runs on the fixed host port `8084` (container `8093`) and consumes `media.worker.video-transform`. It mounts its own jar into the same dev image, because that image already installs ffmpeg next to libvips.
- Both call the API's completion endpoint through the host gateway (`host.docker.internal`) after an async transform.
- This is a development image, not the production runtime. The entrypoint starts as root only to chown the Gradle volume and then drops to the host UID/GID; the production runtime controls (fixed non-root user, read-only root, pinned libvips/ffmpeg, limits, scanning) are listed under production preparations (`../../../planning/production-preparations.md`).
- Upload flood protection is implemented in the media API (`UploadRateLimitFilter`, per-IP window + in-flight bound, 429/503) before multipart parsing. Production gateway/edge rate limiting remains a deployment control; the legacy nginx edge is frozen and has no upload route.
- Worker content handling is hardened independently of the container: image/video uploads require an incoming transformation, the image worker autorotates and strips EXIF/GPS (the video worker disables source metadata), and the shared transform permit set plus listener prefetch/concurrency bounds native work.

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
- `minio-defaults.yaml` names the regional `staging` bucket (temporary upload/worker objects, expire-all lifecycle, unversioned, never replicated) and the versioned `media` bucket (permanent objects of finalized assets). The workers receive the same names through `MINIO_STAGING_BUCKET_NAME`, `MINIO_STAGING_EXPIRATION_DAYS`, and `MINIO_MEDIA_BUCKET_NAME`.
- Reconciliation runs only against the local region's site: it creates the local staging/media buckets, the staging expire-all lifecycle, and media versioning. The compose `minio` service sets the server-global `MINIO_API_STALE_UPLOADS_EXPIRY`/`MINIO_API_STALE_UPLOADS_CLEANUP_INTERVAL` settings because the pinned image drops `AbortIncompleteMultipartUpload` from bucket lifecycle rules.
- `MinioProperties` validates the site topology: non-empty unique `minio.regions`, per-site http(s) endpoint + credentials, and `minio.home-region` present in the list. In `media-api`, `RegionalConfigurationValidator` additionally fails startup unless `media.region` equals `minio.home-region` and `media.database.regions` names exactly the configured MinIO sites.

## Multi-region deployment

One media deployment runs per region. Each deployment has its own `media-api`, `image-worker`/`video-worker`, RabbitMQ broker/queues, CockroachDB node connection, and local MinIO site. The queue and routing-key names are unchanged: they stay regional because each region has its own broker and worker pair, and the regional API points `MEDIA_WORKER_BASE_URL`/`MEDIA_VIDEO_WORKER_BASE_URL` at its own workers. The single-region compose stack above is unchanged and uses only region `test`.

Every regional deployment configures the same region list, with per-site endpoints/credentials reachable from that region:

| Setting | Value for a deployment in region X |
| --- | --- |
| `MEDIA_REGION`, `MINIO_HOME_REGION` | `X` (the deployment's identity; they must match) |
| `MEDIA_DATABASE_PRIMARY_REGION` | the database's primary region |
| `MEDIA_DATABASE_REGIONS` | comma-separated list of every database region |
| `MINIO_REGIONS_0..N_NAME` | every region name, matching `MEDIA_DATABASE_REGIONS` exactly |
| `MINIO_REGIONS_0..N_ENDPOINT` | that region's S3 endpoint reachable from this deployment |
| `MINIO_REGIONS_0..N_ACCESS_KEY` / `_SECRET_KEY` | that region's per-site credentials |

### Media replication bootstrap

Only the `media` bucket is replicated; `staging` stays regional and receives no rule. After each region's `media-api` reconciliation has created its local buckets (media versioning enabled on every site; `MINIO_RECONCILIATION_ENABLED=true` on one startup per region), run the idempotent bootstrap once per region with the pinned `pgsty/mc` image on the deployment network:

```bash
docker run --rm --entrypoint /usr/bin/bash --network <deployment-network> \
  -v "$PWD/configure-minio-replication.bash:/configure-minio-replication.bash:ro" \
  -e MINIO_HOME_REGION=region-a \
  -e MINIO_MEDIA_BUCKET_NAME=media \
  -e MINIO_REGIONS_0_NAME=region-a -e MINIO_REGIONS_0_ENDPOINT=http://minio-a:9000 \
  -e MINIO_REGIONS_0_ACCESS_KEY=... -e MINIO_REGIONS_0_SECRET_KEY=... \
  -e MINIO_REGIONS_1_NAME=region-b -e MINIO_REGIONS_1_ENDPOINT=http://minio-b:9000 \
  -e MINIO_REGIONS_1_ACCESS_KEY=... -e MINIO_REGIONS_1_SECRET_KEY=... \
  docker.io/pgsty/mc:RELEASE.2026-11-12T00-00-00Z /configure-minio-replication.bash
```

- The script reads the same `MINIO_*` variables as the app configuration. For every peer it ensures one asynchronous rule from the local `media` bucket to the peer's `media` bucket with `delete,delete-marker,existing-objects`; delete-marker replication is enabled.
- Re-running is idempotent: each peer has a deterministic rule id (`replicate-<region>`) and priority, and an existing rule is updated (same flags, remote endpoint/credentials) instead of duplicated. Run it for every region to get bidirectional replication; a single-region configuration is a no-op.
- The pinned mc image has no `jq` or `grep`; the script uses bash JSON matching and stores aliases in a temporary config directory, so no credentials persist in the deployment.
- Rules are per bucket, not site replication: never use `mc admin replicate`. Replication behavior and the measured limits of the pinned image are certified by `:object-storage:serviceVerificationTest` (`../object-storage/src/serviceVerificationTest/AGENTS.md`).

## Production preparations

The development compose stack is not a production deployment. The deferred production work (TLS,
least-privilege credentials, encryption at rest, database roles and backups, observability, version
retention, runtime hardening) is listed in `../../../planning/production-preparations.md`.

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