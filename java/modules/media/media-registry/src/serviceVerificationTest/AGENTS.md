# Media registry multi-region service verification

Certificate suite for the media registry's CockroachDB multi-region assumptions on the pinned
image (`cockroachdb/cockroach:v25.3.2`). It is the media-specific companion of the black-box
`:cockroach-db:serviceVerificationTest` suite: it runs the real Liquibase migrations (the squashed
multi-region media schema), the real startup region bootstrap, the real Hibernate model and the
real repository ports, plus verification-only spike tables for the region-column DDL shapes.

Run it on image changes, changelog/port changes and on demand:

```bash
cd java
./gradlew :media-registry:serviceVerificationTest
```

It needs a Docker daemon and takes about one minute: a three-region cluster of three nodes plus a
single-node one-region cluster. The task is deliberately **not** attached to `check` and is always
out of date: asking for the certificate must actually run it.

## What it certifies

Two fresh clusters on private Docker networks, eleven ordered scenarios in two test classes:

- `MediaRegistryMultiRegionVerificationTest`: three nodes, one per region (`crdb-a`, `crdb-b`,
  `crdb-c`), a fresh database without regions that the startup bootstrap configures
  (`PRIMARY REGION region-a`, `ADD REGION region-b`, `ADD REGION region-c`, `SURVIVE ZONE FAILURE`):
  1. Startup bootstrap + real migrations: `db/db.changelog-master.yaml` applies after the bootstrap;
     Hibernate `ddl-auto: validate` passes with the production entities; the real ports
     (`AssetStore`, `UploadRegistry`, `TransformationCatalog`) register, read and delete
     transformation/asset/metadata/upload/variant rows. The migrated schema has GLOBAL
     `named_transformations`/`transformation_versions`, RBR media tables with the visible region
     column, composite local keys, the cleanup index `(region, status, created_at)` and the global
     upload primary key.
  2. Real RBR schema: `EXPLAIN INSERT` plans (zero uniqueness checks on asset/metadata/variant,
     exactly one on the upload primary key), duplicate and FK behavior (local asset duplicate,
     same id in two regions, cross-region upload duplicate, local upload `(region, asset_id)`
     duplicate, metadata cascade, cross-region FK, referenced asset delete), row homing by gateway
     on the real table, local region-prefixed query plans and the local cleanup index scan, and
     the database zone configuration (`SURVIVE ZONE FAILURE`, replicas in every region).
  3. The visible custom region column shape (`RegionColumnSpikeSchema`):
     `region crdb_internal_region NOT NULL DEFAULT gateway_region()::crdb_internal_region`,
     `LOCALITY REGIONAL BY ROW AS region`, composite `(region, ...)` PK/unique/FK declared in
     `CREATE TABLE`; row homing to the gateway region and an explicit region override.
  4. The hidden `crdb_region` shape with composite constraints declared in `CREATE TABLE`; the
     hidden default `default_to_database_primary_region(gateway_region())`; invisibility in
     `SELECT *`.
  5. `EXPLAIN INSERT` for both spike shapes: zero `uniqueness check:` lines on asset, metadata and
     variant inserts, and exactly one on the upload primary key, plus the region-prefixed FK
     checks.
  6. Duplicate and FK behavior for both spike shapes (same expectations as the real schema).
  7. Hibernate validate + Spring Data CRUD with the region column on the spike schema (`ddl-auto:
     validate`): the visible column mapped as a `String` with a composite `(region, id)`
     `@IdClass` and region-scoped queries; the hidden column mapped read-only
     (`insertable = false, updatable = false`) with inserts homing by the gateway default.
  8. Idempotent other-region startup: a context connected to `region-b` with
     `media.region=region-b` starts against the already-migrated shared database; mismatched
     `media.region` versus `gateway_region()` and a mismatched primary region fail startup.

- `MediaRegistryOneRegionVerificationTest`: one `start-single-node` node with
  `--locality=region=test`, a fresh one-region database created by the startup bootstrap:
  1. Node locality, pinned version.
  2. Bootstrap configures one region (`PRIMARY REGION test REGIONS = test SURVIVE ZONE FAILURE`),
     default zone `num_replicas = 1`, real migrations + Hibernate validate + real repository CRUD,
     GLOBAL/RBR table localities.
  3. The real RBR schema on one region: homing to `test`, single replica and leaseholder in
     `region=test`, and zero `EXPLAIN INSERT` uniqueness checks on asset, metadata, variant and
     the upload primary key (with one region every index is local); the cleanup scan uses the
     local status index range.

## Rules this source set must keep following

- Never attach the suite to `check`, and never make the fast single-node `CockroachIntegrationTest`
  fixture depend on it.
- Pin the image deliberately: `cockroachdb/cockroach:v25.3.2` (same pin as the cockroach-db
  certificate suite). Re-run the suite and re-measure the table below before changing assertions.
- Use fresh containers, random mapped host ports and the container-network aliases; no fixed host
  ports, no shared volumes, no clusters shared with the fast tests.
- Startup contract: `start` (first node in `--join` only, then `cockroach init`) for the
  three-region cluster, `start-single-node` for the one-region node; `--max-sql-memory=256MiB` as
  a floor; wait for every mapped SQL port and the expected region count.
- Every wait is a bounded poll on an observable. No fixed sleeps, no assumptions about range ids.
- The bootstrap scenario creates the database **without** regions and lets the real startup
  bootstrap configure it; do not pre-configure regions in the setup.
- The real migration scenarios run the production `db/db.changelog-master.yaml` unchanged. The
  spike tables are verification-only resources (`RegionColumnSpikeSchema`) and never touch the
  production changelog. Spike helper names are `spikeInsert*` to avoid colliding with the shared
  `RealSchemaSql` helpers.
