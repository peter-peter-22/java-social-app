# Media service

This tree is the media service: it registers named transformations, accepts image/video uploads for worker processing and opaque raw uploads without processing, and serves originals and named variants.

## Design

Three deployables.

- `media-api` owns the registry and the upload lifecycle. It runs the registry's migrations and finalizes each upload.
- `image-worker` and `video-worker` only transform files and move them through object storage. No database and no migrations. They are thin adapters: the same algorithm and transport adapters live in `media-worker-core` (plain Java) and `media-worker-spring`, so the two workers cannot drift apart.
- `media-registry` implements the registry ports with JPA and Liquibase.
- `media-client` is the client SDK: two REST facades (`MediaAdminClient`, `MediaClient`) over the shared media JSON shape. The end-to-end test drives the stack through it. The TypeScript browser client in `../typescript` is deprecated and will be generated from the future OpenAPI definition instead (`../typescript/media-client/AGENTS.md`).
- Shared code is plain Java in `media-contract` and `media-json`, not a Spring service library. The JSON shape of the contract types is defined by the mixins in `media-json`; the domain carries no serialization framework. The worker runtime is shared as `media-worker-core` (no framework) plus `media-worker-spring` (the transport adapters), never as a shared deployable.
- The video codec catalogue, the ffmpeg encoder behind each codec, the client support and the measured effect of the settings: `video-worker/video-codecs.md`.
- The finalized upload manifest (`GET /api/admin/upload/{uploadId}/manifest`) exposes only display facts: original/variants, transformation names/version ids, asset versions, protocols, content types/extensions, and metadata. Social snapshots it at attachment confirmation. It never exposes object paths, placement, credentials, or asset ids.
- An incoming transformation's version id is pinned on the finalized upload row, so the manifest can identify the historical version that produced the original. Every image/video upload must provide an incoming transformation: the worker result replaces the original, is autorotated, and is saved without EXIF/GPS metadata. Raw uploads remain opaque and original-only.

## Glossary

- Upload: a file uploaded to the service. It has one identity, the upload id (a UUID): generated at permission issuance (or at upload start in permission-less mode) and carried through the permission claims, the job context, the upload row primary key, the manifest, the outcome webhook, and every read, status, and admin path.
- Transformation: a process that takes an upload and outputs a variant.
- Variant: the output of a transformation. Can consist of a single file or multiple files.
- Named transformation: transformation parameters registered with a unique name.
- Eager transformation: applied after upload; the upload is ready only after these finish.
- Incoming transformation: overwrites the original upload when completed; applied together with the eager transformations, which use the original upload, not the incoming result.
- Async transformation: the eager+incoming transformations can be blocking or async (queued).
- Asset: objects registered in the database with a directory-like structure. Every asset has an entry point highlighting one of its objects; some assets hold a single object, some hold several (directory assets).
- Upload permission: a stateless Ed25519-signed token (`up3_`, claims keyed by the upload id) carrying the upload id, constraints, transformations, visibility, expiry, use budget, and optional webhook flag. The issuer holds the Ed25519 private key (the 32-byte seed) and every verifier holds the public keys (current and previous for a key rotation). Regional Hazelcast tracks uses per upload id (entry TTL equals the signature expiry, maximum three uses); the permission table is not used. Async terminal outcomes are reported to an optional signed social webhook; the social API owns the client-visible receipt status.
- Download token (signature): a stateless HMAC-SHA256-signed credential for one private file version, presented as the `e`, `s`, `k` query parameters; also grants every object of that file asset.

## Docs

- Lifecycle rules and failure cases: `upload-lifecycle.md`.
- Known risks, limitations, and flaws: `problems.md`.
- Queue topology, retry policy, idempotency: `rabbitmq.md`.
- Deployment topology (ArchiMate): `archimate.puml`. Async flow (sequence): `upload-sequence.puml`.
  Syntax: https://plantuml.com/archimate-diagram and https://plantuml.com/sequence-diagram.

A separate registry service is not the target: it would add a network hop without removing a file
copy, and the lifecycle transaction needs one writer. One shared database is acceptable here.

Blocking waits on the worker's HTTP call. Async uses the same file path plus a queue and a completion
call back to the API: the API publishes the same worker command to RabbitMQ and returns immediately,
and when the worker calls the API completion endpoint, the API runs the same finalize. The upload
response carries an `async` boolean, so the client knows whether the upload exists yet.
Details (topology, retry policy, idempotency): `rabbitmq.md`.

## Dependency direction

