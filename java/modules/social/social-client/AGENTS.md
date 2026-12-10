# Social client

The client SDK of the social service: Spring `RestClient` facades over the social web API.

- `SocialClient` — issue an upload permission, create a post with attachment receipt ids, read a post, read a public user by handle, and update the caller's profile picture/banner/name, authenticated with the access JWT. Every post/user response carries the same reusable public user and media attachment views. Error answers throw `RestClientResponseException` (a finished receipt is a 409 exception).

Depends on the contract (plus `media-client` for the joint post+upload workflow); the `ArchitectureTest` guards it away from the server internals. Mirrors `modules/media/media-client/AGENTS.md`.

## Tests

`MockRestServiceServer`-based: the request shapes and the response parsing are locked per facade, including upload permission issuance and explicit profile media actions.

## Testing tool only

This module is currently driven by the joint `PostUploadEndToEndTest`; the TypeScript client owns browser consumption. The hand-written Java client remains the same-language SDK for server-side and end-to-end use.