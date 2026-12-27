# Media JSON

The JSON shape of the contract types. Jackson mixins and the shared mapper configuration
(`MediaJson`) that the web, the registry's jsonb columns, and the future message queue all
serialize through. The shape tests in this module are the lock.

No Spring, JPA, or Minio: this module is pure Jackson and the only place that knows Jackson.
The domain types in `media-contract` carry no serialization annotations.

The polymorphic `type` property is the versioning seam: a format version is added by extending the
polymorphic serializer with a version field that is empty for the first version; a missing or empty
version reads as the first version. Versioning stays inside this module — no domain or consumer
changes.

The upload id (`UploadIdMixin`) is one plain UUID string on the wire, never an object wrapping the
value: it is a URL path segment, a manifest field, and a webhook field.

The shape is frozen wire vocabulary, so a change is additive only: no record component is renamed,
added, or reordered, and the discriminator values (`image`, `video`, `jpeg`, `webp`, `mp4`, `hls`)
never change. `WorkerMessageJsonTest` is the lock, with an image and a video twin per message. The
derived `incoming` boolean (from a record's `isIncoming()`) is part of the shape and stays
read-only: both kinds derive it from a null transformation name and no consumer sets it.