- `media-contract` depends on nothing. The domain types carry no serialization framework.
- `media-json` depends on the contract and Jackson 3.
- `media-registry` and the Minio adapter (`object-storage`) depend on the contract, not on each other. The registry depends on `media-json` for the jsonb shape.
- `media-api` depends on the contract, `media-json`, the registry, and the Minio adapter.
- `media-client` depends on the contract and `media-json` (plus the Spring RestClient); it never depends on the registry, the API, the worker, or the Minio adapter (its `ArchitectureTest` guards this).
- `image-worker` and `video-worker` depend on the contract, `media-json`, `media-worker-core`, `media-worker-spring`, and the Minio adapter. They must not depend on `media-registry`, `media-api`, or each other.
- `media-worker-core` is plain Java on the contract: the transform algorithm, the processing port, and the work-directory helpers. `media-worker-spring` is the transport layer (completion client, listener, controller, advice, JSON customizer, Rabbit configuration) and depends on the core.
- Cockroach and Minio remain infrastructure, not services we write.

Package root: `com.example.media`. No underscores.

## Supported media inputs

The input catalogs have one home each in `media-contract`: `ImageInputFormats` covers JPEG
(`jpg`/`jpeg`), PNG, and WebP, while `VideoInputFormats` covers MP4, MOV, WebM, and GIF. Both are
intentionally narrower than libvips' loader set and ffmpeg's decoder set; optional, scientific,
document, ImageMagick-backed, and uncommon video containers are not enabled implicitly. The upload
pipelines validate the declared extension/content-type pair before transformation resolution, and
the workers separately check the format their decoder actually selected for the bytes
(`vips-loader` for images, the ffprobe demuxer name for video). Unsupported or unreadable input is
an `IllegalArgumentException`, so it is a 400 and is never retried. Raw uploads remain opaque and
accept any extension and desired content type.

## Upload flow

Raw uploads use `POST /api/upload/raw` and `GET /api/get/raw/{uploadId}/{version}.{extension}`.
They share upload validation, permission consumption, original-object staging, and the finalize
with image/video uploads, then finalize the original immediately in-process (no registry row exists
before that finalize). They have protocol `RAW`, preserve the multipart content type, and register
no image/video metadata or variants. Transformations and `async=true` are rejected. No raw worker
or worker message exists.

Blocking and async share the same bytes path; only the control message changes.

Upload intake is bounded before any registry work: the Spring multipart parser enforces
`media.upload.max-file-size`/`max-request-size` while streaming the body, `UploadPreparation`
repeats the file cap against the parsed actual size, and a client's `desiredBytes`/content type
must match the parsed actual value. Oversize is 413; a mismatch is 400. Format identification is
left to the image/video workers (no API magic sniffing), and the transformation signature plus the
workers own the output/format bounds.

0. The main application mints a stateless upload permission (`POST /api/admin/upload-permission`): the service generates the upload id (UUIDv4) and returns it with the signed `up3_` token. No permission row exists.
1. The API verifies the Ed25519 signature and claims, reserves one regional Hazelcast use keyed by the upload id (entry TTL equals the signature expiry, maximum three uses), and uses the permission's upload id and visibility. It requires an incoming transformation for image/video, reserves a fresh original asset id, and writes the file to the staging placement; no registry row exists yet. The asset id is the object prefix, so keys cannot collide (a staging collision reserves a fresh id). A request without a permission is rejected unless `media.upload-permission.required=false`; a failed upload keeps its spent use.
2. The API resolves named transformations, builds the `UploadJobContext` (upload id, original asset id as execution identity, original-file descriptor, names, visibility, webhook flag), and sends the worker a command with the source object location, staging result placement, and resolved operations — no repository entities or reserved result asset ids.
3. The worker downloads the source, transforms it, allocates a fresh asset id and prefix for every output of that execution, uploads the staging results, and echoes the job context. It does not insert rows, promote objects, or finalize.
4. The API finalizes in two transactions separated by promotion: tx1 registers the kept assets and their metadata in the finalizing state; a server-side copy promotes the kept objects from staging to the media bucket (a missing source fails the finalize and is the existence check); tx2 inserts the upload row (primary key = the job upload id) and variant rows and moves the assets to ready. The finalize never pre-reads the upload row: the upload-row primary-key insert is the one uniqueness check; a competing insert rolls back and the existing upload is returned idempotently. The success webhook is sent after the commit as a notification. If tx1 or promotion fails, the staging objects expire by the staging lifecycle and the finalizing rows are removed by the cleanup.
5. Blocking waits for the worker HTTP call, then runs step 4 before responding. Async publishes the same command, and the worker calls the admin-key-guarded completion endpoint to run step 4.

