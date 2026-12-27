# MinIO bucket replication service verification

Black-box certificate suite for the pinned Silo/MinIO bucket replication path of the multi-region
media plan. It is an infrastructure compatibility test, not an application test: the two sites host
synthetic unique buckets and objects only.

Run it on image changes and on demand:

```bash
cd java
./gradlew :object-storage:serviceVerificationTest
```

It needs a Docker daemon, takes about 30 seconds, never runs in `check`, and is always out of date.
The development Compose stack does not need to be stopped.

## What it certifies

Two fresh, independent sites (`minio-a`, `minio-b`) on one Docker network, **not** site replication:

1. Bucket creation is not propagated to the peer; `media` must be versioned on both sites before
   `mc replicate add` succeeds; the two-way `media` rules are applied through the production
   deployment bootstrap (`configure-minio-replication.bash`, run in the pinned mc image) and a
   repeated regional bootstrap updates the existing rule idempotently; `staging` has no rule.
2. Staging is regional and unversioned: a staged object never appears at peer staging or in either
   `media` bucket.
3. Staging lifecycle: expiration round-trips and stays local; `AbortIncompleteMultipartUpload` and
   the global incomplete-upload settings are measured as described below.
4. `media` replication A→B: bytes, content type and tags.
5. `media` replication B→A: bytes, content type and tags.
6. Versions and metadata updates: two versions kept, tag update replicated, previous version
   readable at the peer.
7. Delete markers and deletes: delete marker replicated, current object absent at the peer,
   historical versions kept, versioned delete replicated.
8. Server-side copy (promote): new copy carries content type/tags and replicates; missing source
   fails `NoSuchKey`; pinned image ignores destination `If-None-Match` and overwrites (accepted,
   permanent keys are unique asset keys; no pre-copy existence check).
9. Staging conditional writes: `PutObject` and `UploadObject` with `If-None-Match: *` refuse
   replacement on both single-part and multipart (>5 MiB) paths.
10. Catch-up after a peer outage: kill site B, write new/update objects at A, restart the same
    container, convergence A→B and a reverse write B→A.
11. Final replication configuration, status and object convergence on both sites.

## Rules this source set must keep following

- Never attach the suite to `check`, and never make the fast single-server `MinioIntegrationTest`
  path depend on it.
- Pin both images deliberately: `docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z` and the
  matching `docker.io/pgsty/mc:RELEASE.2026-11-12T00-00-00Z` (never `latest`). The server is the
  Silo fork, so its matching `pgsty/mc` client is used; official `minio/mc` is unmaintained. Update
  the two constants together, re-run the suite, and re-measure the lifecycle/copy limits recorded
  below before changing their assertions.
- Use fresh sites, unique bucket/object names, random mapped host ports and the container-network
  aliases (`minio-a:9000`, `minio-b:9000`). Never inspect server data directories or require fixed
  host ports.
- Bucket replication is per bucket, not site replication: each site creates its own `media` and
  `staging`; only `media` gets a replication rule. Do not configure `mc admin replicate`.
- The suite applies replication rules through the production deployment bootstrap script
  (`modules/media/deployment/configure-minio-replication.bash`) mounted into the pinned mc image;
  this certifies the script (including rerun idempotency) against the real two-site cluster. The
  script is resolved from the Gradle working directory (`../deployment/` or the repository path); do
  not replace the production bootstrap with inline `mc replicate add` commands in the suite.
  Enable versioning on both the replication source and target before `mc replicate add`; both
  failures are probed. Wait for bucket existence (S3 check) after `mc mb` before enabling versioning.
- The pinned mc image has no `grep` or `jq`: scripts running in it must avoid both. `mc replicate
  add` accepts `--id` and `--priority`; a repeated add with the same priority fails, so idempotency
  checks for the deterministic rule id and uses `mc replicate update` for the existing rule.
- Administration runs through one-shot `pgsty/mc` containers with `MC_HOST_siteA` /
  `MC_HOST_siteB` environment variables (no persistent alias state). Treat non-zero `mc` exit codes
  as setup failures and include stdout, stderr and server logs.
- Assert replication on actual objects read from the destination through bounded polls. Use
  `mc replicate status --json` only as a precondition/diagnostic; do not assert latency or internal
  version identifiers. A negative assertion (staging isolation) uses a bounded settle window.
- Staging writes are guarded by conditional `PutObject`/`UploadObject` (`If-None-Match: *`) so an
  existing staging key is never replaced. Permanent media keys are fresh asset-id keys and are
  never reused, so `CopyObject` needs no no-replace guard and production code must not add a
  pre-copy existence check (it would be racy and worthless).
- Restart the *same* container with `docker start` after a Docker `kill` so its data survives. Docker
  assigns a new random host port on every start: re-read the binding from Docker and rebuild the
  Minio client; never trust Testcontainers' cached mapped port.
- Diagnostics on timeout include both sites' buckets/versions, `mc replicate status/ls`, and the
  server logs. Cleanup always stops sites, one-shot mc containers and the network, even on partial
  setup.
- Probe output is part of the result: `[verification] ...` lines. Record behavior changes in
  `MinioBucketReplicationVerificationTest` Javadoc and here.

