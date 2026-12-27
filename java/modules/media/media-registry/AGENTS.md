# Media registry

JPA and Liquibase adapter for the registry ports of `media-contract`: `UploadRegistry`, `AssetStore`, and `TransformationCatalog`.

The tables and migrations are the registry's schema; do not redesign them here.

The jsonb transformation specs serialize through `MediaJsonFormatMapper`, which delegates to the
shared `media-json` configuration — the same shape the wire format uses.

Every adapter method is one operation that joins the caller's transaction. The finalize transaction boundary belongs to the application service in `media-api`, not to this module: there is no composite finalize operation here.

## Multi-region service verification

`src/serviceVerificationTest` is the media-registry certificate suite on the pinned CockroachDB
image (`cockroachdb/cockroach:v25.3.2`): a three-region cluster and a single-node one-region
cluster, the real Liquibase migrations and Hibernate validate/CRUD through the real ports, and the
region-column DDL-shape probes (visible `region crdb_internal_region` vs hidden `crdb_region`,
composite `(region, ...)` constraints, `EXPLAIN INSERT` uniqueness checks). It is not part of
`check`, needs Docker, and runs with `./gradlew :media-registry:serviceVerificationTest` in about
one minute.

Rules this source set must keep following, and the results measured on the pinned image, are in
`src/serviceVerificationTest/AGENTS.md`.
