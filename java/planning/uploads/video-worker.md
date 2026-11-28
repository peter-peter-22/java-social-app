# Video worker parity plan

Write a worker for video that behaves exactly like the image worker: the same blocking HTTP transform,
the same queued transform with a completion call back to the API, the same retry classification, the
same JSON shape, and the same object lifecycle (temporary results, the API finalizes).

## Decision

The shared behavior is extracted, not copied:

- **`media-worker-core`** (new, plain Java) holds the transform algorithm, the processing port, the
  neutral produced-output records, and the work-directory helpers.
- **`media-worker-spring`** (new, `spring-library-conventions`) holds the transport adapters: the
  completion client, the generic listener, the generic controller, the exception advice, the JSON
  customizer, and the Rabbit queue/converter configuration.
- **`image-worker`** keeps only its libvips adapter, a thin mapping service, and two annotation-only
  subclasses; **`video-worker`** mirrors it with the ffmpeg adapter.
- The API gains the video lifecycle it needs: the delivery protocol comes from the resolved
  transformation instead of being hard-coded, video metadata is attached at finalize, the completion
  endpoint and the reads exist for video, and the video queue topology is declared.

This amends the sentence in `modules/media/AGENTS.md` ("A video worker is another deployable with the
same command shape, not another shared Spring module"): there is still no shared *service* or
deployable, but the transport adapters are one shared library so the two workers cannot drift.

Scope: full parity (steps 2-11). HLS delivery is deferred (see the end).

## Current state

- `image-worker` is complete: application, JSON customizer, completion client, Rabbit listener and
  configuration, transform use case, libvips adapter, controller, exception advice.
- `video-worker` is the transformer only: `VideoProcessing` (the same shape as `ImageProcessing`),
  `VideoProcessor` (ffmpeg), `FfmpegCommandBuilder`, `VideoProcessingException`, and the
  `VideoProcessorTest` output lock. No application, configuration, controller, listener, yaml, or
  `AGENTS.md`.
- The API is image-only:
  - `StartImageUpload` rejects a transformation whose spec is not an `ImageTransformationSpec`;
  - `StartImageUpload` and `CompleteImageUpload` hard-code `AssetDeliveryProtocol.IMAGE`
    (`planning/roadmap.md` records this as the blocker for video);
  - the completion endpoint is `/api/completion/image`;
  - the reads are mapped only under `/api/get/image/`;
  - `MediaQueue`, the failed listener, and the client facade are image-only.
- The registry already supports video: `AssetStore.setVideoMetadata`, `VideoMetadataEntity`, and the
  `VIDEO`/`HLS_CMAF` delivery protocols. **No Liquibase migration is expected**: the media kind is
  derivable from the resolved transformation spec.

## Shared behavior inventory

| # | Behavior | Today | Shared form | Home |
|---|---|---|---|---|
| 1 | Wire vocabulary per media kind (queue, routing keys, transform path, completion path, original protocol) | scattered constants | `WorkerMedia` enum `IMAGE, VIDEO` | `media-contract` |
| 2 | Plan/result shape of a worker message | image records only | `PlannedOutput<S>`, `CompletedOutput<M>`, `TransformCommand<O>`, `TransformResult<O>`; the records implement them | `media-contract` |
| 3 | Video message records | - | `PlannedVideoOutput`, `CompletedVideoOutput`, `VideoTransformCommand`, `VideoTransformResult` | `media-contract` |
| 4 | Delivery protocol from the encoding | hard-coded `IMAGE` | `AssetDeliveryProtocol.of(TransformationSpec)` | `media-contract` |
| 5 | Processing port | `ImageProcessing`; `VideoProcessing` already identical | `MediaProcessing<S, M>` + `ProcessedFile<M>` | `media-worker-core` |
| 6 | Transform algorithm (download, metadata, per-output transform, upload temporary, report, cleanup) | `TransformImage` | `TransformMedia` + `WorkDirectory` | `media-worker-core` |
| 7 | Completion HTTP call with the shared retry policy | `ApiCompletionClient` (path hard-coded) | `ApiCompletionClient<R>` with the path from `WorkerMedia` | `media-worker-spring` |
| 8 | Async entry point | `ImageTransformListener` | `TransformListener<C, R>`; the worker adds only `@RabbitListener` | `media-worker-spring` |
| 9 | Blocking entry point | `ImageTransformController` | `TransformController<C, R>`; the worker adds only `@PostMapping` | `media-worker-spring` |
| 10 | Error mapping (400/500) | `WorkerExceptionHandler` | moved as-is, advice limited to the worker's controllers | `media-worker-spring` |
| 11 | JSON customizer | `MediaJsonConfiguration` | moved as-is | `media-worker-spring` |
| 12 | Queue declaration, JSON converter, listener retry predicate | `MediaRabbitConfiguration` | `WorkerRabbitConfiguration` + `@Bean Queue transformQueue(WorkerMedia)` | `media-worker-spring` |
| 13 | RestClient + RetryTemplate wiring | `WorkerConfiguration` | one factory with per-worker property keys and URL | `media-worker-spring` |
| 14 | Retry conditions | `FailureClassifier`/`RecoverableException` | already shared, unchanged | `media-contract` |

### How `image-worker` changes

| Today | After |
|---|---|
| `MediaJsonConfiguration`, `web/WorkerExceptionHandler`, `completion/ApiCompletionClient`, `rabbit/MediaRabbitConfiguration` | deleted (shared) |
| `WorkerConfiguration` (client + retry wiring) | `WorkerWiringConfiguration`: `@Bean WorkerMedia workerMedia() -> IMAGE` and a `@Bean ApiCompletionClient<ImageTransformResult>` from the shared factory |
| `transform/TransformImage` | thin service mapping `MediaOutput<ImageMetadata>` to `CompletedImageOutput` |
| `transform/ImageProcessing` | implements `MediaProcessing<ImageTransformationSpec, ImageMetadata>` |
| `web/ImageTransformController` | extends `TransformController<ImageTransformCommand, ImageTransformResult>` |
| `rabbit/ImageTransformListener` | extends `TransformListener<ImageTransformCommand, ImageTransformResult>` |
| `Application` | additionally scans `com.example.media.worker.spring` |

## Target modules

```
media-contract      WorkerMedia; PlannedOutput/CompletedOutput/TransformCommand/TransformResult;
                    video records; video queue constants; AssetDeliveryProtocol.of(spec);
                    VideoTransformer/AsyncVideoTransformer
media-json          unchanged shape; video wire-shape tests
media-worker-core   MediaProcessing<S,M>; TransformMedia; MediaOutput<M>; MediaTransformOutcome<M>;
                    WorkDirectory
media-worker-spring ApiCompletionClient<R>; TransformListener<C,R>; TransformController<C,R>;
                    WorkerExceptionHandler; MediaJsonConfiguration; WorkerRabbitConfiguration;
                    CompletionClientFactory
image-worker        Application; WorkerWiringConfiguration; TransformImage; ImageProcessing;
                    ImageProcessor; ImageTransformController; ImageTransformListener; application.yaml
video-worker        the same seven files with VideoProcessor, lazy ffmpeg lookup, port 8093, AGENTS.md
media-api           generic HttpTransformClient<C,R>/RabbitTransformPublisher<C> and four beans;
                    media-aware finalize; /api/completion/video; /api/get/video/...; video topology
                    and dead-letter listener; /api/upload/video; media.video-worker.* config
```

## Compatibility rules

- **JSON is frozen.** Only `implements` clauses are added: no record component is renamed, added, or
  reordered and the `type` discriminator values (`image`, `video`, `jpeg`, `webp`, `mp4`, `hls`) stay.
  `WorkerMessageJsonTest` is the lock and gets video twins plus a "no extra properties" assertion
  (`isIncoming()` must not start serializing an `incoming` property).
- **Queue names are additive.** `media.worker.image-transform`, its routing keys, and its DLQ stay
  byte-identical; the video names are new.
- **Port names are kept** (`ImageTransformer`, `AsyncImageTransformer`) so the documentation and the
  existing tests stay valid; the HTTP/Rabbit implementations become generic.
- **`media-contract` and `media-worker-core` stay framework-free** (ArchUnit rules extended).

## Steps

1. [x] Write this plan into `planning/uploads/video-worker.md`.
2. [x] Contract vocabulary in `media-contract`/`media-json`; tests `:media-contract:test`,
       `:media-json:test`. Done: `WorkerMedia`, the four shared interfaces, the four video records,
       the video queue names, `AssetDeliveryProtocol.of`, the two video ports, the shape tests.
       Note: `isIncoming()` is serialized as `"incoming"` today, so the test locks that property
       instead of assuming it is absent.
3. [x] Create `media-worker-core` and `media-worker-spring`; tests of both. Done:
       `TransformMedia` + `WorkDirectory` + `MediaProcessing` in the core (plain Java, JDK logger),
       the generic adapters and the Rabbit wiring in the spring module.
4. [x] Migrate `image-worker` onto the shared classes; `:image-worker:test` and the shared adapter
       tests are green. The libvips suite and `:media-api:integrationTest` still need the dev image
       and docker (see the note at the end).
5. [x] Build the `video-worker` application and its tests; `:video-worker:test` (six test classes,
       including the `@SpringBootTest` context and the controller slice) is green. The package was
       renamed to `com.example.media.videoworker` (the "no underscores" rule).
6. [x] API transport adapters for video; `:media-api:test` green (`HttpTransformClient`,
       `RabbitTransformPublisher`, the four beans, `media.video-worker.*`).
7. [x] Media-aware API lifecycle (protocol from the spec, metadata by type, `/api/completion/video`,
       `/api/get/video/...`, video topology and failed listener); `:media-api:test` green.
8. [x] API upload entry and client support for video (`StartMediaUpload` + the two pipelines, both
       upload endpoints, `MediaClient.uploadVideo`/`readVideo`); `:media-api:test` and
       `:media-client:test` green.
9. [x] Deployment: the video worker in `compose.yaml` (port `8084:8093`), `run.bash`,
       `MediaComposeStack` (exposed service and the port guard), and the docs.
10. [x] Video journeys in `EndToEndTest` (blocking MP4, async, corrupt source) and the fixture; the
        sources compile. Running the compose-backed test needs docker and a stopped dev stack.
11. [x] Documentation and convention promotion (module AGENTS files, the client and API docs, the
        roadmap, and the root `AGENTS.md` Workers section).

## Risks

| Risk | Mitigation |
|---|---|
| JSON or queue drift | shapes unchanged, wire tests as the lock, additive queue names only |
| Two beans of one generic type | concrete type arguments and distinct bean names; the factory returns the concrete type |
| Annotations on generic base methods | the `@RabbitListener`/`@PostMapping` live on the concrete overrides |
| `@SpringBootTest` needs native binaries | lazy ffmpeg/libvips lookup; real behavior stays in `integrationTest` |
| Video encodes slow the end-to-end test | short fixture, `veryfast`, low resolution, a generous await budget |
| Generalizing the upload/finalize breaks images | the image paths stay byte-identical and green before the video cases land |

## Validation

| Check | Result |
|---|---|
| `:media-contract:test :media-json:test` | green (new shape, queue, and protocol tests) |
| `:media-worker-core:test :media-worker-spring:test` | green (`TransformMediaTest`, the generic completion client) |
| `:image-worker:test :video-worker:test` | green (both `@SpringBootTest` contexts, controller slices, listeners, package renamed) |
| `:media-api:test :media-client:test` (`--rerun-tasks`) | green (video finalize, completion, reads, uploads, adapters, client) |
| `:media-api:integrationTest` | **green**, 1m 07s: compose boots both workers; `blockingVideoUploadThenRead`, `asyncVideoUploadIsFinalizedByTheWorker`, `aCorruptVideoMarksTheAsyncAttemptFailed` and every image journey pass |
| `deployment/test-video-transformations.bash` | green (real ffmpeg, 13 tests) |
| `deployment/test-transformations.bash` | green (real libvips, 10 tests) |

The image transformation report copy needed `StandardCopyOption.REPLACE_EXISTING`: a second run of the
suite failed on the files the first run left in `build/reports/transformations/`.

## Deferred

HLS multi-object delivery (the read path streams the entry point only, so an HLS asset needs a route
for every object), the `/cdn/` edge route for video, on-demand transformations, periodic cleanup, and
GPU/`h264_nvenc` encoding. The raw media kind reuses the same `WorkerMedia` + `MediaProcessing` seam
when it is built.