## Measured on the pinned images (RELEASE.2026-11-12)

Three consecutive green runs, about 20 seconds each (one run with the fast test task included took
24 seconds):

| Question | Result |
| --- | --- |
| Does bucket creation replicate? | No; unlike site replication, the peer has no bucket until it creates its own. |
| Is versioning required? | Yes on source **and** target; `mc replicate add` fails with a versioning error and leaves no rule. `media` is `ENABLED`; `staging` stays unversioned. |
| Does `media` replication copy content, type, tags? | Yes both directions; initial tags and `setObjectTags` updates replicate; content type is preserved. |
| Are versions kept? | Yes: both versions exist at the peer and the prior version's bytes stay readable through the peer's own version id. |
| Do deletes replicate? | Unversioned delete creates a replicated delete marker (current object absent both sites, history kept). Specific-version delete replicates with `delete`; delete markers with `delete-marker`. |
| Does staging replicate? | Never: no rule, unversioned, and staged objects stay absent from peer staging and both media buckets. Lifecycle is local and not copied to peer staging or media. |
| Does staging lifecycle work? | Expiration (`ExpireDays`) round-trips. **`AbortIncompleteMultipartUpload` is not supported**: it is silently dropped when the rule also has `Expiration` (and an abort-only rule is rejected `InvalidArgument`). Incomplete multipart uploads are cleaned by the server-global `api` settings `stale_uploads_expiry=24h` and `stale_uploads_cleanup_interval=6h` (`MINIO_API_STALE_UPLOADS_EXPIRY`, `MINIO_API_STALE_UPLOADS_CLEANUP_INTERVAL`); per-prefix upload rules arrive in Server 20261216. Fallback: configure the staging expiration rule only, and set the global stale-upload settings to the intended staging TTL (or accept 24h). |
| Does server-side copy promote work? | Copy staging→media succeeds, preserves content type/tags and the destination replicates. Missing source fails `NoSuchKey` and writes nothing. |
| Is destination `If-None-Match` honored on CopyObject? | **No on this image**: the copy succeeds and overwrites (new version); Silo 2026-12-16 (PR #370) honors it. Accepted: permanent media keys are fresh asset-id keys and are never reused, so no no-replace guard and no pre-copy existence check is used. The suite asserts the pinned overwrite behavior; on an image upgrade re-measure and flip it to expect the guarded failure. |
| Does staging `PutObject` refuse replacement? | **Yes on this image**: `PutObjectArgs` (stream) and `UploadObjectArgs` (file), both with `extraHeaders(If-None-Match: *)`, fail a second write to an existing staging key with `PreconditionFailed` and leave the original object untouched. Verified for single-part and for the >5 MiB multipart path (6 MiB test payload). |
| Catch-up after restart? | Kill B, write new/update at A, restart the same container: outage object and update appear at B and a reverse write reaches A. Observed about 1 second after restart on local Docker (a manual mc poll observed ~16 seconds); only bounded polling is asserted (`CATCHUP_TIMEOUT=180s`). |
| Replication health surface? | `mc replicate status --json` exposes `remoteTargets[].isOnline`; on a freshly restarted site `lastOnline` can still be zero, so use it as a diagnostic and prove health with actual object propagation. `mc replicate backlog` needs a TTY and is not used. `mc replicate ls/export --json` exposes the rule flags. |
| Is the deployment bootstrap idempotent? | Yes: `configure-minio-replication.bash` adds a rule with deterministic id `replicate-<peer>` on the first run; a rerun detects the id in `mc replicate ls --json` and uses `mc replicate update`, keeping one rule and the same priority/flags. The pinned mc image contains neither `grep` nor `jq`; the script uses bash pattern matching and alias setup in a temporary config directory. |

## References

- Bucket replication (two-way): https://silo.pgsty.com/administration/bucket-replication/enable-server-side-two-way-bucket-replication/
- Lifecycle settings / incomplete uploads: https://silo.pgsty.com/reference/minio-server/settings/ilm/
- CopyObject destination conditions (PR #370, first in 20261216): https://github.com/pgsty/silo/pull/370
- S3 API compatibility: https://silo.pgsty.com/reference/s3-api-compatibility/

### Media replication bootstrap in the certificate
- The two-site suite applies the media replication rules through the production deployment bootstrap
  script `modules/media/deployment/configure-minio-replication.bash` mounted into the pinned mc
  image. It checks the applied two-way rules through `mc replicate ls`, keeps the script's exact
  flags `delete,delete-marker,existing-objects`, and asserts a repeated regional bootstrap takes the
  update path instead of adding a rule with a duplicate priority.

## Out of scope

Expiration timing/lifecycle execution (deferred by the plan), site replication, TLS/SSE/encryption,
multi-node distributed MinIO, CDN routing and upgrades beyond re-running the certificate.

## Layout

- `java/com/example/object_storage/MinioReplicationCluster.java` - two-site fixture, mc runner,
  bounded polling, restart and diagnostics.
- `java/com/example/object_storage/MinioBucketReplicationVerificationTest.java` - ordered scenarios.

