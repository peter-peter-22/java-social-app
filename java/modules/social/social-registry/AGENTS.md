# Social registry

JPA and Liquibase adapter for the social service. It owns the auth persistence — the `social_user`, `auth_refresh_session`, `email_verification_token`, and `oauth_account` tables (the changelogs under `src/main/resources/db/`), their JPA entities, CRUD repositories, and `*Store` adapters — and the `post` table behind `JpaPostRegistry` (the `PostRegistry` port).

The tables and migrations are the registry's schema; do not redesign them here.

Every adapter method is one operation that joins the caller's transaction. Transaction boundaries belong to the application services in `social-api`, not to this module: there is no composite operation here. Mirrors `modules/media/media-registry/AGENTS.md`.

## Status: entity-only for now

The auth slice is **entity-only**: the `*Store` adapters return JPA entities and `social-api` uses them directly. This is deliberate — auth state is security-internal with a single consumer, and putting `passwordHash`/session models in `social-contract` would expose them to `social-client`. When the post/user use cases grow, introduce domain models and driven ports for the public `User` (an identity-vs-credentials split, so secrets stay out of `social-contract`).

The post slice is implemented through the `PostRegistry` port: `JpaPostRegistry` maps `PostEntity` to the contract `Post` record, and the handler hides `DELETED` rows from reads.

The store integration tests boot their own schema from this module's changelog (`TestApplication` + `CockroachIntegrationTest`), the same way `media-registry` does.
