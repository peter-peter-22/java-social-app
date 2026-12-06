# Social client

The client SDK of the social service: Spring `RestClient` facades over the social web API, speaking the shared media JSON shape (`media-json`) for the attachment references.

- `SocialClient` (planned) — the browser's operations: create user, create post, attach media (`uploadKey` + `version`), read post/feed.

Depends on the contract only (plus `media-contract`/`media-json` for the attachment reference types when they are needed); the `ArchitectureTest` guards it away from the server internals. Error answers throw `RestClientResponseException` (standard RestClient behavior). Mirrors `modules/media/media-client/AGENTS.md`.

## Tests

`MockRestServiceServer`-based: the request shapes and the response parsing are locked per facade.

## Testing tool only

This module will only be used by the end-to-end test as a rest client for the social service.
This module might be unnecessary, it's a subject to change.

TODO: decide what to do with this before making the end-to-end test. 