Failure policy (`upload-lifecycle.md` has the lifecycle rules): retry recoverable worker failures; when retries are exhausted or an error is unrecoverable, the failure path reports the terminal outcome to the optional social failure webhook. Fresh result asset ids per execution make retries safe for blocking and async delivery. There are no upload process or attempt rows; the administrative status endpoint under `/api/admin/upload/status/{uploadId}` reports only finalized uploads, and client-visible async status is owned by the social receipt.

## Periodic asset cleanup

`media-api` runs the asset cleanup on a Spring schedule (`AssetCleanup`, triggered by
`AssetCleanupScheduler`, configured by `media.cleanup.*`). It runs per deployment region: the
region-qualified asset queries carry `media.region`, so the scan reads only the local partition and
the local status range. Two steps, both batched and idempotent:

- Assets that stayed `FINALIZING` past `media.cleanup.finalizing-max-duration` are failed uploads (a
  crashed API, a lost async completion, a worker that never called back, a failed promotion). They
  move to `DELETED`. The duration stays below the staging lifetime, so a slow upload cannot be
  finalized after its staged objects expired.
- Assets in `DELETED` (marked by the cleanup or by the admin upload deletion) lose their media
  objects first and their registrations after that. A failed deletion keeps the row `DELETED` and
  the next cycle retries it; the page cursor moves past the failed asset, so it never holds up the
  newer ones.

Cleanup deletes media-bucket objects only: staging objects of failed uploads are never registered
and expire through the staging bucket lifecycle (incomplete multipart uploads through the
server-global `api` stale-upload settings).

## Regions and object storage

- One deployment runs per region: each has its own media API, image/video workers, RabbitMQ broker
  and MinIO site. The deployment identity is one region name: `media.region` (CockroachDB locality,
  gateway assertion, asset/upload placement) equals `minio.home-region`, and
  `media.database.regions` names exactly the configured MinIO sites. `RegionalConfigurationValidator`
  fails startup on a mismatch; `MinioProperties` validates the site list, endpoints and credentials,
  and rejects duplicate or unknown names.
- `staging` is regional and never replicated; its expire-all lifecycle is configured locally.
  `media` is versioned and asynchronously replicated to every peer site
  (`delete,delete-marker,existing-objects`). Application reconciliation configures only the local
  site's buckets; the deployment bootstrap `deployment/configure-minio-replication.bash` (pinned
  `pgsty/mc`) configures the per-bucket peer rules idempotently. Single-region deployments have one
  site, no peers and no replication bootstrap; the dev compose stack stays single-region.
- Workers and queues are regional: each deployment publishes to/subscribes from its own broker and
  calls its own workers through `media.worker.base-url` / `media.video-worker.base-url`. Queue and
  routing-key names are unchanged.

The status moves are guarded (`AssetStore.setStatus(ids, expected, target)`): a transition applies
only to assets that are still in the expected status. `CompleteMediaUpload` moves `FINALIZING -> READY`
inside its finalize transaction, so it cannot resurrect an asset the cleanup already deleted, and
`DeleteUpload` moves `READY -> DELETED`. Two runners may select the same asset; one transition wins
and the other changes nothing. `stored_asset` carries a `(status, created_at)` index, so a cycle is an
index range scan rather than a table scan.

`media.cleanup.enabled: false` keeps the use case but stops the in-process schedule, so a deployment
that runs the cleanup elsewhere (a cron job, a queue, a dedicated cleaner deployable) changes only
the trigger. The trigger is one `@Scheduled(fixedDelay)` task: cycles never overlap inside one
instance.

## Multi-region verification

- Single-region path: `:media-api:integrationTest` (`EndToEndTest`) and `:social-api:integrationTest`
  (`PostUploadEndToEndTest`) over the compose stack.
- Database: `:media-registry:serviceVerificationTest` (three-region and one-region clusters, real
  migrations, bootstrap and ports) and `:cockroach-db:serviceVerificationTest` on
  `cockroachdb/cockroach:v25.3.2`.
- Object storage: `:object-storage:serviceVerificationTest` (two Silo sites,
  `docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z` and the matching `pgsty/mc`): two-way `media`
  replication, delete markers, catch-up, regional `staging`, and the deployment bootstrap script.
- The measured results and image versions are kept in each suite's `AGENTS.md`. A real two-region
  deployment check and a backup/restore drill remain production tasks
  (`../../planning/production-preparations.md`).

