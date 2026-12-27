# Media contract

Pure Java types and ports for the media service. No Spring, JPA, Minio, or Jackson. The JSON shape
of these types is defined by the mixins in `media-json`.

The Minio object-storage adapter implements the `ObjectStore` port behind an `implementation`
dependency, so its Minio argument types stay behind the port and never leak into application
services.

The domain types are immutable (records or Lombok `@Value`) and `@NullMarked`: upload,
asset, variant, and transformation spec, plus the worker command and result. No JPA entities, Minio
argument classes, or Spring repositories.

Asset identity is region-scoped: the asset key is `(region, assetId)` and the ports take the region
(placements already carry it). `Upload` and `NewUpload` carry the upload's region; upload lookup by
id is the one global lookup, while variant, metadata and cleanup operations are region-qualified.
`AssetStore.registerAsset` takes the region from the new asset's placement.

Object keys: the asset id is the key prefix, `.` becomes `_` in keys, and `ObjectPrefix.resolve` is
the single key policy the API and the workers share.

The object-store port separates the two placements: `stagingPlacement()` is the regional staging
bucket of temporary upload and worker objects, and `homePlacement()` is the versioned media bucket
recorded on finalized assets. Writers use conditional staging `put` calls (an existing key fails
with `ObjectAlreadyExistsException` so the caller allocates a fresh asset id), and finalization
calls `promote(List<ObjectMove>)` to copy the kept objects staging→media server-side. There are no
object tags or object lifetimes in the contract.
