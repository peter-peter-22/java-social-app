# Media API

Spring Boot application that owns upload and read requests, the registry, and the upload lifecycle. It runs the registry's migrations and finalizes each upload (blocking on the image or video worker).

Driving adapters: client upload (image, video, and raw) and read, worker completion (one path per media
kind), admin named transformations, admin upload permissions, admin download permissions, admin
upload deletion, queued upload status, and the scheduled asset cleanup. One application service per
use case: start image upload, start video upload (both delegate to the shared `StartMediaUpload`
with a media pipeline), start raw upload, complete upload, read original, read variant (its entry point or any of its
objects by a path relative to the variant), read upload status, register transformation, issue upload
permission, issue download token, delete upload, clean up assets. The controllers only map HTTP: a
missing upload is 404, bad input is 400, and an unexpected failure is 500. Driven ports:
`UploadRegistry`, `AssetStore`, `TransformationCatalog`, `ObjectStore`,
`ImageTransformer`/`AsyncImageTransformer`, and `VideoTransformer`/`AsyncVideoTransformer`. The
`/api/admin/**` endpoints are guarded by `AdminKeyFilter`: the `media.admin-key` property is compared
in constant time, and a blank key fails startup.

`UploadPreparation` shares file validation (including desired size/content type), the permission
consumption, and original-object staging across all upload kinds: the original is written to the
staging placement under a reserved fresh asset id and no registry row is written before
finalization (a staging collision reserves a fresh id). The returned plan carries the
original-file descriptor and the staging placement. `StartMediaUpload` requires an incoming
transformation for image/video; the incoming result replaces the original at finalize, while raw
uploads keep their original-only path. The media pipeline then validates the file type for its kind:
the image pipeline uses the shared `ImageInputFormats` catalog and the video pipeline uses
`VideoInputFormats`, both on the resolved multipart extension/content type, independent of whether
the request supplied a desired content type. Transformation resolution stays in `StartMediaUpload`,
before preparation writes anything.

Upload intake limits are one configuration block (`media.upload.*`) shared by the servlet parser
(`spring.servlet.multipart.*`) and `UploadPreparation`: `max-file-size`, `max-request-size`, and
`file-size-threshold`. The parser rejects an oversized file or request while streaming it and the
API answers 413; the use case repeats the file cap against the parsed actual size, so a caller that
bypasses the parser cannot stage more. `desiredBytes`/`desiredContentType` are compared with the
parsed actual size/content type and a mismatch is 400. `UploadRateLimitFilter` (`media.upload-protection.*`)
runs before multipart parsing for `POST /api/upload/**`: a per-client-IP one-minute window returns 429
with `Retry-After`, an in-flight semaphore returns 503 when the upload capacity is saturated, and
forwarded addresses are ignored unless the direct peer is in `trusted-proxy-cidrs`. The per-user
issuance quota remains in social; permission use remains bounded by the regional Hazelcast
`maxUses` counter. The API deliberately does not magic-sniff formats: the image/video pipelines and
workers own format identification, and a falsified format is a terminal worker failure. Output
count/format bounds are enforced by the transformation signature and the workers' own limits, not
duplicated here. Tomcat connection/keep-alive timeouts bound slow request lines; the byte caps bound
the body (the servlet API has no portable whole-body deadline).
`StartRawUpload` accepts opaque bytes at `POST /api/upload/raw`: the extension is required but is not
interpreted as a known format, and the multipart content type is stored unchanged (absent means
`application/octet-stream`). It rejects transformations and `async=true`, then immediately calls
`CompleteMediaUpload.completeOriginal` after storage and returns 200 with `async=false` and a version.
Image and video uploads require an incoming transformation; `StartMediaUpload` rejects a request
without one before staging anything, so the uploaded original is replaced by the worker's sanitized
result instead of being promoted unchanged. Raw uploads are the only opaque original-only path. Raw
assets have protocol `RAW`, no metadata rows, and no variants; they use no worker or queue. Reads use
`GET /api/get/raw/{uploadId}/{version}.{extension}` and the shared original read/auth/cache behavior.

Upload permission issuance and enforcement live in the `security` package: the token is a stateless
Ed25519-signed `up3_` credential carrying the upload id, constraints, expiry, use budget and optional
webhook flag; the TTL and use budget are clamped to `media.upload-permission.*` (maximum three uses).
Issuance generates the upload id (UUIDv4) and returns it with the token; the issuer holds the
Ed25519 private key (`media.upload-permission.private-key`, the 32-byte seed) and every verifier
holds the public keys of the current `key-id` and the optional previous rotation pair
(`media.upload-permission.public-key`/`previous-public-key`). A permission-less upload generates
its upload id at upload start. `UploadPermissionValidator` verifies the token, validates its claims
against the request and reserves one use in the regional Hazelcast map keyed by the upload id with
an entry TTL equal to the signature expiry. A denial is 403; a request that fails the check spends
no use.

Download tokens live in the same package: `DownloadTokenService` binds one file version of one
upload row (`uploadId` + file asset `version`) and signs with `media.download-token.secret`/`key-id`,
verifying with that key plus the optional `previous-key-id`/`previous-secret` of a rotation, within
`clock-skew` of the expiry. The issuance endpoint is `POST /api/admin/download-permission` (optional
`transformation` selects the variant file instead of the original) and is `Cache-Control: no-store`;
a private read is 403 without a valid query token (`e`, `s`, `k`) for the file version being read.
Reads answer with `Referrer-Policy: no-referrer`.

