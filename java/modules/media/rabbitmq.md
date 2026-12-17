# RabbitMQ in the media service

Binding rule: queue, exchange, and routing-key names come only from `MediaQueue` (`media-contract`); no module keeps local copies (`MediaQueueTest` locks them). The wire shape is frozen vocabulary: a change is additive (new queue/routing key per new media kind), existing names never change.

## Topology

| Entity | Name (`MediaQueue`) | Purpose |
|---|---|---|
| Exchange | `media.worker.exchange` | Commands API → worker. |
| Image command queue | `media.worker.image-transform` + `image.transform` routing key | One image command per async upload. Durable, dead-lettered to the failed exchange with `image-transform.failed`. |
| Video command queue | `media.worker.video-transform` + `video.transform` routing key | Same for video. Dead-lettered with `video-transform.failed`. |
| Dead-letter exchange | `media.worker.dead-letter.exchange` | Receives given-up commands. |
| Image failed queue | `media.worker.image-transform.failed` + `image-transform.failed` key | Consumed by the API (`ImageTransformFailedListener` → `FailMediaUpload`). |
| Video failed queue | `media.worker.video-transform.failed` + `video-transform.failed` key | Same for video (`VideoTransformFailedListener` → `FailVideoUpload`). |

Declarations: the API declares exchange + both command queues + DLX + both failed queues (`media-api/.../rabbit/MediaRabbitConfiguration`); each worker declares only its own command queue from its `WorkerMedia` constant (`media-worker-spring/.../WorkerRabbitConfiguration`). Same arguments on both sides (durable + DLX + routing key), so neither side can drift.

## Blocking vs async (same bytes path, different control message)

- **Blocking:** API → worker HTTP `POST WorkerMedia.transformPath()` (`TransformController`), waits, then runs `CompleteMediaUpload` before responding. Retries use the shared blocking adapter policy (recoverable transport/5xx retried with fresh result asset ids per execution).
- **Async:** API publishes the same `TransformCommand` via `RabbitTransformPublisher` and returns `202/queued` immediately. The worker's `TransformListener.onCommand` runs the same transform, then echoes the `UploadJobContext` and posts the result to `POST WorkerMedia.completionPath()` (`WorkerCompletionController`, admin-key guarded → same `CompleteMediaUpload`). The message is acked only after the completion call succeeds, so a failure on either step retries or dead-letters.

## Retry and failure classification (one policy, three transports)

`FailureClassifier.isRecoverable` is the single predicate: cause chain carries `RecoverableException` → retry, else give up. Each adapter marks its own transient vocabulary:

- Blocking HTTP + completion client (`ApiCompletionClient`/`CompletionClientFactory`): transport failures + 5xx → `RecoverableException`, retried; 4xx → not retried.
- Async listener (`WorkerRabbitConfiguration.workerListenerRetry`): same predicate; unrecoverable → reject to DLX.
- Object store (`MinioObjectStore` → `RecoverableObjectStoreException extends RecoverableException`): IO/transport/5xx → retry; `NoSuchKey`/refused overwrite → plain `RuntimeException`, no retry.

## Completion and idempotency

- `WorkerCompletionController` answers: success incl. duplicates → 204 (stop retries); `IllegalStateException`/`AssetStatusConflictException`/`DataIntegrityViolationException`/`UploadOutcomeWebhookException` → 409 (the job can never accept, stop retries); `IllegalArgumentException` → 400 (wrong job context); else 500 (retry).
- `CompleteMediaUpload.complete` is idempotent on the upload key: an existing upload is returned; a rejected success webhook fails the upload before any upload row is written.
- `FailMediaUpload` reports the terminal failure webhook when no upload exists; duplicate/losing jobs are no-ops. There are no attempt rows to update.

## Payload

Commands and results travel as `MediaJson` (`JacksonJsonMessageConverter(MediaJson.create(), "com.example.media.contract.*")`, same shape as web + registry jsonb). Per-kind records: `ImageTransformCommand/Result`, `VideoTransformCommand/Result`. Command carries source `ObjectRef`, result placement, resolved outputs in wire order (incoming first, then eager in request order); worker reports outputs in the same order with fresh asset ids. `WorkerMedia` groups one kind's queue, failed queue, routing keys, and both HTTP paths; a new kind (e.g. live-stream) adds a constant + names, never renames existing ones.

Practical use case (async image upload): `StartMediaUpload(async=true)` → publish → worker downloads, transforms, uploads TEMPORARY objects, posts result → `complete()` registers FINALIZING rows, makes kept objects permanent, calls the signed success webhook, commits READY + upload + variants. Slow/failed paths: retries use fresh prefixes (safe); exhausted/unrecoverable → DLX → failure webhook; timed-out FINALIZING → `AssetCleanup` → `DELETED`, late completions 409.
