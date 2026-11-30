# Media client

The client SDK of the media service: two Spring `RestClient` facades over the web API, speaking the
shared media JSON shape (`media-json`).

- `MediaAdminClient` — the admin facade: registers named transformations, issues upload permissions,
  and mints download tokens for private reads, with the `X-Admin-Key` header (admin uploads come
  later).
- `MediaClient` — the browser's operations: multipart image, video, and raw upload (presenting the issued
  upload permission), read original, variant, and any object of a variant by its relative path of
  either kind (with the cache version and download credential of a private read), poll the queued
  upload status.

`uploadRaw` uses the shared upload request with no transformations or async processing;
`readRawOriginal` reads the finalized raw file, optionally with a private download credential.
The existing `DownloadedImage` response record is also used for raw files (as it is for videos).

Depends on the contract and `media-json` only; the `ArchitectureTest` guards it away from the
server internals. Error answers throw `RestClientResponseException` (standard RestClient
behavior). The TypeScript browser client in `../../typescript/media-client` is deprecated: it will be
generated from the future OpenAPI definition, so it is not kept in sync with this module.

## Tests

`MockRestServiceServer`-based: the request shapes and the response parsing are locked per facade.