## Reads, visibility, and download tokens

An upload is `PUBLIC` or `PRIVATE`; the visibility is chosen by the upload permission and stored on the finalized upload. The upload id is a UUID, so it
is one unambiguous URL segment and one unambiguous token input. Read URLs carry one file's cache version (that file asset's `createdAt.toEpochMilli()` as a decimal
string) as the last path segment before the cosmetic extension: a public read ignores it and serves
anyone, and a private read requires it together with the signed download token for that file. A new
file is a new asset, so its URLs change and caches miss; a replace must therefore create new asset
rows, never mutate the old ones in place.

The private-read token is stateless: base64url HMAC-SHA256 over `"m2\nread\n" + keyId + "\n" +
uploadId + "\n" + version + "\n" + expires` (`DownloadTokenService` issues
and verifies it; the admin endpoint is `POST /api/admin/download-permission` with an optional
`transformation`). The upload id and the file version are signed, so a token minted for one upload
row or one file version cannot read another; deleting the upload row rejects the old token. One token opens every object of one file asset (an HLS variant
needs this); the original and each variant need their own tokens. There is intentionally no
revocation: a token stays valid until it expires; keep the TTL short. A key rotation is an overlap:
new tokens are signed with the current key and the previous key still verifies (`deployment/AGENTS.md`
has the variables). Tokens travel only in the `e`, `s`, `k` query parameters; there is no header
authentication. Media responses stay cacheable — `public, max-age=31536000, immutable` for public
reads and `private, max-age=300` for private reads — and only the credential issuance responses are
`Cache-Control: no-store`. Media responses carry `Referrer-Policy: no-referrer`.

The old nginx edge is legacy (`deployment/legacy-nginx/`, frozen, not built or tested); the API is
the only download authority. Details, including the log-redaction rule: `deployment/AGENTS.md`.
Upload permissions and download tokens are bearer credentials: serve the service over TLS and keep
them out of logs.

## Tests

Content types: `Asset.contentType` and the worker result describe the entry point only. Generated
non-entry files use `ObjectContentTypes` (on relative paths before key escaping) both when uploaded
and when served. Unknown extensions use `application/octet-stream`; never inherit the playlist type.
This also corrects API reads of older HLS assets, but does not repair their existing Minio metadata.
Before enabling direct object-store delivery, regenerate those assets under fresh ids or explicitly
repair their metadata and invalidate cached responses. No database or worker JSON shape change is needed.

`EndToEndTest` in `media-api` is the behavior lock of the whole path. It boots the API in-process
and drives the compose stack of `deployment` through the Java client (`media-client`) over HTTP
only. One command runs it: `./gradlew :media-api:integrationTest` — the task builds both worker
jars and the dev image, and the test boots the compose file with Testcontainers. There are no edge
journeys: the legacy nginx edge is frozen and untested. Do not fold the compose-backed test into the
normal unit-test run.

The transformation output is locked by `ImageProcessorTest` in the `image-worker`'s
`integrationTest` suite (real libvips, run through `deployment/test-transformations.bash`).
It includes the Android GPS/orientation fixture and asserts upright dimensions plus no EXIF/GPS
metadata in the output. The video output is locked the same way by `VideoProcessorTest` in the
`video-worker`'s `integrationTest` suite (real ffmpeg, run through
`deployment/test-video-transformations.bash`), including suppression of source metadata.

## Future work (planned, not built)

Leave room for, but do not build yet: on-demand transformations and the full CDN. A new media kind
is another deployable that selects a `WorkerMedia` constant and supplies its processing adapter.

The API reads every object of a variant: a variant object is addressed by its path relative to the
variant (`/api/get/{image|video}/{uploadId}/{transformation}/{version}/{relativePath}`), so an HLS
player can fetch the master playlist, the track playlists, and the segments from the one URL path.
Reads go to the API directly: `/api/get/{image|video}/...` covers originals, variant entries, and
variant objects by relative path.

The full CDN is deferred in two independent steps:

- Edge caching needs authorization before the cache lookup: an `auth_request` (or an always-token
  private location) answers 204 for public uploads and valid private tokens and 403 otherwise, the
  cache key is `$uri` (the version is part of it; never the query with `e`, `s`, or `k`), and a
  token-less private request must never reach the cache. Until then browser caching works through
  the API headers.
- Direct Minio proxying needs an upload-id → asset-prefix/variant resolver at the edge, a credential
  for Minio or the resolver served through `auth_request`, private-cache isolation, and regional
  routing (the `media` replication already exists).
