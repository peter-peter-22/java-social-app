# Social API

Spring Boot application that owns user and post requests. It runs the social registry's migrations. Media files stay in the media service: posts reference finalized media uploads by `uploadKey` + `version` and the API resolves them through `media-client`, never through media server internals.

The JPA entities, CRUD repositories, `*Store` adapters, and the Liquibase changelogs live in `social-registry`; this module depends on it and runs the registry's migrations. The auth slice keeps the adapters entity-only for now; the post slice talks to the `PostRegistry` port (`JpaPostRegistry` in the registry). See `../social-registry/AGENTS.md`.

Implemented use cases: auth, read user, create/read post, issue upload permission, and update profile with picture/banner. Post-facing use cases return `PostDetails` (post plus public author and attachment snapshots); profile reads return `UserDetails`. `/api/auth/me` remains the private auth identity answer. Remote media checks run before the social write transaction; receipt confirmation, attachment snapshot rows, and the post/profile change commit together. A media outage is 503, a missing/finished receipt or unfinished upload is 409, bad attachment input is 400.

The application scans `com.example.social.api`. Keep the scans narrow; do not blanket-scan `com.example`.

## Tests

`PostLifecycleTest` and `UserLifecycleTest` lock the current HTTP paths against the real database; profile/lookup constraints are locked by `UserRegistryIT` in `social-registry`. `AuthLifecycleTest` and `AuthPendingRegistrationExpiryTest` lock the two-stage registration/verification flow with the outbound `EmailVerificationSender` mocked; the verification token is captured at that email boundary, never read from registry internals.

The behavior lock is `PostUploadEndToEndTest` in the `integrationTest` suite: one command (`./gradlew :social-api:integrationTest`) boots the joint compose stack of `deployment` (the included media stack plus the media API) with Testcontainers, runs the social API in-process, and drives both APIs through `social-client` and `media-client` over HTTP only. Do not fold the compose-backed test into the normal unit-test run. `MediaLifecycleTest` and `MediaConfirmationTest` cover the social workflow with the media client boundary mocked.

## Important locations
- `./auth.md`: JWT and authentication documentation.
- `../social-registry/src/main/resources/db/db.changelog-master.yaml`: the master migration file (owned by `social-registry`, run by this module).