# Image worker

Spring Boot application that transforms images and writes the results to object storage.

The worker is a thin adapter over the shared runtime: `TransformImage` maps the neutral result of
`media-worker-core`'s `TransformMedia` to the contract's image records, `ImageProcessor` is the
libvips `MediaProcessing` adapter, and the controller/listener are annotation-only subclasses of
`media-worker-spring`'s generic adapters. Everything the two workers do the same way lives there.

The worker writes its results to the staging placement the command names. Every execution allocates
a fresh asset id and prefix for each output, so a retried or redelivered command never overwrites
files from an earlier execution; a staging collision allocates a fresh id.

No database, no Liquibase, and no dependency on the media API or the registry. The API owns finalization.

Every output is sanitized: the source is autorotated before geometry operations, so an Android
`RightTop`/portrait photo is upright even after its EXIF is removed; JPEG/WebP savers strip source
metadata (EXIF/GPS/IPTC/XMP/camera fields and the color profile), so it does not reach a public media
object. The incoming transformation is mandatory for image/video uploads, which means the uploaded
original is replaced by this sanitized result rather than promoted unchanged. `ImageProcessorTest`
locks both the sample image's `RightTop` orientation (4032x2268 stored → 2268x4032 upright) and the
absence of its GPS/EXIF directories. Worker concurrency is bounded by the shared `TransformMedia`
permit set and the listener prefetch/concurrency settings; saturation returns recoverable pressure
rather than starting another libvips transform.

## Tests

`ImageProcessor` accepts only the source formats in the shared `ImageInputFormats` catalog. It reads
the `vips-loader` selected for the actual bytes and maps that infrastructure-specific loader name to
the shared file types inside the worker; the contract carries no libvips vocabulary. A decodable but
unsupported format (for example TIFF) and an unreadable source both throw `InvalidImageException`
(an `IllegalArgumentException`) so the blocking API receives 400 and the async listener treats the
failure as unrecoverable.

The actual input is also the media format authority: the worker does not trust the uploaded extension
or content type, and it does not need an API-side magic-byte check. Worker outputs are downloaded
with the normal object-store path and transformed by libvips/ffmpeg; the API only does intake size
and declaration checks.

The transformation output is locked by `ImageProcessorTest` in the `integrationTest` suite: real
libvips against generated fixture images, asserting one successful transform per supported input
format, dimensions of crop and pad, resolution limits, encoding round-trips, the Android
GPS/orientation fixture (upright output and no EXIF/GPS directories), and unrecoverable
unsupported/corrupt input. It needs the native libvips library, so it runs in the JDK + libvips dev
image through `deployment/test-transformations.bash`, not in the normal unit-test run. The suite
copies every output to `build/reports/transformations/` for visual inspection (the purpose of the
removed docker test). `TransformImageTest` covers the mapping to the image records;
`TransformMediaTest` in `media-worker-core` covers the shared algorithm and its saturation bound.
