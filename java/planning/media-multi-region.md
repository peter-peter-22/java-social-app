# Media cloud multi-region plan

Status: steps 1–5 implemented; step 6 upload-intake, worker-hardening, and abuse-control portions implemented, and the security/ops slice triaged (items already satisfied by the code are recorded as done, deployment-platform controls are documented as requirements, version retention and production-runtime hardening stay deferred); step 7 planned.
Binding conventions discovered by this work belong in the root `java/AGENTS.md` when the change is committed.

## Goal

Make the media cloud multi-region:

- CockroachDB: one multi-region media database, row-local upload data, globally unique upload identity.
- MinIO: one MinIO site per region, a regional-only staging bucket and an asynchronously replicated permanent bucket.
- Service boundary: regional media APIs/workers, region-agnostic upload permissions, region-scoped asset identity.

Out of scope: surviving a whole region loss, CDN/edge routing, direct browser→MinIO delivery, multi-region social database, live streams.

## Resolved decisions

- **Asset identity is region-scoped, not globally unique.** Asset ids stay plain UUIDs. The asset key is
  `(region, asset_id)`; the database enforces uniqueness per region, every FK/query includes the region, and
  asset ids stay internal (never in URLs, never in the manifest). Two regions generating the same UUID create
  two distinct assets whose objects live in different MinIO sites; no region-coded UUID bits are needed.
  Invariant: no API, SQL constraint, or object path may address an asset by `asset_id` alone. Ports take the
  region (or the asset/placement that carries it).
- **Upload identity is one UUID: `upload_id`.** It is generated at upload permission issuance and used as the
  permission claim, Hazelcast counter key, upload row primary key, receipt key, manifest id, webhook id, read
  URL segment, and download-token binding. `upload_key`, `UploadKey` and `UploadPermissionId`/
  `upload_permission_id` are removed.
- **Permission re-issuance for the same upload identity is dropped** (not needed by the current social flow;
  a receipt prevents it). If ever needed, the token can carry an `issuedAt` claim and the regional counter
  keys on `(uploadId, issuedAt)` without a schema change.
- **Upload finalization never pre-reads the upload row.** The single global operation is the upload-row
  primary-key insert; a unique violation means an existing upload won (idempotent return). Tx1 asset rows are
  already committed `FINALIZING`, so the loser's promoted objects are cleaned up by the existing cleanup.
- **Ed25519 permissions keep the current issuance flow.** The media admin `/api/admin/upload-permission`
  endpoint remains the issuer and holds the Ed25519 private key (issuer deployments need the private key;
  every media-api has public verification keys with `kid` rotation). The token keeps a versioned claims
  payload, signed with Ed25519 instead of HMAC. Social still requests issuance and stores the returned upload
  id. Moving signing to social is an optional later split.
- **Finalize flow:** no DB rows before finalization (Hazelcast + staging object only); tx1 registers assets
  and metadata `FINALIZING`; server-side copy staging→media; tx2 moves assets to `READY` and inserts the
  upload row + variants in one transaction; success/failure outcome webhook is sent after commit
  (notification, not a publication gate).
- **Worker wire shape changes are accepted.** `UploadKey`/`UploadPermissionId` disappear, `uploadId` appears,
  and the original-file descriptor is added to `UploadJobContext` so the original asset can be registered at
  finalization without pre-registration. Nothing is deployed, so update `media-json` mixins and shape tests
  as a deliberate wire-format change; queue and DLQ names stay identical.
- **Single-region mode uses the same schema and code** with one configured region (primary region only, no
  peers, no replication).
- **Region column is a visible custom column named `region`.** RBR tables declare
  `region crdb_internal_region NOT NULL DEFAULT gateway_region()::crdb_internal_region` and
  `LOCALITY REGIONAL BY ROW AS region`, with composite `(region, ...)` PK/unique/FK constraints in
  `CREATE TABLE` (adding the region column to a constraint via `ALTER TABLE` is rejected `0A000`).
  Hibernate 7.2.19 (`PostgreSQLDialect`) validates a plain `String` mapping and composite
  `(region, id)` ids; repository CRUD with region-scoped queries works. The hidden `crdb_region` variant
  also validates with a read-only mapping but is invisible in `SELECT *`; the visible column is chosen.
  Measured by `:media-registry:serviceVerificationTest`
  (`modules/media/media-registry/src/serviceVerificationTest/AGENTS.md`).
