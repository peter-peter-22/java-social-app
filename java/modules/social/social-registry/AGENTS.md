# Social registry

JPA and Liquibase adapter for the registry ports of `social-contract` (planned: `UserRegistry`, `PostRegistry`).

The tables and migrations are the registry's schema; do not redesign them here.

Every adapter method is one operation that joins the caller's transaction. Transaction boundaries belong to the application services in `social-api`, not to this module: there is no composite operation here. Mirrors `modules/media/media-registry/AGENTS.md`.
