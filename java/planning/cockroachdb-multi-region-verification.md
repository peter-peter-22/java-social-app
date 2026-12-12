# CockroachDB multi-region service verification

## Purpose

Add a reproducible black-box test of synchronous replication, locality-aware replica placement, availability after losing one region, and recovery when that region returns. This is an infrastructure compatibility test for the real pinned CockroachDB image, not an application unit test. Run it on image changes and on demand, outside normal `test` and `check` tasks.

## Current state

- `/home/peter/projects/java-social-app/java/modules/media/deployment/compose.yaml` starts one `cockroachdb/cockroach:v25.3.2` node with `start-single-node`.
- `/home/peter/projects/java-social-app/java/modules/common/cockroach-db/src/testFixtures/java/com/example/cockroach_db/CockroachIntegrationTest.java` supplies a shared single-node container to ordinary tests.
- Keep both unchanged; multi-region infrastructure must not become a dependency of fast tests.

## Test suite and files

Register a `serviceVerificationTest` JVM test suite in `/home/peter/projects/java-social-app/java/modules/common/cockroach-db/build.gradle.kts`, following the existing `JvmTestSuite` pattern. Do not attach it to `check`.

Add:

- `/home/peter/projects/java-social-app/java/modules/common/cockroach-db/src/serviceVerificationTest/java/com/example/cockroach_db/CockroachMultiRegionVerificationTest.java`
- `/home/peter/projects/java-social-app/java/modules/common/cockroach-db/src/serviceVerificationTest/java/com/example/cockroach_db/CockroachVerificationCluster.java`

Use the existing JUnit 5, AssertJ, Testcontainers, PostgreSQL JDBC driver, and Java JDBC APIs. A Spring context is unnecessary. Run with:

```bash
cd /home/peter/projects/java-social-app/java
./gradlew :cockroach-db:serviceVerificationTest
```

## Cluster fixture

Start five `GenericContainer` instances running exactly `cockroachdb/cockroach:v25.3.2` on one Testcontainers `Network`. Use random mapped host ports, never the fixed development ports.

| Nodes | Region | Outage role |
| --- | --- | --- |
| `crdb-a1`, `crdb-a2` | `region-a` | Surviving primary region |
| `crdb-b1`, `crdb-b2` | `region-b` | Stopped during outage |
| `crdb-c1` | `region-c` | Surviving third region |

Start every node using `start --insecure`, not `start-single-node`, with:

- `--locality=region=<region>`;
- `--advertise-addr` containing its network alias;
- a `--join` list containing the cluster's network aliases;
- the normal container data directory.

Initialize once with `cockroach init --insecure --host=crdb-a1:26257`. Poll `SELECT 1` over JDBC until every required endpoint is usable; a listening socket alone is insufficient. Always close nodes and the network, including after failed setup, and retain container logs for diagnostics.

## Database setup

```sql
CREATE DATABASE service_verification;
ALTER DATABASE service_verification SET PRIMARY REGION 'region-a';
ALTER DATABASE service_verification ADD REGION 'region-b';
ALTER DATABASE service_verification ADD REGION 'region-c';
ALTER DATABASE service_verification SURVIVE REGION FAILURE;
```

Create a small table with a primary key and text payload. Use unique identifiers for each probe.

`SURVIVE REGION FAILURE` is essential: CockroachDB v25.3 increases a three-region database from three to five replicas, distributed `2+2+1`. A three-node fixture would not verify this behavior.

## Verification scenarios

### 1. Region and replica topology

1. Assert `SHOW REGIONS FROM CLUSTER` contains all three localities.
2. Assert the database has primary region `region-a` and all three database regions.
3. Poll `SHOW RANGES FROM TABLE ... WITH DETAILS` after schema changes and rebalancing until every table range has five voting replicas spanning all three regions and no learners.
4. Check all returned ranges, not only the first.

Do not assert specific range IDs, node IDs, or leaseholders; these can legitimately change.

### 2. Cross-node consistency

1. Insert through a fresh JDBC connection to `crdb-a1` and read the complete row through `crdb-c1`.
2. Insert another row through `crdb-c1` and read it through `crdb-a2`.

The reads demonstrate one logically consistent cluster. The `SHOW RANGES` assertions separately prove physical replica placement.

### 3. Loss of one region

1. Wait for the topology assertions to pass.
2. Stop both `region-b` containers, leaving three of five voters in `region-a` and `region-c`.
3. Through `crdb-a1`, read rows committed before the outage.
4. Insert a new row and read it through `crdb-c1`.
5. Use fresh JDBC connections so pooling cannot hide failed routes or stale connections.

This tests quorum behavior with Docker locality labels, not real geographic latency, cloud networking, or a physical datacenter partition.

### 4. Recovery

1. Restart both stopped nodes with their existing container storage.
2. Wait for SQL readiness and cluster rejoin.
3. Poll `SHOW RANGES` until five voters across three regions are restored and learners disappear.
4. Read the row written during the outage through a restarted `region-b` node.

Use bounded polling with current topology and logs on timeout. Never use fixed sleeps as readiness conditions.

## Reliability and acceptance criteria

- Run scenarios sequentially; the outage intentionally changes cluster-wide availability.
- Keep verification containers separate from the static single-node fixture.
- Use finite, startup-appropriate timeouts and actionable diagnostics.
- Repeat the suite, especially outage/recovery, before treating it as stable.

The work is complete when:

1. `./gradlew test` remains on the existing fast single-node path.
2. The explicit verification command creates and removes the five-node cluster without the development Compose stack.
3. Tests demonstrate five replicas across three regions, cross-node reads/writes, availability after stopping a two-node region, and restored replication after recovery.
4. Runs do not depend on fixed ports, stable range IDs, arbitrary sleeps, or external persistent volumes.

## References

- [Multi-region overview](https://docs.cockroachlabs.com/docs/v25.3/multiregion-overview)
- [Multi-region survival goals](https://docs.cockroachlabs.com/docs/v25.3/multiregion-survival-goals)
- [SHOW RANGES](https://docs.cockroachlabs.com/docs/v25.3/show-ranges)