- **Composite region constraints are local; the upload PK is the one global check.** On the multi-region
  database `EXPLAIN INSERT` shows zero uniqueness checks for asset/metadata/variant inserts and exactly one
  for the upload primary key. Composite FKs reject cross-region references (`23503`), metadata cascades on
  asset delete, and an asset referenced by an upload cannot be deleted (`23503`). `upload` also needs a
  local `UNIQUE (region, id)` for the variant's composite FK (it adds no global check). In the one-region
  setup every index is local: zero uniqueness checks on every insert, including the upload PK.
- **Conditional staging writes; no copy no-replace guard.** Staging objects are created with
  `PutObject`/`UploadObject` `If-None-Match: *` (verified on the pinned image, single-part and multipart).
  Permanent media keys are fresh asset-id keys and never reused, so the pinned Silo ignoring `CopyObject`
  destination `If-None-Match` is accepted; no pre-copy existence check is added (racy and unnecessary). The
  pinned image has no `AbortIncompleteMultipartUpload` lifecycle action; incomplete staging uploads use the
  global `api.stale_uploads_expiry` and `stale_uploads_cleanup_interval` settings.

## Verification gates (step 1)

1. CockroachDB v25.3.2 DDL shape: certified by `:media-registry:serviceVerificationTest`
   (`modules/media/media-registry/src/serviceVerificationTest/AGENTS.md`). Chosen: a visible custom
   `region crdb_internal_region NOT NULL DEFAULT gateway_region()::crdb_internal_region` column
   (`LOCALITY REGIONAL BY ROW AS region`) with composite `(region, ...)` PK/FK/unique constraints in
   `CREATE TABLE`; Hibernate `ddl-auto: validate` accepts a `String` mapping and composite
   `(region, id)` CRUD; `EXPLAIN INSERT` shows zero uniqueness checks on asset/metadata/variant and one
   on the upload PK. The hidden `crdb_region` variant also works with a read-only mapping but is not
   chosen.
2. MinIO: conditional staging `PutObject`/`UploadObject` no-replacement guard (single and multipart),
   server-side copy overwrite and missing-source failure; versioning, async per-bucket replication,
   delete-marker replication, lifecycle configuration; replication target configuration with pinned `mc`/
   admin API.
3. Ed25519 token codec, key rotation (`kid` + previous public key), test signing in media end-to-end tests.
4. Single-node/dev CockroachDB with `--locality=region=test` and a one-region multi-region database:
   certified by `:media-registry:serviceVerificationTest` on
   `start-single-node --insecure --locality=region=test` + `SET PRIMARY REGION 'test'`
   (`num_replicas = 1`, ranges/leaseholders in `region=test`, migrations/validate/CRUD and the RBR shape
   work, zero `EXPLAIN INSERT` uniqueness checks).

## Target architecture

- **Regions:** each deployment has one `media.region` identity used for CockroachDB locality, the local MinIO
  site, the DB gateway assertion and asset placement. Each region runs its media API, workers, broker and
  MinIO site. Permissions are region-agnostic; the accepting region owns the upload's rows and objects.
- **Database:** one multi-region media database with `SURVIVE ZONE FAILURE`.
  - `GLOBAL`: `named_transformations`, `transformation_versions`.
  - `REGIONAL BY ROW`: `stored_asset`, metadata, `upload`, `variant`.
  - `stored_asset` PK `(region, id)` (local unique).
  - metadata PK `(region, asset_id)` + composite FK to `stored_asset(region, id)`.
  - `upload` PK `(id)` — the **only global uniqueness check** (one cross-region coordination per finalized
    upload); `(region, asset_id)` local unique + composite FK, plus a local `(region, id)` unique for the
    variant FK; no `upload_key`, no `upload_permission_id`.
  - `variant` PK `(region, upload_id, named_transformation_id)`, local unique `(region, asset_id)`,
    composite FKs to `upload`/`stored_asset`.
  - All child queries filter on region; cleanup runs per region.