`DELETE /api/admin/upload/{uploadId}` deletes one finalized upload (`DeleteUpload`): the variant
rows and the upload row in one transaction, with the upload's assets and the variants' assets moved
to `AssetStatus.DELETED`. The objects are a separate concern and stay until `AssetCleanup` deletes
them, then the asset registrations can go. There are no process or attempt rows. Deleting the
registry rows does not delete objects, so the transaction never spans a remote storage call.

Uploads are first-write-wins: `CompleteMediaUpload` never pre-reads the upload row. Nothing is
registered before finalization. The finalize runs tx1 (registers the kept assets and metadata
`FINALIZING` in the media placement), then promotes the kept objects from staging to the media
bucket with a server-side copy (a missing source fails the finalize and is the existence check),
then tx2 (inserts the upload row under the job's upload id — the primary key — moves the assets to
`READY`, and inserts the variant rows). A primary-key collision rolls tx2 back and returns the
existing upload idempotently (the loser's tx1 assets stay `FINALIZING` for the cleanup). A failed
promotion also leaves the tx1 rows `FINALIZING`; the cleanup removes their media objects and rows,
while the staging objects expire by the staging lifecycle. The success webhook is sent after the
tx2 commit as a notification, never a publication gate; terminal failures notify the same webhook
best-effort. The worker command/result carries the `UploadJobContext` (upload id, original asset id
as execution identity, original-file descriptor, plan and visibility). Completion callbacks are
guarded by the admin key. The administrative status endpoint lives under
`/api/admin/upload/status/{uploadId}` and reports only finalized uploads.

`AssetCleanup` is the periodic cleanup of both cases, triggered by `AssetCleanupScheduler`: a
`@Scheduled` task with `media.cleanup.interval`/`initial-delay` that exists only while
`media.cleanup.enabled` is true. It moves the assets that stayed finalizing past
`media.cleanup.finalizing-max-duration` to deleted, then deletes the media-bucket objects and the
registrations of the deleted assets in pages of `media.cleanup.batch-size`, up to
`media.cleanup.max-batches-per-run` pages per cycle. Staging objects are never registered and are
left to the staging bucket lifecycle. The object calls stay outside every transaction,
and a failed deletion keeps the asset marked for the next cycle. The status updates are guarded with
the expected status, so the cleanup and the completion can race without corrupting the lifecycle, and
`CompleteMediaUpload` cannot finalize an asset that the cleanup already deleted.

The blocking worker adapters retry recoverable transport and worker 5xx failures. Every worker execution allocates fresh result asset ids, so a retry writes to new staging object keys; the API registers the reported assets at completion. The worker writes results to the staging placement carried by the planned outputs; a staging collision allocates a fresh asset id. The finalize derives each result's delivery protocol from the resolved encoding (`AssetDeliveryProtocol.of`), so an MP4 result is `VIDEO`, an HLS playlist is `HLS_CMAF`, and an image is `IMAGE`, and it attaches the metadata type the worker reported. Async worker callbacks carry the echoed `UploadJobContext` and are authenticated with the admin key.

The application scans `com.example.media.api`. The driven adapters — the JPA registry and the Minio object store — are wired in `MediaPersistenceConfiguration`, which scans `com.example.media.registry` and `com.example.object_storage` and enables the registry's JPA repositories. Keep the scans narrow; do not blanket-scan `com.example`. The registry's `MediaDatabaseBootstrap` runs before Liquibase: it bootstraps the configured database regions from `media.region` / `media.database.primary-region` / `media.database.regions` and asserts that `gateway_region()` equals `media.region`; startup fails fast on a mismatch. `RegionalConfigurationValidator` also fails startup unless `media.region` equals `minio.home-region` and `media.database.regions` matches the configured MinIO regions. The dev/test stack shares `defaultdb` with social and runs a single `test` region/MinIO site.

## Tests

The behavior lock is `EndToEndTest` in the `integrationTest` suite: one command
(`./gradlew :media-api:integrationTest`) builds both worker jars and the dev images, boots the
`deployment` compose stack with Testcontainers, and drives the API through the `media-client` module
over HTTP only — no in-process ports, no registry internals. Images and video both have journeys
(blocking, async, and a corrupt source); the video ones run against
a short MP4 fixture with the `veryfast` preset and a much longer await budget, because an encode is
slow. The read journeys also fetch a variant object by its path relative to the variant: the image
variant's single file, the MP4 variant's single file, and an HLS variant's master playlist, track
playlist, and segment. Bucket journeys inspect the Minio compose stack directly (never the API's
beans): the staging bucket has an expire-all lifecycle with no per-object tags, the media bucket is
versioned, a failed upload leaves its staged original untagged, and a completed upload's kept
objects exist only in the media bucket.

`MultipartUploadLimitTest` runs a tiny embedded web application and sends raw multipart HTTP: the
servlet parser accepts a file at the limit, rejects an oversized file, and rejects an oversized
chunked body with no `Content-Length`. `UploadPreparationTest` locks the actual-size/desired-size
checks, `UploadRateLimitFilterTest` locks the per-IP 429, in-flight 503, and non-upload bypass, and
`ApplicationTest` verifies that the production `spring.servlet.multipart.*` values and
`media.upload.*` values are explicit and aligned. The compose-backed `:media-api:integrationTest`
also passes through the enabled upload filter.

