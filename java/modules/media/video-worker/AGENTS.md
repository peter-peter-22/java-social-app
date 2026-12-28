# Video worker

Spring Boot application that transforms videos and writes the results to object storage. It is the
image worker's peer: the same blocking HTTP endpoint, the same queued command with a completion call
back to the API, the same retry classification, and the same object lifecycle.

The worker is a thin adapter over the shared runtime: `TransformVideo` maps the neutral result of
`media-worker-core`'s `TransformMedia` to the contract's video records, `VideoProcessor` is the
ffmpeg `MediaProcessing` adapter, and the controller/listener are annotation-only subclasses of
`media-worker-spring`'s generic adapters. Its media kind is one `WorkerMedia.VIDEO` bean: the queue,
the routing keys, the transform path, the completion path, and the original's delivery protocol all
come from it.

- Blocking: the API posts to `/api/transform/video` and waits for the result. The read timeout of
  that call is minutes, not seconds.
- Async: the API publishes the command to `media.worker.video-transform`; the worker runs the same
  use case and posts the result to `/api/completion/video`. Unrecoverable failures dead-letter to
  `media.worker.video-transform.failed`, where the API reports the terminal failure webhook.

The worker writes its results to the staging placement the command names. Every execution allocates
a fresh asset id and prefix for each output, so a retried or redelivered command never overwrites
files from an earlier execution; a staging collision allocates a fresh id. An MP4 output reports
the file as its entry point; an HLS output reports the master playlist as the entry point and every
playlist and segment as an object.

Every output is re-encoded with source metadata disabled (`-map_metadata -1`, `-map_chapters -1`),
so device/location tags are not inherited from the uploaded video. The incoming transformation is
mandatory for image/video uploads, so the uploaded original is replaced by this sanitized result
rather than promoted unchanged. Worker concurrency is bounded by the shared `TransformMedia` permit
set and the listener prefetch/concurrency settings; saturation returns recoverable pressure rather
than starting another ffmpeg encode.

No database, no Liquibase, and no dependency on the media API or the registry. The API owns
finalization, and it derives the result's delivery protocol from the encoding (`VIDEO` for MP4,
`HLS_CMAF` for a playlist).

## Supported inputs

`VideoProcessor` accepts only the source formats in the shared `VideoInputFormats` catalog:
MP4/MOV, WebM, and GIF. It reads the ffprobe demuxer name selected for the actual bytes and maps
that infrastructure-specific name to the shared file types inside the worker; the contract carries
no ffmpeg vocabulary. An unsupported but decodable container and an unreadable source both throw
`InvalidVideoException` (an `IllegalArgumentException`) so the blocking API receives 400 and the
async listener treats the failure as unrecoverable. Generated MP4 and HLS results use a separate
metadata path because output containers are not upload inputs.

## Tests

The transformation output is locked by `VideoProcessorTest` in the `integrationTest` suite: real
ffmpeg against the checked-in fixture, asserting one successful metadata read per supported input
format, dimensions, codecs, playlist structure, relative file sizes, suppression of source container
metadata, and unrecoverable unsupported/corrupt inputs (never byte-exact output, because the encoder
drifts between versions). It needs the ffmpeg/ffprobe binaries, so it runs in the dev image through
`deployment/test-video-transformations.bash`. `TransformVideoTest` covers the mapping to the video
records; `TransformMediaTest` in `media-worker-core` covers the shared algorithm and its saturation
bound. The ffmpeg adapter resolves the binaries on the first use, so the context smoke test runs on
a host without them.

## The codec catalogue

`video-codecs.md` documents every codec, the ffmpeg encoder behind it, client support, the CRF and
bitrate effects, and the measured sizes.