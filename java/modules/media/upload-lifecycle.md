# The rules of the upload lifecycle

Binding rules live in `AGENTS.md`; this document is the lifecycle reference the code is held to:
the states, the failure cases, and why each mechanism exists.

## Goal
The goal of the defined upload lifecycle mechanisms is to ensure that there are no orphan files, accidental errors, stuck uploads, and other problems.

## Implementation
- Overwrite is disabled for all user uploads.
- All user uploads have a limited lifespan initially.
- Assets are registered in the finalizing state; there is no uploading state.
- They are registered to the database before their lifespan becomes permanent.
- The uploads have a limited max duration.
- The final upload registration is atomic and cannot overwrite.
- The upload permissions are stateless Ed25519 signatures (each carries one upload id) with a regional Hazelcast use budget (maximum three uses, entries expire with the signature).
- All files and transformations get a unique asset.
- Every worker execution allocates fresh result asset ids, so a retried transformation never reuses a key.
- The registered assets are immutable; a result asset is inserted and never reused or updated.
- The failed uploads are periodically cleaned up.
- Every status move is guarded: an asset only moves from the status the step expects, so a
  completion, an upload deletion, and the cleanup can race without overwriting each other.
- The existence of the file is proved by removing its expiration, which fails on a missing file.
- The contents of the asset directories are recorded, other objects cannot be reached from the access methods of this asset.

## Practical problems

The scenarios describe the possible problems of the upload workflow and their solution. 

### Fail before finalization
The uploaded files expire because of their initial lifecycle policy. (expiration object tag)
The registration of the stored asset remains and the periodic cleanup will delete it.

### The worker generates an existing asset id
The worker does not interact with the database during the asset id generation, so overlapping ids are possible.
In this case, the forbidden overwrite policy prevents destructive changes.
The object expiration prevents permanent orphan objects on failure. 
The completion registers the result assets by insert, so an id that is already registered fails the upload.
An existing asset is never reused or modified.

In the worst case, the work fails at the finalization step, meaning that the transformation time and cost is doubled.
The chance of the overlapping UUIDv4s is expected to be very small, this probably won't require further optimization.

### Fail during upload
The upload can be retried from the client (for example the browser).
The original and result asset registrations may be present in the FINALIZING state and are cleaned
up periodically. There are no upload process or attempt rows; the upload id is the upload row's primary
key and the first finalizing insert wins (a duplicate finalize returns the existing upload).

### What happens to failed upload jobs
The job context is carried only by the worker message/result; no durable attempt row exists. A
terminal failure is reported to the optional social webhook and the finalizing assets are cleaned
up.

### The upload is retried
All uploaded assets get unique identity, the new execution won't overlap with the previous ones.

### Spamming retries
The upload permission has a limited use budget (maximum three uses, enforced in regional Hazelcast
and expiring with the signature), which bounds retries and total uploaded bytes together with the
permission maxBytes. A failed upload keeps its spent use; no explicit permission revocation is
kept.

### Fail after finalization
The finalized permanent files remain registered in the database until they are deleted by the periodic cleanup.

### Fail during finalization.
The asset should be stuck in "FINALIZING" state and the periodic cleanup removes it along with its files.
This works the same way as failing after finalization, the point is the permanent files might be present.

### An upload is stuck or lasts too long
The maximum upload duration is bounded by the temporary-object lifetime
(`minio.uploads-configuration.expiration-days`) and the cleanup's
`media.cleanup.finalizing-max-duration`: a `FINALIZING` asset older than the latter is a failed
upload and moves to `DELETED`, so it can no longer be finalized after its objects expired.
See `media-api/.../cleanup/AssetCleanupProperties` and
`object-storage/.../regional/MinioProperties.UploadsConfiguration`.

### Fail while writing the final upload registry
The files are proved to exist by the expiration change, and the final write is done in a transaction.
Any duplication or invalid value causes constraint error and transaction rollback.

### The blocking transformation fails
The HTTP client retries transport failures and worker server errors up to a bounded count.
Every worker execution allocates fresh result asset ids, so a retry writes to new object keys and
does not collide with the files of a failed execution.
When the retry count is exceeded, the failure path reports the terminal failure and the request fails.
Unrecoverable errors, such as a 4xx answer from the worker, are not retried.

### The async transformation fails
The message queue retries it. Every delivery is a new worker execution with fresh asset ids, so a
redelivery after a partial write is safe.
Exceeding the retry count or reaching an unrecoverable error reports the terminal failure to the configured social webhook.
Completion is idempotent on the upload id/job context; the first finalizing insert wins.

### A file expires during finalization
Removing the expiration of the missing file fails, so no rows are committed. The files tagged
before the failure stay permanent, their asset rows remain in the finalizing state, and the
periodic cleanup handles them.

### A file expires before finalization
Altering the lifespan of a missing file causes error. The object store tag write is the existence
check of the finalization; `MinioObjectStoreIT` pins this behavior with `NoSuchKey`.

### An upload is stuck for a long time, it's database records are deleted, and another upload takes it's key by accident
The uploads cannot be overwritten, no effect.

### An upload is stuck for a long time, it's database records are deleted, and it tries to write to a valid but empty object key in a directory type asset
The contents of a directory type asset are registered.
If the file will be written with the valid asset prefix, the access for this file will be blocked because it's not a registered content of this asset.
Since it's asset record no longer exists (two assets cannot overlap otherwise) the object cannot be permanent and it will expire.

### An expired object is replaced by a de-registered, slow upload
This would require to:
- 2 assets those got the same UUID
- one asset failed and it's registration was removed
- the failed asset was in uploading state when it was removed, so it's ongoing upload cannot be deleted
- the other asset is waiting since the expiration time that is 1 day (the upload should be considered expired far before this, so it should survive multiple periodical cleanups)
- the upload of the failed asset is still going on after 1 day (we imply the cleanup of the too long multipart uploads can be delayed)
- either the client or the upload worker is waiting until the original object expires

If this happened, an object would be replaced with another.

The finalize refuses an asset that the cleanup already deleted, so an upload that outlived its
registration cannot make its objects permanent; anything it still writes stays temporary and
expires. That is implemented: the asset is marked deleted once it passes the maximum finalization
duration, and the ready update accepts only finalizing assets. Keeping the ids of failed uploads is
therefore unnecessary: the ids are UUIDs and are never reused.

### A transformation task is retried
The worker allocates a fresh asset id and prefix for every output on every execution.
The files of a failed execution stay under prefixes that are never registered; they are temporary
and expire.
The retry writes to new object keys and cannot overwrite anything.
Only the successful execution's assets are registered and made permanent.

## The cleanup

One scheduled use case in the API does both cleanups (`AssetCleanup`, configured by
`media.cleanup.*`):

- **Timed-out finalization.** The assets registered longer ago than `finalizing-max-duration` that are
  still finalizing are failed uploads. They move to `DELETED`. The duration stays shorter than the
  temporary-object lifetime, so the cleanup still sees the objects before the lifecycle rule removes
  them, and a slow upload can no longer be finalized.
- **Deletion.** The assets in `DELETED` — marked by the cleanup or by the admin upload deletion — lose
  their objects first and their registrations after that. A failed deletion keeps the row `DELETED`
  and the next cycle retries it; the page cursor moves past a failing asset, so it never holds up the
  newer ones.

Both steps are batched and idempotent: the guarded status move lets one runner win and turns the
other into a no-op, and deleting an object or a row that is already gone succeeds. The cycle is
bounded by `batch-size` and `max-batches-per-run`, and the asset status is indexed with the
registration date, so a cycle costs an index range scan instead of a table scan.