- Probe output is part of the result. The suite prints `[verification] ...` lines; record changes
  in this file and the plan when they happen.
- On failure the fixture dumps databases, regions, zone configurations, jobs and container logs.

## Measured on v25.3.2

| Question | Result |
| --- | --- |
| Does `CREATE TABLE ... LOCALITY REGIONAL BY ROW AS region` with a visible `crdb_internal_region` column work? | Yes. The column needs the explicit type and the default must be cast: `region crdb_internal_region NOT NULL DEFAULT gateway_region()::crdb_internal_region`. Rows home to the gateway region; an explicit value wins. |
| Are composite `(region, ...)` PK/unique/FK constraints local? | Yes when declared in `CREATE TABLE` with the region column. `EXPLAIN INSERT` shows 0 `uniqueness check:` lines on asset/metadata/variant and exactly 1 on the upload primary key (the only global check). FK checks target region-prefixed indexes (local lookups, not uniqueness checks). |
| Can the region column be added to a constraint later? | Not via `ALTER TABLE ... ADD CONSTRAINT` (rejected `0A000`, measured by the cockroach-db suite); it works when declared in `CREATE TABLE` (both the visible and hidden shapes). |
| Hidden `crdb_region` vs visible `region`? | Both work. Hidden: default `default_to_database_primary_region(gateway_region())`, invisible in `SELECT *`, readable and writable by name. Visible: a normal mapped column, visible everywhere. |
| Does Hibernate 7.2.19 `ddl-auto: validate` accept `crdb_internal_region`? | Yes. A plain `String` mapping validates on the visible column; a read-only (`insertable=false, updatable=false`) mapping validates on hidden `crdb_region`. Composite `@IdClass(region, id)` CRUD and region-scoped Spring Data queries work. |
| Cross-region duplicate upload id? | Rejected `23505` on the upload primary key (the one global unique check). A local duplicate asset id is rejected `23505`; the same id in another region is a separate asset. |
| FK behavior? | Metadata `ON DELETE CASCADE` deletes with its asset; a composite FK rejects a cross-region reference (`23503`); deleting an asset still referenced by an upload is rejected (`23503`). The upload needs a local `UNIQUE (region, id)` for the variant's composite FK (it adds no global check). |
| Do the real migrations run on a multi-region database? | Yes: the startup bootstrap configures regions before Liquibase, `db.changelog-master.yaml` applies, `GLOBAL` transformations and `REGIONAL BY ROW AS region` media tables are created, Hibernate validate passes and real repository CRUD works. |
| Cleanup index? | `CREATE INDEX stored_asset_status_created_at ON stored_asset (region, status, created_at)` works; `(status, created_at)` without `region` fails on an RBR table (`XX000`: index missing matching PARTITION BY), and `PARTITION BY` on a new index is rejected in a multi-region DB (`0A000`). With `region` in the query and index, `EXPLAIN` scans the local status range (`[/'region-a'/'DELETED'/... - /'region-a'/'DELETED']`, `distribution: local`). |
| Extra index on the upload? | `CREATE INDEX upload_incoming_transformation_version ON upload (incoming_transformation_version_id)` works on the RBR upload table; including `region` fails (`hash sharded indexes cannot include implicit partitioning columns`). |
| Database zone configuration? | The bootstrap sets `SURVIVE ZONE FAILURE`; measured on three regions: `num_replicas = 5`, `num_voters = 3`, `constraints = '{+region=region-a: 1, +region=region-b: 1, +region=region-c: 1}'`, `voter_constraints = '[+region=region-a]'`, `lease_preferences = '[[+region=region-a]]'`. |
| Startup gateway assertion? | A context with `media.region=region-a` connected to a `region-b` node fails before Liquibase with a `gateway_region()` mismatch; a context for `region-b` starts idempotently on the shared database. A configured primary region that differs from the database's primary region is rejected. |
| One-region single node? | `start-single-node --insecure --locality=region=test` + bootstrap `SET PRIMARY REGION 'test'` gives a one-region database with `num_replicas = 1`, all ranges and leaseholders in `region=test`, migrations/validate/CRUD work, and the RBR schema works with 0 uniqueness checks on every insert (no global check with one region). |

## Out of scope

Region/zone outage and failure scenarios (the black-box `:cockroach-db:serviceVerificationTest`
owns them), latency/throughput assertions beyond `EXPLAIN` plans, backups/restores, CDC and
upgrades beyond re-running the certificate.

## Layout

- `java/com/example/media/registry/MediaRegistryVerificationCluster.java` - the three-region and
  one-region fixtures, JDBC helpers, bounded polling, diagnostics.
- `java/com/example/media/registry/RealSchemaSql.java` - insert/scan statements for the real
  migrated schema.
- `java/com/example/media/registry/RegionColumnSpikeSchema.java` - the visible/hidden RBR spike DDL.
- `java/com/example/media/registry/MediaRegistryMultiRegionVerificationTest.java` - ordered
  three-region scenarios.
- `java/com/example/media/registry/MediaRegistryOneRegionVerificationTest.java` - ordered
  one-region scenarios.
- `java/com/example/media/registry/RegistryCrudProbe.java` - the real-port CRUD both suites run.
- `java/com/example/media/registry/VerificationSql.java` - the JDBC/`EXPLAIN` readers shared by both.
- `java/com/example/media/registry/VerificationApplication.java` - the real registry adapter context.
- `java/com/example/media/spike/` - the verification-only spike entities, repositories and context.
