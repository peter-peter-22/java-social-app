# Media worker core

The framework-free worker runtime: the transform algorithm and the ports it needs. Plain Java on
`media-contract` — no Spring, Jackson, JPA, or Minio (`ArchitectureTest` guards this), and logging
goes through the JDK logger.

- `MediaProcessing<S, M>` is the one port a worker supplies: `readMetadata(Path)` and
  `process(Path source, Path outputDir, S spec)` returning a `ProcessedFile<M>` (the entry point plus
  the typed metadata). The production adapters are native (libvips, ffmpeg); the tests use an
  in-memory fake.
- `TransformMedia` is the algorithm every worker runs: download the source, read its metadata,
  transform it once per planned output, upload the produced files under a freshly allocated asset
  prefix, and report the outputs in the command's order — that order is the wire contract with the
  API. Every object is written `ObjectLifetime.TEMPORARY`; the API owns finalization. A fresh asset
  id per execution is what makes a retry or a redelivery safe.
- `MediaOutput<M>` and `MediaTransformOutcome<M>` are the neutral result records; the worker's thin
  mapping service turns them into the contract's per-kind records (`CompletedImageOutput`,
  `CompletedVideoOutput`).
- `WorkDirectory` creates and deletes the per-execution temp directory. Its prefix names the worker
  that created it, so a stray directory is attributable.

## Tests

`TransformMediaTest` locks the algorithm against a fake `MediaProcessing`: the output order, the
fresh asset ids and object keys of a retried command, the temporary lifetime of the uploads, and the
cleanup of the work directory on success and on failure.
