# CockroachDB multi-region service verification

Black-box certificate suite for the pinned CockroachDB image (`cockroachdb/cockroach:v25.3.2`). It is
an infrastructure compatibility test, not an application test: it never uses the real social schema.

Run it on image changes and on demand:

```bash
cd java
./gradlew :cockroach-db:serviceVerificationTest
```

It needs a Docker daemon with about 4 GiB of headroom and takes two to four minutes. The task is
deliberately **not** attached to `check` and is always out of date: asking for the certificate must
actually run it.

## What it certifies

Six containers, three regions, six zones (`crdb-a1..a3` in `region-a` with three zones, `crdb-b1..b2`
in `region-b`, `crdb-c1` in `region-c`), eight ordered scenarios:

1. Cluster and database declarations: three regions, pinned server version, `SURVIVE REGION FAILURE`
   (five replicas) and `SURVIVE ZONE FAILURE` side by side in two different databases.
2. A `GLOBAL` account shape: replicas in every region, email and handle unique across regions.
3. A `REGIONAL BY ROW` post shape: row homing by gateway region, FK to a global parent, self-FK,
   implicit unique index enforced globally, five voters per range in a `2+2+1` distribution, and a
   quorum that survives any one region loss.
4. Zone failure: a region-pinned session table survives one zone, must be unavailable after a second
   zone in the same region, then recovers with its data.
5. Two-node region failure: rows homed in the dead region stay writable, global writes work,
   leaseholders stay in live regions, then recovery.
6. Whole primary-region loss: the pinned table is down as designed, region-surviving data keeps
   working, then everything recovers.
7. Recovery sweep: topology, learners, failed jobs, and durability of every probe row.
8. Capability probes for the mechanisms the schema design may choose: secondary region, super
   region, placement-restricted mode, cross-database foreign keys.

## Rules this source set must keep following

- Never attach the suite to `check`, and never make the fast tests depend on this fixture. The
  single-node `CockroachIntegrationTest` stays the fast path.
- Failures are injected with `SIGKILL` through the Docker API, never with `Testcontainers.stop()`:
  a graceful stop drains leases and hides the failure under test.
- Restart the *same* container with `docker start`; never re-create or remove it, or the data
  directory is lost.
- Docker assigns a **new random host port on every start**, and Testcontainers keeps the inspect
  response of the first start. Re-read the port binding after each restart.
- Every wait is a bounded poll on an observable. No fixed sleeps, no fixed ports, no assumptions
  about range ids, node ids or leaseholders.
- A "must be unavailable" assertion needs a settle window (a leaseholder serves lease-based reads
  until its lease expires) followed by sustained, `statement_timeout`-bounded failures. A single
  timeout is not evidence; a single success after the window is a failure.
- Every node needs `--max-sql-memory` well above 32 MiB (the chosen 256 MiB). The locality schema
  change backfills through a BulkAdder; a 64 MiB budget makes it retry forever.
- `--join` may only list an alias that already resolves: CockroachDB resolves the join list at
  startup and exits on an unknown name, while containers start sequentially.
- Probe output is part of the result. The suite prints `[verification] ...` lines; record changes in
  the class Javadoc when they happen.
- On failure the fixture dumps databases, regions, ranges, zone configurations, jobs and container
  logs. Keep that diagnostics path working.

## Measured on v25.3.2

Three consecutive green runs. These are the design inputs, and the reason several assertions look
the way they do:

| Question | Result |
| --- | --- |
| Can a single-region table be pinned? | `ALTER DATABASE ... PLACEMENT RESTRICTED` works (requires the `enable_multiregion_placement_policy` session setting); super regions also work |
| Is a unique index on an RBR table per-region? | Only when the region column is part of the constraint declared in `CREATE TABLE`: the media-registry suite certifies composite `(region, ...)` PK/unique/FK constraints are local (zero `EXPLAIN INSERT` uniqueness checks). Adding `crdb_region` to an index later with `ALTER TABLE` is rejected with `0A000`; a unique index without the region column is globally enforced |
| Can a globally unique insert run while a region is down? | Yes, it succeeded with region-b unreachable |
| Can the social database use a secondary region? | Not with `REGIONAL BY ROW` tables; only an RBR-free database accepts it |
| Are cross-database foreign keys available? | Rejected with `42830` by default; accepted after `sql.cross_db_fks.enabled = true` |
| What does a lost region do to the pinned table? | It becomes unavailable (`57014` after the settle window) - the intended trade-off |

## Out of scope

Latency, throughput, `EXPLAIN`/locality-optimised search, the real `social-*` migrations (a future
`social-registry` verification suite owns those), a specific post locality layout (still undecided),
real network partitions, cloud networking, backups/restores, CDC and upgrades.

The media-specific schema (composite region keys, the real media-registry migrations, Hibernate
validate and region-column CRUD) is certified by
`modules/media/media-registry/src/serviceVerificationTest/AGENTS.md`.

## Layout

- `java/com/example/cockroach_db/CockroachVerificationCluster.java` - fixture, startup contract,
  failure injection, JDBC helpers, diagnostics.
- `java/com/example/cockroach_db/ClusterTopologyAssertions.java` - `SHOW RANGES` parsing and the
  placement invariants.
- `java/com/example/cockroach_db/CockroachMultiRegionVerificationTest.java` - the ordered scenarios.
