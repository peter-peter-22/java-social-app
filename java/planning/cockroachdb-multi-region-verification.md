# CockroachDB multi-region service verification

## Purpose

Add a reproducible black-box certificate suite for the real pinned CockroachDB image
(`cockroachdb/cockroach:v25.3.2`): synchronous replication, locality-aware replica placement,
survival of a zone failure, survival of a region failure, recovery, and the failure behaviour of
the table shapes the application will use.

This is an infrastructure compatibility test, not an application test. It runs on image changes and
on demand, outside the normal `test` and `check` tasks.

## Scope

The suite certifies **CockroachDB mechanics and their observable invariants**. It deliberately does
not encode application schema or an undecided locality design; the social schema's locality DDL is
still open, and this suite is what supplies the evidence for that decision.

In scope:

| Concern | Why it is here |
| --- | --- |
| Region-failure availability and recovery of region-surviving tables | The baseline guarantee the application will rely on |
| Zone-failure survival of a single-region table | Untested today; the mechanism a region-pinned table relies on |
| Expected *unavailability* of a region-pinned table when its region dies | The documented trade-off, not an accident to discover in production |
| Replica placement, voter counts, learner/non-voter behaviour | Proves the physical layout, not only logical reads |
| Global uniqueness of email/handle values across regions | Both the `GLOBAL` table form and the `REGIONAL BY ROW` unique-index form |
| Referential integrity across the locality mix | Regional child → global parent, and regional self-references |
| Pinning mechanisms available on this image (placement policy, super regions, cross-database FKs) | Answers "how would we implement the single-region table?" on the pinned image |

Out of scope, on purpose:

- Latency, throughput and write amplification (including the `GLOBAL` write penalty). Container
  timings are meaningless here.
- Query plans and locality-optimised search (`EXPLAIN` distribution). That is SQL design review.
- The real `social_user` / `user_profile` / `post` changelogs. Those belong in a later
  `social-registry` verification suite: `common` must never depend on `social-registry`.
- A specific `post` locality or replication layout. The post design is undecided; this suite tests
  the primitives (row homing, self-reference, unique checks) and one scenario is added when the
  decision is made.
- Real network partitions (`tc`, `iptables`), cloud networking, multi-cluster deployments,
  backup/restore, CDC/changefeeds, upgrades and decommissioning.

## Current state

- `modules/media/deployment/compose.yaml` starts one `cockroachdb/cockroach:v25.3.2` node with
  `start-single-node`.
- `modules/common/cockroach-db/src/testFixtures/java/com/example/cockroach_db/CockroachIntegrationTest.java`
  supplies a shared single-node container to ordinary tests.
- Both stay unchanged. Multi-region infrastructure must never become a dependency of the fast
  suites.

## Documented behaviour this suite relies on

These facts are why the suite has its shape; a change in any of them is a real finding.

| Fact | Consequence for the suite |
| --- | --- |
| A survival goal is set **per database**, and all tables in that database share it | Region survival and zone survival cannot be mixed in one database. Different failure tolerances need different databases (and then no cross-database FK by default), or per-table replica pinning inside one region-survival database |
| `SURVIVE REGION FAILURE` on a three-region database raises each range from 3 to 5 replicas, distributed `2+2+1` | Any single region loss leaves at least 3 of 5 voters. The suite asserts that invariant per range, not a fixed node count per region |
| Region survival requires at least three database regions | The fixture runs three regions; two would not certify the goal |
| Zone survival is the default: the database stays available if a zone fails, but may not if several zones in one region fail | Certification needs three nodes in three distinct `zone=` localities inside the pinned region |
| A `REGIONAL BY ROW` unique index that excludes the region column is "implicitly partitioned": CockroachDB adds uniqueness checks that enforce global uniqueness; including `crdb_region` makes uniqueness per region | Both forms are measured. This decides whether `GLOBAL` locality is required for email/handle, or only faster |
| `GLOBAL` tables keep up-to-date reads in every region and pay for writes across regions; they survive zone or region failure according to the database goal | The certificate asserts replicas in all regions and cross-region duplicate rejection, never latency |
| `ALTER DATABASE ... PLACEMENT RESTRICTED` constrains regional-table replicas to their home region but is available only for the `ZONE` survival goal; `GLOBAL` tables are unaffected | This is the non-preview way to keep a session table in one region |
| Super regions (preview, `enable_super_regions`) keep all replicas of a regional table inside the super region and are the documented domiciling route for region-survival databases | A capability probe, because the route is conditional on the image and on the design |
| Secondary regions are **not compatible** with databases containing `REGIONAL BY ROW` tables | Read-latency failover cannot be assumed for the social database; recorded in the results, probed only on an RBR-free database |
| Cross-database foreign keys are disabled by default (`sql.cross_db_fks.enabled`) | Splitting the schema across two databases costs the FK unless the cluster setting is enabled; probed |