- **Object storage:** separate `staging` bucket per site (unreplicated, expire-all lifecycle; incomplete
  multipart uploads use the server-global stale-upload settings because the pinned image has no
  `AbortIncompleteMultipartUpload` lifecycle action) and a `media` bucket per site (versioned, async
  per-bucket replication to peers, delete-marker replication). No object tags or lifetimes in the
  application.
- **Permissions:** Ed25519-signed stateless capability carrying `uploadId`, constraints, expiry, max uses,
  visibility, webhook flag. Regional Hazelcast counter keyed by `uploadId` (accepted trade-off). No DB
  operations before finalization.
- **Finalization:** tx1 registers kept assets and metadata `FINALIZING` in the local region → server-side
  copy kept objects staging→media (copy failure is the existence check) → tx2 `FINALIZING→READY` + insert
  upload row (global PK) + variants (local) → post-commit outcome notification. Duplicate completion catches
  the upload-PK violation and returns the existing upload.

## Step 1 — Certification spikes (no production behavior change)

Goal: prove the technical assumptions on the pinned images before application changes.

Work:

- Extend CockroachDB verification probes / add a media-registry multi-region verification suite (real
  migrations on a 3-region cluster and a one-region database):
  - RBR tables with composite `(region, ...)` PKs/uniques/FKs created in `CREATE TABLE`; `EXPLAIN INSERT`
    shows zero constraint checks on asset/metadata/variant indexes and exactly one on the upload PK;
    cross-region duplicate upload id rejected with `23505`; local duplicate asset id rejected; FK cascade.
  - Hibernate `ddl-auto: validate` and repository CRUD with the region column (visible custom column vs
    hidden `crdb_region`).
  - Single-node CockroachDB with `--locality=region=test`, `SET PRIMARY REGION`, one-region setup.
- MinIO two-site spike: staging vs media bucket, versioning, async bucket replication both ways, delete
  markers, catch-up, server-side copy overwrite/missing-source, lifecycle config, `mc`/admin tooling and
  pinned image.
- Ed25519 token codec spike: claim encode/verify, key rotation (`kid`, previous key), clock skew, test
  signing.

Independent verification:

- `:cockroach-db:serviceVerificationTest` plus the new media-registry verification suite (recorded results,
  measured insert/read plans).
- A minimal two-site MinIO verification test (or the existing planned suite updated to bucket replication).
- Token codec unit tests.
- Acceptance: each assumption is demonstrated or the documented fallback is chosen before step 2.

## Step 2 — Single upload identity, Ed25519 permissions

Goal: remove upload keys and separate permission ids everywhere; make `uploadId` the one identity; move
permission signing to Ed25519.

Work:

- Contracts/JSON: remove `UploadKey`, `UploadPermissionId`; `UploadId` is the single identity in `Upload`,
  `NewUpload`, `UploadPermission`, token claims, `UploadManifest`, outcome webhook, upload responses,
  read/status/delete/admin paths and request DTOs; update `media-json` mixins/shape tests. Define the final
  `UploadJobContext` shape (`uploadId`, `originalAssetId`, original-file descriptor, transformation names,
  visibility, webhook flag).
- Media security: Ed25519 signing/verification service and properties (issuer private key where issuance is
  enabled, public keys + previous on all verifiers, `kid` rotation); remove HMAC secret config and
  `UploadPermissionId`; generate `uploadId` at permission issuance (UUIDv4); permission-less mode generates it
  at upload start; Hazelcast counter keyed by `uploadId`; issuer endpoint request has no `uploadKey`, response
  returns `uploadId`.
- Media registry/app: upload row PK uses the job `uploadId`; translate PK unique violation to the idempotent
  existing-upload path (no pre-read); remove permission column/type; download token format binds `uploadId`
  only (drop upload-key canonical field; bump token version); update admin/read controllers, exception types,
  OpenAPI.
