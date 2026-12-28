# Production preparations

What is left before the services run on a real production platform. Everything here is a
deployment/platform task: the development compose stack is not a production deployment, and no
production platform has been chosen yet. Keep this list to what is actually needed to run in
production and only add real requirements.

## Runtime and platform

- [ ] Production images for `media-api`, `image-worker`, `video-worker` (and the social API): fixed
  non-root user, read-only root filesystem with a writable tmpfs work directory, minimal JRE with
  pinned libvips/ffmpeg, cgroup CPU/memory/PID/time limits, egress allowlisting, dependency
  patching with SBOM/vulnerability scanning.
- [ ] One media deployment per region: media API, image/video workers, RabbitMQ broker, MinIO site,
  all pointed at the region's CockroachDB locality node (`MEDIA_REGION`, `MINIO_HOME_REGION`,
  `MEDIA_DATABASE_PRIMARY_REGION`/`MEDIA_DATABASE_REGIONS`, `MINIO_REGIONS_*`); a dedicated media
  database. Regional ingress that routes an upload to the accepting region.
- [ ] Gateway rate limits: a global limit on `POST /api/upload/**` (the app's
  `UploadRateLimitFilter` is per instance and counts per client IP) and limits on the auth/login
  endpoints.

## Transport security (TLS)

- [ ] Serve the media API only over TLS at the gateway/ingress. Upload permission tokens (`up3_`),
  download tokens (`e`/`s`/`k`), `X-Admin-Key`, and the webhook signatures are bearer credentials.
- [ ] MinIO endpoints with `https://` (the configuration accepts http or https; the deployment must
  choose https; a private CA needs the JVM truststore).
- [ ] CockroachDB `sslmode=verify-full` in `SPRING_DATASOURCE_URL`.
- [ ] TLS for worker↔API, media↔social, and the social webhook calls.

## Credentials and access

- [ ] Per-site MinIO credentials in `minio.regions[*]`; never the root credential. Minimum access:
  - home site: `staging` read/write and `media` read/write (promote is a server-side copy plus a
    staging delete), plus bucket configuration while `MINIO_RECONCILIATION_ENABLED=true`;
  - peer sites: `media` read-only (`get`/`stat`) for reads of assets homed in another region;
  - workers: home site `staging` read/write only (their `minio.regions` list can be the home site).
- [ ] Separate credentials for `configure-minio-replication.bash`: it needs replication
  configuration on the home site and write access on each peer as the destination credential, and
  currently reads the same `MINIO_*` variables as the application.
- [ ] Expose `/api/admin/**` and `/api/completion/**` only to the social API and the workers at the
  gateway/network layer (the `X-Admin-Key` filter stays as the app-level guard); keep the social
  webhook caller allowlist (`SOCIAL_MEDIA_WEBHOOK_ALLOWED_CALLERS`).
- [ ] Rotation procedure for the signing keys: the upload-permission, download-token, and webhook
  credentials rotate with a `kid` and previous-key overlap; the static `media.admin-key` has no
  overlap (add a previous key or rotate with a coordinated restart).
- [ ] Encryption at rest: MinIO server-side encryption (KMS) for the media bucket and CockroachDB
  storage encryption.

## Database and backups

- [ ] Least-privilege database role. `media-api` runs the region bootstrap and Liquibase at
  startup, so its role needs DDL on the media database; split migrations into a separate step to run
  the API with a DML-only role.
- [ ] CockroachDB backups with PITR and an executed restore drill. MinIO cross-site replication is
  not a backup; define a media bucket backup/restore policy if point-in-time object recovery is
  required.

## Operations

- [ ] Observability and alerts in the production deployment. The developer stack and app
  instrumentation exist (`planning/observability.md`, LGTM container is dev-only); production still
  needs the separated Grafana stack (Tempo/Loki/Prometheus or Mimir with shared object storage, TLS,
  auth, retention), production alert rules for replication health/backlog
  (`mc replicate status --json`, `remoteTargets[].isOnline`), upload failures, cleanup failures,
  and worker saturation, and infrastructure telemetry for RabbitMQ/MinIO/CockroachDB.
- [ ] Version retention on the versioned `media` bucket: add a noncurrent-version lifecycle rule
  (choose the window; verify it on the pinned Silo image with replication). The current behavior is
  an accepted limitation in `../modules/media/problems.md`.
- [ ] Real two-region acceptance before launch: upload in each region, permission replay across
  regions yields one upload row, staging not replicated, `media` replication, reads in both
  regions, cleanup, and the backup/restore drill. The single-region end-to-end suites and the
  multi-region database/MinIO certificate suites certify the logic
  (`../modules/media/AGENTS.md`).

## Not planned

- A webhook outbox or retry queue: the success webhook is a post-commit notification and social
  confirmation re-reads the manifest from media (stale receipts expire through
  `social.upload-cleanup`).
- Admin mTLS/service tokens while the network boundary and the static admin key are sufficient.
- Malware scanning, extra media bounds (pixel/duration/stream/segment/output count), and native
  transform cancellation/timeouts: decide them as product requirements if they become necessary.
