# Media registry multi-region service verification

Certificate suite for the media registry's CockroachDB multi-region assumptions on the pinned
image (`cockroachdb/cockroach:v25.3.2`). It is the media-specific companion of the black-box
`:cockroach-db:serviceVerificationTest` suite: it runs the real Liquibase migrations, the real
Hibernate model and the real repository ports, plus verification-only spike tables for the
region-column DDL shapes. It never touches the production schema.

Run it on image changes and on demand:

```bash
cd java
./gradlew :media-registry:serviceVerificationTest
```

It needs a Docker daemon and takes about one minute: a three-region cluster of three nodes plus a
single-node one-region cluster. The task is deliberately **not** attached to `check` and is always
out of date: asking for the certificate must actually run it.

## What it certifies

Two fresh clusters on private Docker networks, nine ordered scenarios in two test classes:

- `MediaRegistryMultiRegionVerificationTest`: three nodes, one per region (`crdb-a`, `crdb-b`,
  `crdb-c`), one multi-region database (`PRIMARY REGION region-a`, `ADD REGION region-b`,
  `ADD REGION region-c`, `SURVIVE ZONE FAILURE`):
  1. Three-region declarations; the real `db/db.changelog-master.yaml` applies; Hibernate
     `ddl-auto: validate` passes with the production entities; the real ports (`AssetStore`,
     `UploadRegistry`, `TransformationCatalog`) register, read and delete
     transformation/asset/metadata/upload/variant rows. The migrated tables default to
     `LOCALITY REGIONAL BY TABLE IN PRIMARY REGION` (the multi-region migration rewrite is a later
     step).
  2. The visible custom region column shape: `region crdb_internal_region NOT NULL DEFAULT
     gateway_region()::crdb_internal_region`, `LOCALITY REGIONAL BY ROW AS region`, composite
     `(region, ...)` PK/unique/FK declared in `CREATE TABLE`; row homing to the gateway region and
     an explicit region override.
  3. The hidden `crdb_region` shape with composite constraints declared in `CREATE TABLE`; the
     hidden default `default_to_database_primary_region(gateway_region())`; invisibility in
     `SELECT *`.
  4. `EXPLAIN INSERT` for both shapes: zero `uniqueness check:` lines on asset, metadata and
     variant inserts, and exactly one on the upload primary key, plus the region-prefixed FK
     checks.
  5. Duplicate and FK behavior for both shapes: local duplicate asset id `23505`; the same asset id
     in another region accepted; cross-region duplicate upload id `23505` on the upload PK; local
     duplicate upload `(region, asset_id)` `23505`; metadata `ON DELETE CASCADE`; cross-region
     composite FK `23503`; deleting an asset referenced by an upload `23503`.
  6. Hibernate validate + Spring Data CRUD with the region column (`ddl-auto: validate` against the
     spike schema): the visible column mapped as a `String` with a composite `(region, id)`
     `@IdClass` and region-scoped queries; the hidden column mapped read-only
     (`insertable = false, updatable = false`) with inserts homing by the gateway default.

- `MediaRegistryOneRegionVerificationTest`: one `start-single-node` node with
  `--locality=region=test`, a one-region database (`SET PRIMARY REGION 'test'`):
  1. Node locality, one-region declarations and default zone `num_replicas = 1`.
  2. Real migrations + Hibernate validate + real repository CRUD on the one-region database.
  3. The visible region-column RBR shape: homing to `test`, all replicas and leaseholder in
     `region=test`, and zero `EXPLAIN INSERT` uniqueness checks (with one region the upload primary
     key is local too).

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
- The spike tables are verification-only resources (`RegionColumnSpikeSchema`) and never touch the
  production changelog. The real migration scenarios run the production
  `db/db.changelog-master.yaml` unchanged.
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
| Do the real migrations run on a multi-region database? | Yes: `db.changelog-master.yaml` applies on the three-region DB, tables default to `LOCALITY REGIONAL BY TABLE IN PRIMARY REGION`, Hibernate validate passes, real repository CRUD works. (The multi-region locality rewrite is step 4.) |
| One-region single node? | `start-single-node --insecure --locality=region=test` + `ALTER DATABASE ... SET PRIMARY REGION 'test'` gives a one-region database with `num_replicas = 1`, all ranges and leaseholders in `region=test`, migrations/validate/CRUD work, and the RBR shape works with 0 uniqueness checks on every insert (no global check with one region). |

## Out of scope

Region/zone outage and failure scenarios (the black-box `:cockroach-db:serviceVerificationTest`
owns them), the multi-region migration rewrite and region-qualified production ports (step 4),
latency/throughput/query-plan assertions beyond `EXPLAIN INSERT`, backups/restores, CDC and
upgrades beyond re-running the certificate.

## Layout

- `java/com/example/media/registry/MediaRegistryVerificationCluster.java` - the three-region and
  one-region fixtures, JDBC helpers, bounded polling, diagnostics.
- `java/com/example/media/registry/RegionColumnSpikeSchema.java` - the visible/hidden RBR spike DDL.
- `java/com/example/media/registry/MediaRegistryMultiRegionVerificationTest.java` - ordered
  three-region scenarios.
- `java/com/example/media/registry/MediaRegistryOneRegionVerificationTest.java` - ordered
  one-region scenarios.
- `java/com/example/media/registry/RegistryCrudProbe.java` - the real-port CRUD both suites run.
- `java/com/example/media/registry/VerificationSql.java` - the JDBC/`EXPLAIN` readers shared by both.
- `java/com/example/media/registry/VerificationApplication.java` - the real registry adapter context.
- `java/com/example/media/spike/` - the verification-only spike entities, repositories and context.