- Social: `RequestUploadPermission` stores `uploadId`; collapse `upload_receipt.media_permission_id`/
  `upload_key` to one `upload_id uuid unique`; `media_attachment`, `post_attachment`, profile columns and
  contracts use upload id UUID; manifest confirmation compares `uploadId`; webhook/status/delete use upload
  id; regenerate OpenAPI and the TypeScript client; update `media-client`/`social-client` (remove
  `createUploadPermission`, `uploadKey` fields/paths).
- Rewrite media migrations for the identity changes (project not deployed; keep the schema single-region for
  this step; final locality rewrite in step 4).

Independent verification:

- `:media-contract:test`, `:media-json:test`, `:media-api:test`, `:social-api:test`, `:media-client:test`,
  `:social-client:test`, `:media-registry` tests.
- OpenAPI generation/verification for media and social; TypeScript client generation check.
- Token tests: Ed25519 signature, wrong/unknown `kid`, rotation overlap, expiry/clock skew, claims (no upload
  key/permission id); permission-less path.
- Single-region `:media-api:integrationTest` (adapt `EndToEndTest` to sign test tokens with the configured key)
  and `:social-api:integrationTest`; verify duplicate finalize is idempotent through the PK violation path,
  upload id travels end-to-end (receipt → token → upload → manifest → webhook), and no
  `UploadKey`/permission-id references remain in API/contracts.

## Step 3 — Staging bucket, no pre-registration, promotion, finalize rewrite

Goal: remove tag-based lifetimes, eliminate DB writes before finalization, and separate temporary objects from
permanent ones.

Work:

- Contracts/ports: remove `ObjectLifetime`/`ObjectTag`; `ObjectStore` exposes `stagingPlacement()` and
  `homePlacement()`, takes refs without lifetime, and adds `promote(List<ObjectMove>)` (server-side staging→
  media copy, missing source fails, no no-replace guard because destination keys are unique asset-id keys,
  best-effort staging delete).
- MinIO adapter/reconciliation: `staging` bucket with expire-all lifecycle (the pinned image drops
  `AbortIncompleteMultipartUpload`; configure `api.stale_uploads_expiry`/cleanup interval for incomplete
  uploads), `media` bucket with versioning (replication wiring is step 5); no tag writes; local-only
  reconciliation; properties (`staging`/`media` bucket names, expiry days, home region).
- Workers: write results to the staging placement; fresh result asset ids per execution remain; no DB.
- Media API:
  - `UploadPreparation`: no asset row; reserves original asset id, writes original to staging; builds the
    original-file descriptor carried in the job context.
  - Tx1 registers kept assets + metadata `FINALIZING` in the local/single region; promote kept objects; tx2
    marks assets `READY` and inserts upload row + variants; success webhook after commit; failure paths
    unchanged (staging expires; tx1 rows cleaned up).
  - Remove pre-finalize `findUpload`; catch upload PK unique violation and return existing upload.
  - `AssetCleanup` deletes media-bucket objects only; staging lifecycle covers unregistered objects.
- Tests/fixtures: updated `MinioObjectStoreIT` (staging/media, promote, no tags), worker-core fakes, media-api
  unit tests and end-to-end journeys.

Independent verification:

- `:object-storage:test` (new port contract IT), `:media-worker-core:test`, worker tests.
- `:media-api:test`: upload start has no DB calls; tx1/promotion/tx2 ordering; promotion failure leaves
  `FINALIZING` rows and cleanup deletes them; duplicate finalize idempotent; staging collision triggers fresh
  id.
- `:media-api:integrationTest` single-region: image/video/raw blocking/async, failure cleanup, promotion,
  read paths; assert staging objects never have tags, staging lifecycle is configured, nothing is registered
  before finalization, and a completed upload exists only in the media bucket.

## Step 4 — Multi-region DB schema, region-scoped asset identity, bootstrap

Goal: make the database genuinely multi-region with exactly one global coordination per upload.