## Fixture

### Topology

Six containers on one Testcontainers `Network`, random mapped host ports (never the fixed
development ports 26257/8080), all running exactly `cockroachdb/cockroach:v25.3.2`.

| Nodes | Locality | Outage role |
| --- | --- | --- |
| `crdb-a1`, `crdb-a2`, `crdb-a3` | `region=region-a,zone=a1` / `a2` / `a3` | Primary region; three zones make zone failure real; holds the region-pinned table |
| `crdb-b1`, `crdb-b2` | `region=region-b,zone=b1` / `b2` | The region stopped during the region-failure scenario |
| `crdb-c1` | `region=region-c,zone=c1` | Surviving second region |

### Node flags

Every node uses `start` (not `start-single-node`), with the same keys and tier order:

```
start --insecure
  --listen-addr=0.0.0.0:26257
  --http-addr=0.0.0.0:8080
  --advertise-addr=<node>:26257
  --locality=region=<region>,zone=<zone>
  --join=crdb-a1:26257
  --store=path=/cockroach/cockroach-data
  --cache=128MiB --max-sql-memory=256MiB
  --max-offset=250ms
```

CockroachDB resolves every `--join` host at startup and exits on an unresolvable name. Containers
start one by one, so only the first alias exists at that moment; every node joins `crdb-a1` and the
rest are discovered from the cluster.

`--max-offset=250ms` is Cockroach Labs' recommendation for `GLOBAL` tables. `--max-sql-memory` must
be well above 32 MiB: the table-locality schema change runs a backfill through a BulkAdder that
requests 32 MiB, and a 64 MiB SQL budget made every locality change retry forever with
"not enough memory available to create a BulkAdder". The chosen caps keep six nodes inside roughly
3 GiB; Docker needs at least 4 GiB. The store is on disk inside the container, so a restart keeps
the data; no external volume and no fixed host path.

