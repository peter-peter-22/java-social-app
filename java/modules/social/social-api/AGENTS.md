# Social API

Spring Boot application that owns user and post requests. It runs the social registry's migrations. Media files stay in the media service: posts reference finalized media uploads by `uploadKey` + `version` and the API resolves them through `media-client`, never through media server internals.

The JPA entities, CRUD repositories, `*Store` adapters, and the Liquibase changelogs live in `social-registry`; this module depends on it and runs the registry's migrations. The auth slice keeps the adapters entity-only for now; the post slice talks to the `PostRegistry` port (`JpaPostRegistry` in the registry). See `../social-registry/AGENTS.md`.

Implemented use cases: register/verify/login/refresh/logout/me (auth) and create post / read post (`CreatePost`, `ReadPost`, `PostController`). Planned: attach media to a post, the author/feed lists. One application service per use case; the controllers only map HTTP: a missing post is 404, bad input is 400, and an unexpected failure is 500. Driven ports: `PostRegistry` today; `UserRegistry` and `media-client` for the upload/read side later.

The application scans `com.example.social.api`. Keep the scans narrow; do not blanket-scan `com.example`.

## Tests

The behavior lock is `PostUploadEndToEndTest` in the `integrationTest` suite (planned, not built yet): one command (`./gradlew :social-api:integrationTest`) boots the joint compose stack of `deployment` with Testcontainers and drives both APIs through `social-client` and `media-client` over HTTP only — no in-process ports, no registry internals. Do not fold the compose-backed test into the normal unit-test run.

## Important locations
- `./auth.md`: JWT and authentication documentation.
- `../social-registry/src/main/resources/db/db.changelog-master.yaml`: the master migration file (owned by `social-registry`, run by this module).