Work:

- Final squashed media migrations: database regions bootstrap (`SET PRIMARY REGION`/`ADD REGION`/`SURVIVE
  ZONE FAILURE`, single-region compatible) run before Liquibase; `GLOBAL` transformations; `RBR`
  assets/metadata/upload/variant with the key/FK layout from the target architecture and the step 1
  region column (`region crdb_internal_region NOT NULL DEFAULT
  gateway_region()::crdb_internal_region`, `LOCALITY REGIONAL BY ROW AS region`); composite
  `(region, ...)` PK/unique/FK declared in `CREATE TABLE` (not `ALTER TABLE`); upload keeps its PK as the
  single global unique and gets a local `UNIQUE (region, id)` for the variant FK; cleanup index per
  region; optional metadata flattening is not required.
- Startup: `media.region` config, DB URL to local region nodes, `gateway_region()` assertion, region
  list/primary configuration; dedicated media database (or documented shared-dev arrangement); dev compose
  (`start-single-node --insecure --locality=region=test`) and `CockroachIntegrationTest`/fixtures updated
  with locality; social test fixture compatibility.
- Registry/ports: region-qualified `AssetStore`/`UploadRegistry` operations (asset key includes region;
  variant/metadata queries include region; upload lookup by id is the one global lookup); per-region cleanup
  query; batch finalize inserts; Hibernate mapping of the visible `region` column as a composite
  `(region, id)` id (chosen in step 1); update exporters/tests.

Independent verification:

- `:cockroach-db:serviceVerificationTest` unchanged green.
- New media multi-region verification suite on 3 regions with the real migrations (extend the existing
  `:media-registry:serviceVerificationTest`): localities, `EXPLAIN INSERT` shows 0 global constraint checks
  for asset/metadata/variant inserts and 1 for upload; cross-region duplicate upload rejected; region
  homing via gateway; composite FK/CASCADE; zone failure behavior; one-region bootstrap; Hibernate validate.
- `:media-registry:test`/integration and `:media-api:test`; single-region `:media-api:integrationTest` remains
  green.
- Query-plan assertions: child lookups with region seek the local partition; cleanup scans only local status
  range.

## Step 5 — Multi-region MinIO and regional configuration

Goal: replicate permanent objects across regions while keeping staging regional.

Work:

- `MinioProperties` region list with per-site endpoints/credentials; `homeRegion`; staging bucket never
  replicated; media bucket versioned + async per-bucket replication to every peer (delete-marker replication
  enabled); staging lifecycle; replication targets/rules configured via the pinned admin tooling/bootstrap
  (documented, idempotent); reconciliation applies bucket settings only to the local site; region config
  validation.
- Deployment docs/config for one media deployment per region; workers/queues regional; single-region default
  stays unchanged.

Independent verification:

- `:object-storage:serviceVerificationTest` two-site: bidirectional `media` replication (content, content type,
  versions, deletes, catch-up after peer restart), `staging` absent at the peer, lifecycle configuration on
  staging, copy/promote behavior.
- Config validation tests; existing single-region `:media-api:integrationTest` still green.

## Step 6 — Abuse resistance and operational hardening

Status: the upload-intake, worker-hardening, and abuse-control parts are implemented; the security/ops
slice is triaged below (satisfied by existing code, deployment requirements, or deferred);
production-runtime hardening remains deferred.

Goal: make the cloud resilient to resource abuse and operational failure using standard controls.

Work:

- Upload intake (implemented): explicit Spring multipart limits (`media.upload.*` →
  `spring.servlet.multipart.*`); the servlet parser enforces the caps while it counts the bytes it
  actually reads, and oversize requests answer 413. `UploadPreparation` repeats the actual parsed-size
  cap and compares `desiredBytes`/`desiredContentType` with the parsed actual values; a lying
  `Content-Length` or declared size is not authoritative. Tomcat connection/keep-alive timeouts are
  configured, but the servlet API has no portable whole-body deadline; the byte caps are the body
  bound.