Initialize once with `cockroach init --insecure --host=crdb-a1:26257` (tolerate "already been
initialized"). Readiness means `SELECT 1` over JDBC on **every** node **and** `SHOW REGIONS FROM
CLUSTER` reporting all three regions. A listening socket is never a readiness condition.

### Failure injection

- `SIGKILL` through the Docker API, never `stop()`: Testcontainers' graceful stop drains and
  transfers leases, which hides the failure under test.
- Restart the **same** container with `docker start` (not a re-create), so the data directory and
  the network identity survive. Never `remove()`.
- Docker assigns a **new random host port every time a container is started again**, and
  Testcontainers keeps the inspect response of the first start. The fixture therefore re-reads the
  SQL port binding from Docker after every restart; using a cached port makes a healthy restarted
  node look unreachable.
- Kill a whole region by killing all of its nodes; kill a zone by killing one node.
- Cleanup always stops every container and the network, including after failed setup, and dumps
  diagnostics first.

## Databases and table shapes

Two evidence databases, because one database cannot have two survival goals, plus two probe
databases for the capability questions (scenario 8).

```sql
CREATE DATABASE verify_region;
ALTER DATABASE verify_region SET PRIMARY REGION 'region-a';
ALTER DATABASE verify_region ADD REGION 'region-b';
ALTER DATABASE verify_region ADD REGION 'region-c';
ALTER DATABASE verify_region SURVIVE REGION FAILURE;   -- 5 voters per range, 2+2+1
-- No secondary region: the feature is unsupported together with REGIONAL BY ROW.

CREATE TABLE global_account (                          -- the email/handle shape
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  email varchar(320) NOT NULL UNIQUE,
  handle varchar(40)  NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
) LOCALITY GLOBAL;

CREATE TABLE row_post (                                -- the post shape (mechanism only)
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  author_id uuid NOT NULL REFERENCES global_account (id),
  reply_to_id uuid REFERENCES row_post (id),
  body varchar(500),
  unique_probe varchar(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE row_post SET LOCALITY REGIONAL BY ROW;
-- Implicitly partitioned: global uniqueness through CockroachDB uniqueness checks.
CREATE UNIQUE INDEX row_post_unique_probe ON row_post (unique_probe);
-- Explicitly adding crdb_region to the index is rejected on v25.3 (see the finding below), so
-- this is the only unique-index form available on a REGIONAL BY ROW table.
```

**Finding (v25.3.2):** `CREATE UNIQUE INDEX ... ON row_post (crdb_region, body)` fails with
`0A000: hash sharded indexes cannot include implicit partitioning columns from "PARTITION ALL BY"
or "LOCALITY REGIONAL BY ROW"`. The "include the region column to get per-region uniqueness" form
from the general documentation is not reachable on this image, so every unique index on a
`REGIONAL BY ROW` table is globally enforced. The suite asserts the error instead of assuming the
per-region variant exists.

```sql
CREATE DATABASE verify_zone;
ALTER DATABASE verify_zone SET PRIMARY REGION 'region-a';
ALTER DATABASE verify_zone ADD REGION 'region-b';
ALTER DATABASE verify_zone ADD REGION 'region-c';
ALTER DATABASE verify_zone SURVIVE ZONE FAILURE;       -- the default, stated on purpose

CREATE TABLE zone_session (                            -- the refresh-session shape
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,                               -- no FK: cross-database FKs are off by default
  token_hash varchar(64) NOT NULL UNIQUE,
  expires_at timestamptz NOT NULL
) LOCALITY REGIONAL BY TABLE IN 'region-a';
```

Pinning `verify_zone` to one region is a capability decision, so the fixture tries the documented
route first and records which one worked:

1. `SET enable_multiregion_placement_policy = 'on';` then
   `ALTER DATABASE verify_zone PLACEMENT RESTRICTED;` (zone survival only; removes the non-voting
   replicas outside the home region).
2. If that is rejected on the pinned image, fall back to a table zone config:
   `ALTER TABLE zone_session CONFIGURE ZONE USING num_replicas = 3, num_voters = 3,
   constraints = '{"+region=region-a": 3}', voter_constraints = '{"+region=region-a": 3}',
   lease_preferences = '[[+region=region-a]]'`.

Either way the certificate asserts the observable property (three voters, all replicas in
`region-a`), not the DDL. The chosen route is printed as
`[verification] session_table_pinning=<route>`.

```sql
CREATE DATABASE verify_probe;        -- secondary-region and cross-database-FK probes
-- 3 regions, SURVIVE REGION FAILURE, one REGIONAL BY TABLE table in region-a,
-- SET SECONDARY REGION 'region-c'

CREATE DATABASE verify_probe_super;  -- super-region probe (zone survival, no secondary region)
-- 3 regions, SURVIVE ZONE FAILURE, one REGIONAL BY TABLE table in region-a,
-- SET enable_super_regions = 'on'; ADD SUPER REGION 'sr-a' VALUES 'region-a'
```

## Verification scenarios

Run in order. The outage scenarios change cluster-wide availability, so the suite is sequential.

### 1. Cluster and database declarations

1. `SELECT version()` contains `v25.3.2` (the tag is pinned, but a moved tag must surface).
2. `SHOW REGIONS FROM CLUSTER` lists the three regions and the six zone names.
3. `SHOW DATABASES` for `verify_region`: `primary_region = region-a`, `survival_goal = region`,
   `regions` contains all three.
4. `SHOW DATABASES` for `verify_zone`: `survival_goal = zone`.
5. `SHOW ZONE CONFIGURATION FOR DATABASE verify_region` reports `num_replicas = 5`.
6. Voter counts and placement are always taken from `SHOW RANGES ... WITH DETAILS`, never inferred
   from zone-config text (the config does not show every derived field).

### 2. Global (email/handle) shape

1. Insert `global_account` through `crdb-a1`; read the row through `crdb-a1`, `crdb-a2`,
   `crdb-b1` and `crdb-c1`.
2. Insert a duplicate `email` through `crdb-c1` → `23505` (`SQLErrorCodes.UNIQUE_VIOLATION`);
   repeat with a duplicate `handle` → `23505`.
3. `SHOW RANGES FROM TABLE verify_region.global_account WITH DETAILS`: every range has replicas in
   all three regions and no learners. Replica *counts* are not pinned for `GLOBAL`, because the
   layout is an implementation detail; the all-region property is the contract.

### 3. Regional-by-row (post) shape and the locality mix

1. Insert an author in `crdb-a1`, then a post through `crdb-b1`; `SELECT crdb_region` reports
   `region-b` (the gateway node's region).
2. Read the post through `crdb-a2` and `crdb-c1`; insert a reply through `crdb-c1` pointing at it;
   its `crdb_region` is `region-c`.
3. Orphan `author_id` and orphan `reply_to_id` inserts through `crdb-a2` → `23503`
   (`SQLErrorCodes.FOREIGN_KEY_VIOLATION`). This is the regional-child → global-parent FK, which
   the certificate treats as a supported combination; if the image rejects the DDL, the setup fails
   loudly with the server's message, which is itself the finding.
4. Duplicate `unique_probe` inserted from a different region → `23505`. This pins the "implicitly
   partitioned unique index is globally unique" behaviour.
5. Creating a unique index that lists `crdb_region` fails with `0A000` (hash-sharded index
   limitation), so the per-region uniqueness variant is not available on this image. The suite
   records the SQLSTATE and the message
   (`[verification] rbr_explicit_region_unique_index=...`).
6. Range topology of `row_post` after the inserts: 5 voters, no non-voters, no learners, voter
   distribution `{1,2,2}` across regions, and for **every** region at least 3 voters remain outside
   it. The last invariant is the actual region-survival guarantee; the `{1,2,2}` multiset documents
   the documented placement.

### 4. Zone failure without region loss (the pinned session table)

1. `verify_zone.zone_session` ranges: 3 voters, 0 non-voters, 0 learners, every replica locality in
   `region-a`.
2. Write a session through `crdb-a1`.
3. `SIGKILL` `crdb-a3` (one zone). Reads and writes through `crdb-a1`/`crdb-a2` succeed within a
   bounded window (2 of 3 voters remain).
4. `SIGKILL` `crdb-a2` (a second zone in the same region). The table must now be **unavailable**:
   repeated attempts through the surviving `crdb-a1`, each bounded by
   `SET statement_timeout = '5s'`, must all fail for a 30 s window. A success is a test failure.
   This is the documented zone-versus-region trade-off.
5. Restart `crdb-a2` and `crdb-a3` with `docker start`; poll until 3 voters are back in `region-a`
   and the previously written session is readable.

### 5. Region failure (two nodes), then recovery

1. `SIGKILL` `crdb-b1` and `crdb-b2`.
2. Through `crdb-a1`, insert a `row_post` with an explicit `crdb_region = 'region-b'`. Writing a
   row whose home region is the dead region must succeed (5 voters, 5 - 2 = 3 still alive) within a
   bounded retry window. This is the strongest region-survival assertion.
3. Insert and read ordinary `row_post` rows through `crdb-a1` and `crdb-c1`, and read the
   pre-outage rows. Insert a `global_account` row; read it through `crdb-c1`.
4. Characterisation probe: insert a `row_post` with a fresh `unique_probe` and a fresh `email` in
   `global_account` while `region-b` is unreachable. Each attempt is bounded. The suite records the
   outcome (`[verification] rbr_unique_insert_during_region_b_outage=...`) **and** asserts the
   durability invariant: after the cluster recovers, the row exists exactly when the insert
   reported success and no duplicate exists otherwise. Pin the recorded outcome as a hard assertion
   on the next deliberate update of this suite.
5. Every `row_post` range's leaseholder locality must be `region-a` or `region-c` (a live region).
   Do not assert a specific region: lease placement follows the workload.
6. Restart `crdb-b1` and `crdb-b2`; poll until `row_post` is back to 5 voters with the `{1,2,2}`
   distribution and no learners; read the region-b-homed row through a restarted node.

### 6. Whole region loss (the primary), then recovery

1. `SIGKILL` `crdb-a1`, `crdb-a2` and `crdb-a3`. Region-b is healthy again after scenario 5.
2. `verify_zone.zone_session` must be unavailable: repeated attempts through `crdb-b1`, each bounded
   by `statement_timeout`, all fail for a 30 s window. This is the designed consequence of pinning
   the table to `region-a`, not a defect.
3. Region-surviving data must still work: insert a `row_post` with explicit
   `crdb_region = 'region-a'` through `crdb-b1` (rows homed in the dead region stay writable),
   read it through `crdb-c1`, and read/write `global_account` through `crdb-c1`.
4. Restart `crdb-a1`, `crdb-a2`, `crdb-a3`; poll until `zone_session` is back to 3 voters in
   `region-a`, `row_post` is back to 5 voters with `{1,2,2}`, and every row written during the
   outage is readable and intact.
5. A duplicate email must still be rejected after recovery (uniqueness survived the failover).

### 7. Recovery sweep

1. No range has learners; `row_post` still satisfies the per-region quorum invariant.
2. `zone_session` still has exactly 3 replicas, all in `region-a`.
3. No schema-change job is in a failed state.

### 8. Capability probes (report, then decide)

These answer how the pinning and splitting decisions can be implemented on this image. They use
`verify_probe` and `verify_probe_super` only, never the main databases.

1. **Secondary region**: `verify_probe` (3 regions, region survival, one `REGIONAL BY TABLE` table,
   no RBR) gets `SET SECONDARY REGION 'region-c'`; assert it appears as `secondary_region` in
   `SHOW DATABASES`. Record the documented incompatibility with `REGIONAL BY ROW` databases; do not
   rely on it for the social database. (Measured: accepted.)
2. **Super region**: `SET enable_super_regions = 'on'`, then
   `ALTER DATABASE verify_probe_super ADD SUPER REGION 'sr-a' VALUES 'region-a'`. If the image
   accepts it, poll until the regional table's replicas are contained in `region-a`; if it rejects
   it, print `[verification] super_region=unsupported: <message>` and continue. A probe reports, the
   main scenarios assert. (Measured: supported, containment verified.)
3. **Cross-database foreign key**: with `sql.cross_db_fks.enabled = false`, creating a table in
   `verify_probe` that references `verify_region.global_account` must fail; after
   `SET CLUSTER SETTING sql.cross_db_fks.enabled = true` the same DDL must succeed, then the probe
   table is dropped. This records the price of splitting databases for different survival goals.
   (Measured: rejected with `42830`, then accepted.)
4. **Placement policy guard**: print whether `enable_multiregion_placement_policy` was required for
   `PLACEMENT RESTRICTED` (already observed during setup). (Measured: required.)

## Polling, negative assertions and diagnostics

- Every wait is bounded polling on an observable: a JDBC probe, `SHOW RANGES`, or a topology
  invariant. No fixed sleeps, no "wait 30 seconds then assert".
- Suggested budgets: startup 180 s, initial rebalance 180 s, quiescence 60 s, availability after a
  kill 60 s, expected unavailability window 30 s. They are constants at the top of the test class.
- A negative assertion needs two independent proofs: the operation must keep failing for the whole
  window (at least three attempts, each bounded by `statement_timeout`), and the topology must
  explain why (voters in the killed region only). A timeout on a slow machine must not be able to
  turn into a pass for the wrong reason.
- A leaseholder keeps serving lease-based reads for one lease duration after its quorum is gone.
  The negative assertion therefore waits for the table to start failing (settle window) and only
  then requires sustained failures; asserting immediately would fail a correctly behaving cluster.
- Probes use fresh `DriverManager` connections (`sslmode=disable`, connect timeout), so a pool can
  never hide a failed route or a stale connection.
- Never assert range IDs, node IDs, or a specific leaseholder. Assert counts, localities, the
  `{1,2,2}` distribution, and the per-region quorum invariant.
- On failure the fixture dumps `SHOW DATABASES`, `SHOW REGIONS FROM CLUSTER`,
  `SHOW RANGES FROM DATABASE ... WITH DETAILS` for both databases, `SHOW ZONE CONFIGURATIONS`,
  `SHOW JOBS`, and the tail of all six container logs.

## Recorded characterizations and open decisions

The suite prints results that the schema design still needs. They are recorded here after each
deliberate run; a change is a signal, not noise.

Measured with three consecutive green runs on 2026-12-12 against
`cockroachdb/cockroach:v25.3.2` (`3m 12s`, `3m 53s`, `3m 27s`; six nodes, all eight scenarios):

| Probe | Measured value | Why it matters |
| --- | --- | --- |
| `session_table_pinning` | `placement-restricted`; the `enable_multiregion_placement_policy` session setting is required | Which mechanism works on the pinned image |
| `rbr_unique_insert_during_region_b_outage` | succeeded | A globally-unique insert on a REGIONAL BY ROW table stays possible while one region is unreachable |
| `rbr_explicit_region_unique_index` | rejected `0A000` (`hash sharded indexes cannot include implicit partitioning columns ...`) | There is no per-region unique index on this image; every unique index on an RBR table is globally enforced |
| `super_region` | supported; replicas contained in the super region | Domiciling and single-region pinning can use the documented route |
| `secondary_region` | accepted on an RBR-free database (unsupported together with RBR) | Read-latency failover is not available to the social database |
| `cross_db_fk` | rejected `42830` by default; accepted after `sql.cross_db_fks.enabled = true` | Cost of splitting databases by survival goal |
| `expected_unavailability` (zone and region) | both failed with `57014` after the settle window | The region-pinned table is deliberately unavailable when its region is lost |

Open decisions this suite does **not** make:

1. The `post` locality and replication layout.
2. Whether the schema stays in one region-survival database (with pinned tables) or splits into two
   databases with different survival goals.
3. Whether email/handle uniqueness uses `GLOBAL` tables or RBR unique indexes.
4. How the refresh-session table is pinned and what the product does when its region is down
   (forced re-login, retry, or a degraded mode).

## Reliability and acceptance criteria

- Scenario order is fixed; the outage steps intentionally change availability for the whole cluster.
- The verification cluster stays separate from the static single-node fixture.
- Timeouts are finite and phase-specific; diagnostics are actionable.
- The suite is runnable repeatedly, especially the outage/recovery scenarios, and trusted only after
  three consecutive green runs.

The work is complete when:

1. `./gradlew test` remains on the existing fast single-node path, and `check` does not run the
   verification suite.
2. `./gradlew :cockroach-db:serviceVerificationTest` creates and removes the six-node cluster
   without the development Compose stack.
3. The suite demonstrates: 5 voters per range with the `{1,2,2}` distribution and the per-region
   quorum invariant; availability and recovery after a two-node region failure; availability of a
   single-region table after a zone failure and its expected unavailability after a second zone in
   the same region fails; replica containment to one region; global uniqueness across regions for
   both `GLOBAL` and RBR unique indexes; FK behaviour across the locality mix; region survival for
   rows homed in the dead region; and the pinned server version.
4. Capability probes record the availability of super regions, secondary regions,
   placement-restricted mode and cross-database FKs on the pinned image.
5. No run depends on fixed ports, stable IDs, arbitrary sleeps, or external persistent volumes.
6. The recorded characterizations above are filled in and the open decisions are updated when the
   schema design lands.

## Implementation

Files (all under `modules/common/cockroach-db`):

- `src/serviceVerificationTest/java/com/example/cockroach_db/CockroachVerificationCluster.java`:
  network, six nodes, init, readiness, JDBC helpers, `kill`/`restart`, diagnostics, cleanup.
- `src/serviceVerificationTest/java/com/example/cockroach_db/ClusterTopologyAssertions.java`:
  parses `SHOW RANGES ... WITH DETAILS` and asserts voter counts, locality coverage, containment and
  the per-region quorum invariant.
- `src/serviceVerificationTest/java/com/example/cockroach_db/CockroachMultiRegionVerificationTest.java`:
  the ordered scenarios above.

Run:

```bash
cd java
./gradlew :cockroach-db:serviceVerificationTest
```

The suite is registered by `build.gradle.kts` and deliberately not attached to `check`. It needs a
Docker daemon with at least 4 GiB available and takes roughly four minutes. The task is marked
always-out-of-date on purpose: asking for the certificate must actually run it, so a cached green
result can never hide a changed image or a flaky outage scenario.

## References

- [Multi-region overview](https://docs.cockroachlabs.com/docs/v25.3/multiregion-overview)
- [Multi-region survival goals](https://docs.cockroachlabs.com/docs/v25.3/multiregion-survival-goals)
- [Table localities](https://docs.cockroachlabs.com/docs/v25.3/table-localities)
- [Global tables](https://docs.cockroachlabs.com/docs/v25.3/global-tables)
- [Data domiciling (super regions, placement restricted)](https://docs.cockroachlabs.com/docs/v25.3/data-domiciling)
- [SHOW RANGES](https://docs.cockroachlabs.com/docs/v25.3/show-ranges)
- [SHOW DATABASES](https://docs.cockroachlabs.com/docs/v25.3/show-databases)
- [SHOW ZONE CONFIGURATIONS](https://docs.cockroachlabs.com/docs/v25.3/show-zone-configurations)
- [ALTER DATABASE (regions, survival goal, placement)](https://docs.cockroachlabs.com/docs/v25.3/alter-database)
- [Foreign keys (cross-database setting)](https://docs.cockroachlabs.com/docs/v25.3/foreign-key)







