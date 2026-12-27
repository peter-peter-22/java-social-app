# Social API

Spring Boot application that owns user and post requests. It runs the social registry's migrations. Media files stay in the media service: posts reference finalized media uploads by `uploadId` + `version` and the API resolves them through `media-client`, never through media server internals.

The JPA entities, CRUD repositories, `*Store` adapters, and the Liquibase changelogs live in `social-registry`; this module depends on it and runs the registry's migrations. The auth slice keeps the adapters entity-only for now; the post slice talks to the `PostRegistry` port (`JpaPostRegistry` in the registry). See `../social-registry/AGENTS.md`.

Implemented use cases: auth, read user, create/read post, issue upload permission, and update profile with picture/banner. Post-facing use cases return `PostDetails` (post plus public author and attachment snapshots); profile reads return `UserDetails`. `/api/auth/me` remains the private auth identity answer. Remote media checks run before the social write transaction; receipt confirmation, attachment snapshot rows, and the post/profile change commit together. A media outage is 503, a missing/finished receipt or unfinished upload is 409, bad attachment input is 400.

Upload permission issuance is quota-limited (`social.upload-quota`): a durable sliding window over receipt rows per user/purpose plus a wider per-user cap (defaults: 15 minutes, 10 per purpose, 20 per user). Issuances are counted, including failed/expired rows, so token hoarding and purpose-switching do not bypass the limit. The authoritative count/insert locks the user row; the media call stays outside the database transaction and an over-quota request answers 429 with `Retry-After`.

`UploadReceiptCleanup` runs on a schedule (`social.upload-cleanup`, fixed delay, batch/page bounds, configurable switch). It atomically moves stale `ISSUED`/`READY`/`FAILED` receipts to `EXPIRED`, calls the media admin `DELETE /api/admin/upload/{uploadId}` (404 is already gone) and records `media_deleted_at`, then purges cleaned `EXPIRED` rows after the retention period. `CONFIRMED` receipts are never cleaned. A post/profile confirmation transaction and cleanup race through the same guarded status update: only one wins, so a receipt cannot confirm against media that cleanup deleted. Raw tokens are never logged; `LoggingEmailVerificationSender` logs only the recipient.

The application scans `com.example.social.api`. Keep the scans narrow; do not blanket-scan `com.example`.

## Tests

`PostLifecycleTest` and `UserLifecycleTest` lock the current HTTP paths against the real database; profile/lookup constraints are locked by `UserRegistryIT` in `social-registry`. `AuthLifecycleTest` and `AuthPendingRegistrationExpiryTest` lock the two-stage registration/verification flow with the outbound `EmailVerificationSender` mocked; the verification token is captured at that email boundary, never read from registry internals.

The behavior lock is `PostUploadEndToEndTest` in the `integrationTest` suite: one command (`./gradlew :social-api:integrationTest`) boots the joint compose stack of `deployment` (the included media stack plus the media API) with Testcontainers, runs the social API in-process, and drives both APIs through `social-client` and `media-client` over HTTP only. Do not fold the compose-backed test into the normal unit-test run. `MediaLifecycleTest` and `MediaConfirmationTest` cover the social workflow with the media client boundary mocked. `UploadQuotaHttpTest` exercises 429/`Retry-After`, `UploadQuotaStoreIT`/`UploadReceiptCleanupStoreIT` exercise the real schema and guarded transitions, `UploadReceiptCleanupTest` covers cleanup orchestration/retry, and `LoggingEmailVerificationSenderTest` proves verification tokens never enter logs.

## Important locations
- `./auth.md`: JWT and authentication documentation.
- `../social-registry/src/main/resources/db/db.changelog-master.yaml`: the master migration file (owned by `social-registry`, run by this module).