- Worker hardening (implemented): image and video uploads require an incoming transformation; the
  worker result replaces the uploaded original. Images are autorotated before geometry operations and
  saved with source metadata stripped; videos are re-encoded with `-map_metadata -1` and
  `-map_chapters -1`. Raw uploads remain the only opaque original-only path. `StartMediaUpload` rejects
  image/video uploads without an incoming transformation before staging. A shared fair transform
  semaphore bounds HTTP and queue work (`media.worker.max-concurrent-transforms`,
  `media.worker.acquire-timeout-ms`); saturation is `WorkerBusyException`, mapped to 503 and treated
  as recoverable. Each worker uses `prefetch: 1`, `concurrency: 1`, `max-concurrency: 1`,
  `default-requeue-rejected: false`, and the existing retry budget/dead-letter topology.
- Not implemented / deferred: API-side magic-byte sniffing (the workers already identify the actual
  format from the decoded bytes; a falsified format is a terminal worker failure); additional pixel,
  duration, stream, segment, or output-count bounds (the transformation signature bounds the number of
  transformations; the workers validate the actual format/decoding but do not yet enforce extra
  media-specific limits, and those limits remain undecided); malware scanning; native transform
  cancellation/timeouts; and production container controls (non-root runtime image, read-only
  filesystem, network policy, CPU/memory/PID/time limits, pinned/patched libvips/ffmpeg,
  SBOM/vulnerability scanning). These belong to the production image/orchestrator or a later product
  decision.
- Abuse controls (implemented): social issuance uses a durable per-user/per-purpose sliding-window
  quota over `upload_receipt` (`social.upload-quota`, default 15 minutes, 10 per purpose and 20 per
  user), counting issuances including failed/expired receipts; an exhausted quota answers 429 with
  `Retry-After`. `UploadRateLimitFilter` protects the media upload endpoints before multipart
  parsing with a per-client-IP window and an in-flight semaphore (`media.upload-protection`), ignoring
  forwarded addresses unless the direct peer is a configured trusted proxy. Permission use remains
  bounded by the regional Hazelcast `maxUses` counter. A social-side scheduled cleanup
  (`social.upload-cleanup`) expires stale ISSUED/READY/FAILED receipts, deletes finalized media
  uploads through `DELETE /api/admin/upload/{uploadId}`, records `media_deleted_at`, and purges
  cleaned EXPIRED rows after retention; confirmed receipts are never touched. The development
  verification-email sender no longer logs raw tokens. Staging TTL and server-global incomplete
  multipart cleanup were implemented in step 5.
- Not implemented / deferred in this abuse-control slice: gateway-level global rate limiting (the
  legacy nginx edge is frozen and has no upload route; the app filter is the executable control and
  the production gateway should add the same limit) and auth/login rate limiting.
- Security/ops triage:
  - Satisfied by existing code (no new work; no outbox/reconciliation job): webhook post-commit
    delivery + social reconciliation on confirmation (the success/failure webhook is sent after the
    finalize commit with bounded recoverable-only retries; a lost webhook leaves the social receipt
    `ISSUED`, and `MediaConfirmation` still confirms by reading the manifest from media, so a
    delayed retry adds nothing); download token TTL + private cache (`media.download-token.*`:
    15m default/1h max clamp, `private, max-age=300` reads, `no-store` issuance); deletion
    propagation (delete-marker replication with `delete,delete-marker,existing-objects`, certified
    by the two-site suite); private buckets (no bucket policy is ever written, no presigned URLs;
    reads and writes go through the API; locked by a `MinioObjectStoreIT` assertion).
  - Documented deployment requirements for the production platform, not code
    (`modules/media/deployment/AGENTS.md`): TLS for the API, MinIO `https://` endpoints, DB
    `sslmode=verify-full`, worker↔API; least-privilege per-site credentials (home staging/media
    read-write + bucket config while reconciliation is enabled, peer sites media read-only, workers
    home staging only; the replication bootstrap needs replication-configuration permission and the
    script currently uses the same `MINIO_*` credentials); encryption at rest (MinIO SSE/KMS,
    CockroachDB); DB role least-privilege (the API runs Liquibase + region bootstrap at startup, so
    its role needs DDL until a migration step is split); admin endpoints (`/api/admin/**`,
    `/api/completion/**`) restricted to social/workers at the gateway; DB backups/PITR with a
    restore drill (MinIO replication is not a backup); replication-lag alerting once the
    observability stack exists (`mc replicate status --json` `remoteTargets[].isOnline` is the
    diagnostic surface).
  - Deferred, not needed for the current goal: webhook outbox/durable delivery (confirmation
    re-reads the manifest; cleanup expires stale receipts), replication-lag monitoring/alerts (no
    observability stack), optional admin mTLS/service tokens and admin-key rotation overlap (rotation
    with a previous-key overlap exists for the Ed25519 upload permission, download token, and
    webhook keys), noncurrent-version retention/ILM on the versioned media bucket (accepted
    limitation in `modules/media/problems.md`), DB backup/PITR automation, production container
    hardening. The stale MinIO SDK vulnerability comment in `gradle/libs.versions.toml` is corrected:
    8.6.0 is the patched release for the only published minio-java advisory (CVE-2025-59952).

