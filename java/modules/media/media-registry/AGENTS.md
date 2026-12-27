# Media registry

JPA and Liquibase adapter for the registry ports of `media-contract`: `UploadRegistry`, `AssetStore`, and `TransformationCatalog`.

The tables and migrations are the registry's schema; do not redesign them here.

- `db/changelog/000-create-media-schema.sql` is the squashed multi-region schema: `GLOBAL`
  transformations and `REGIONAL BY ROW` media tables with the visible `region` column and composite
  `(region, ...)` constraints. The upload primary key `(id)` is the single global uniqueness check.
- `database/MediaDatabaseBootstrap` runs before Liquibase as a `BeanPostProcessor` on the
  `SpringLiquibase` bean: it bootstraps the database primary region and region list from
  `media.region`/`media.database.*`, sets `SURVIVE ZONE FAILURE`, and asserts `gateway_region()`
  equals the deployment's `media.region`. The bootstrap is idempotent for repeated regional
  startups.
- Ports are region-qualified: asset keys are `(region, assetId)`, metadata/variant/cleanup queries
  include the region, and `UploadRegistry.findUpload` is the one global lookup (the returned
  `Upload` carries its region for the child asset lookup). `JpaAssetStore` takes the region of a
  new asset from its placement. Entity ids are composite `@IdClass` keys on the visible region
  column (`AssetEntityId`, `ImageMetadataEntityId`, `VideoMetadataEntityId`,
  `VariantEntityId`); `UploadEntity` keeps the global upload id and stores its region column.

The jsonb transformation specs serialize through `MediaJsonFormatMapper`, which delegates to the
shared `media-json` configuration — the same shape the wire format uses.

Every adapter method is one operation that joins the caller's transaction. The finalize transaction boundary belongs to the application service in `media-api`, not to this module: there is no composite finalize operation here.

## Multi-region service verification

`src/serviceVerificationTest` is the media-registry certificate suite on the pinned CockroachDB
image (`cockroachdb/cockroach:v25.3.2`): a three-region cluster and a single-node one-region
cluster, the real Liquibase migrations, the startup bootstrap and Hibernate validate/CRUD through
the real ports, plus the region-column DDL-shape probes (visible `region crdb_internal_region` vs
hidden `crdb_region`, composite `(region, ...)` constraints, `EXPLAIN INSERT` uniqueness checks).
It is not part of `check`, needs Docker, and runs with
`./gradlew :media-registry:serviceVerificationTest` in about one minute.

Rules this source set must keep following, and the results measured on the pinned image, are in
`src/serviceVerificationTest/AGENTS.md`.
