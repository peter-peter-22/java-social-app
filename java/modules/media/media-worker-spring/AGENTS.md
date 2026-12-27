# Media worker Spring adapters

The transport half of the worker runtime: the two entry points every worker shares, the completion
call back to the API, the error mapping, and the queue side. It depends on `media-worker-core` (the
algorithm) and `media-json` (the message shape). A worker does not re-implement any of it; its own
classes are thin adapters over these.

- `TransformController<C, R>` is the blocking entry point and `TransformListener<C, R>` the async one.
  Both are generic and carry no mapping annotation: the worker's subclass adds the `@PostMapping`
  (with `WorkerMedia.transformPath()`) or the `@RabbitListener` (with the command queue). The
  listener acks the message only after the completion call succeeds, so a failure on either step
  makes the container retry or dead-letter the command.
- `ApiCompletionClient<R>` posts a result to the completion path of its media kind with the shared
  retry policy: transport failures and 5xx answers are marked recoverable and retried, a 4xx answer
  is not, and an exhausted policy rethrows the last failure. `CompletionClientFactory` builds it
  from the worker's property keys and returns the concrete type.
- `WorkerRabbitConfiguration` declares the worker's command queue (dead-lettered to the failed queue
  of the same media kind), the shared JSON message converter, and the retry predicate that retries
  only the failures `FailureClassifier` calls recoverable. The workers configure one prefetched,
  single-concurrency consumer with `default-requeue-rejected: false`, so queue processing is bounded
  and an exhausted retry is dead-lettered rather than requeued forever.
- `WorkerExceptionHandler` maps a command that can never succeed to 400, worker saturation to 503,
  and an unexpected failure to 500; it covers the worker's controllers, because this module is never
  on the API's classpath.
  `MediaJsonConfiguration` applies the `MediaJson` mixins to the auto-configured Jackson mapper, so
  the worker speaks the same shape as the web API and the registry.

Each bean the worker adds for a generic adapter declares its concrete type arguments and a distinct
name, so two workers of one generic type cannot collide. A worker application scans
`com.example.media.worker.spring` next to its own package and the Minio adapter.

## Tests

`ApiCompletionClientTest` uses `MockRestServiceServer` for the request body of both kinds and the
retry classification (server errors and transport failures retried, client errors not, exhaustion
rethrown). Each worker's slice tests cover its controller and listener overrides.