Independent verification:

- Implemented and green: the intake/worker suites listed previously; quota tests
  (`UploadQuotaStoreIT`, `UploadQuotaHttpTest` 429 + `Retry-After`); cleanup tests
  (`UploadReceiptCleanupTest`, `UploadReceiptCleanupStoreIT` for guarded EXPIRED/media-deletion
  state); media filter tests (`UploadRateLimitFilterTest` for per-IP 429, in-flight 503, and ignored
  non-upload requests); `LoggingEmailVerificationSenderTest` for token-free logs; and refreshed
  `:social-api:integrationTest`, `:media-api:integrationTest`, and both `verifyOpenApi` tasks.
- Security/ops slice: `MinioObjectStoreIT` locks the private buckets (no bucket policy on `staging`
  or `media`; an anonymous read is 403). Webhook post-commit ordering/failure and idempotent
  outcome application are covered by `CompleteMediaUploadTest`, `FailMediaUploadTest`, and
  `MediaOutcomeWebhookServiceTest`; confirming from a still-`ISSUED` receipt by
  `MediaConfirmationTest`; download-token TTL/rotation and private cache by
  `DownloadTokenServiceTest`/`DownloadTokenPropertiesTest`; delete-marker replication by
  `:object-storage:serviceVerificationTest`. Deployment security requirements are documented in
  `modules/media/deployment/AGENTS.md`.
- Remaining/planned verification (production gateway/platform, out of the current goal):
  gateway-level global rate limiting; auth endpoint rate limiting; wrong-magic and additional
  format/output-bound rejection (worker-owned or undecided, not implemented in this step);
  documented restore/DR drill and replication-lag checks; production non-root/read-only/cgroup/network
  policy checks.


## Step 7 — Documentation, diagrams, and final acceptance

Work:

- Update root/module `AGENTS.md` conventions (region identity, `(region, asset)` identity, one global upload-id
  check, staging/media bucket rules, Ed25519 key roles, no DB before finalization); `upload-lifecycle.md`,
  `problems.md`, `rabbitmq.md`, `deployment/AGENTS.md`; `upload-sequence.puml` and `archimate.puml`; planning
  doc and roadmap; OpenAPI/TS regeneration if anything drifted.
- Final acceptance test/matrix: single-region and a two-region scenario (upload in each region, permission
  replay across regions yields one upload row, staging not replicated, media replication, reads, cleanup,
  backup/restore check).

Independent verification:

- Documentation/OpenAPI drift checks pass; all unit/integration/end-to-end suites pass; multi-region
  CockroachDB and MinIO service-verification suites pass; final acceptance matrix recorded (what was run,
  pinned image versions, results).

Each step has its own suite and acceptance criteria; steps 2–5 are developed in sequence with the previous
step's suites remaining green, and steps 1 and 5/6 verification tasks run independently of the normal fast test
path.





