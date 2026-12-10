# Social client

The client SDK of the social service: Spring `RestClient` facades over the social web API.

- `SocialClient` — create a post (`createPost`), read one (`getPost`), and read a public user by handle (`getUser`), authenticated with the access JWT; the wire format is the social API's own JSON. Every post response carries the same nested `UserResponse` public view.

Depends on the contract (plus `media-client` for the joint post+upload workflow); the `ArchitectureTest` guards it away from the server internals. Error answers throw `RestClientResponseException` (a missing or deleted post is a 404 exception). Mirrors `modules/media/media-client/AGENTS.md`.

## Tests

`MockRestServiceServer`-based: the request shapes and the response parsing are locked per facade.

## Testing tool only

This module will only be used by the end-to-end test as a rest client for the social service.
This module might be unnecessary, it's a subject to change.

TODO: decide what to do with this before making the end-to-end test. 