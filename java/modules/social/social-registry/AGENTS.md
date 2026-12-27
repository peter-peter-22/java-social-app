# Social registry

JPA and Liquibase adapter for the social service. It owns the auth persistence (including `pending_registration`), the public `user_profile` table (including current picture/banner upload references), the `post` table, and the media receipt/snapshot tables: `upload_receipt`, `media_attachment`, `media_attachment_variant`, and `post_attachment` (all changelogs under `src/main/resources/db/`).

The media snapshot adapters accept only an authoritative `MediaAttachment` prepared by the application service. Receipt confirmation is a conditional `ISSUED`/`READY` -> `CONFIRMED` update, so a concurrent publish/update cannot consume the same receipt twice. Attachment rows are immutable; historical variant rows preserve each pinned transformation-version id.

`upload_receipt` has `EXPIRED` as a terminal cleanup state plus `media_deleted_at`; the migration adds indexes `(status, created_at)`, `(owner_id, purpose, created_at)`, and `(owner_id, created_at)` for cleanup and the receipt sliding-window quota. `JpaUploadQuotaStore` locks the owner row and counts/inserts in one transaction; `JpaUploadReceiptCleanupStore` performs guarded stale/expired transitions and media-deletion bookkeeping. `CONFIRMED` rows are retained as attachment history.

The tables and migrations are the registry's schema; do not redesign them here.

Every adapter method is one operation that joins the caller's transaction. Transaction boundaries belong to the application services in `social-api`, not to this module: there is no composite operation here. Mirrors `modules/media/media-registry/AGENTS.md`.

## Public users versus credentials

The auth slice remains **entity-only**: the `*Store` adapters return JPA entities and `social-api` uses them directly. This is deliberate — auth state is security-internal with a single consumer, and putting `passwordHash`/session models in `social-contract` would expose them to `social-client`.

The public user slice is separate: `JpaUserRegistry` maps `UserProfileEntity` to the contract `User`, which contains only id, username, handle, and bio. `user_profile` is one-to-one with `social_user`. Registration is two-stage: the application service first stores only a `pending_registration` row (profile fields, password hash, and verification-token hash, with no reference to `social_user`) and sends the verification email; verification locks and consumes that pending row, then creates the verified `social_user` (with `email_verified_at` already set) and its `user_profile` in one application transaction. The legacy `email_verification_token` table was superseded; its migration removed legacy unverified users and tokens while leaving verified accounts untouched. This is the identity-vs-credentials split, so secrets stay out of `social-contract` and public-profile reads do not load credential columns.

The post slice is implemented through the `PostRegistry` port: `JpaPostRegistry` maps `PostEntity` to the contract `Post` record, and the handler hides `DELETED` rows from reads. The public author is composed in `social-api`, not in the post registry.

The store integration tests boot their own schema from this module's changelog (`TestApplication` + `CockroachIntegrationTest`), the same way `media-registry` does.
