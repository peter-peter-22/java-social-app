# MinIO site-replication service verification

## Purpose

Add a reproducible black-box test of replication between two independent MinIO deployments using the real pinned server image. This is an infrastructure compatibility test for image changes and on-demand runs, outside normal `test` and `check` tasks. Object lifecycle expiration is out of scope and intentionally deferred.

## Current state

- `/home/peter/projects/java-social-app/java/modules/media/deployment/compose.yaml` runs one `docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z` server.
- `/home/peter/projects/java-social-app/java/modules/media/object-storage/src/testFixtures/java/com/example/object_storage/MinioIntegrationTest.java` supplies one shared server to ordinary adapter tests.
- `/home/peter/projects/java-social-app/java/modules/media/object-storage/src/main/java/com/example/object_storage/regional/MinioConfig.java` maps application region names to client endpoints; those labels do not configure replication.
- Existing tests cover single-server object operations and tags, not cross-site behavior.

Keep the development Compose file and single-server fixture unchanged.

## Test suite and files

Register a `serviceVerificationTest` JVM test suite in `/home/peter/projects/java-social-app/java/modules/media/object-storage/build.gradle.kts`, following the existing `JvmTestSuite` pattern. Do not attach it to `check`.

Add:

- `/home/peter/projects/java-social-app/java/modules/media/object-storage/src/serviceVerificationTest/java/com/example/object_storage/MinioSiteReplicationVerificationTest.java`
- `/home/peter/projects/java-social-app/java/modules/media/object-storage/src/serviceVerificationTest/java/com/example/object_storage/MinioReplicationCluster.java`

Use existing JUnit 5, AssertJ, Testcontainers, and MinIO Java client dependencies. A Spring context is unnecessary. Run with:

```bash
cd /home/peter/projects/java-social-app/java
./gradlew :object-storage:serviceVerificationTest
```

## Two-site fixture

Start two fresh, independent instances of exactly `docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z` on one Testcontainers `Network`:

| Site | Network alias | Storage |
| --- | --- | --- |
| Site A | `minio-a` | Independent container data |
| Site B | `minio-b` | Independent container data |

Use normal single-node server commands, separate data directories, explicit test credentials, matching server versions, and matching identity-provider configuration. Both sites must initially be empty. Java clients connect through random mapped host ports; replication uses container-network aliases on port 9000.

Use a pinned compatible `minio/mc` release, never `latest`. A fixture helper can run one-shot `mc` containers on the same network with `MC_HOST_<alias>` environment variables, avoiding persistent alias state. The administrative flow is equivalent to:

```bash
mc alias set site-a http://minio-a:9000 <access-key> <secret-key>
mc alias set site-b http://minio-b:9000 <access-key> <secret-key>
mc admin replicate add site-a site-b
mc admin replicate info site-a
mc admin replicate status site-a
```

Wait for both S3 endpoints before configuring replication and initialize replication before creating application buckets. Treat unsuccessful `mc` exit codes as setup failures and include stdout, stderr, and server logs. Always stop both sites, administration containers, and the network after full or partial setup.

## Client and polling helpers

Create one `MinioClient` per site using its mapped endpoint. Use unique bucket and object names and interact only through S3/admin APIs, never by inspecting server data directories.

Site replication is asynchronous. Use bounded polling for every destination-side assertion. On timeout, include source state, destination state, `mc admin replicate status`, and logs. Do not assert immediate visibility or replace polling with sleeps. Replication status is a setup precondition and diagnostic, not a substitute for reading actual objects from the peer.

## Verification scenarios

### 1. Bucket creation and versioning

1. Create a bucket at site A.
2. Poll until it exists at site B.
3. Verify bucket versioning is enabled at both sites.

Site replication requires and enables versioning. Tests must therefore distinguish absence of the current object version from physical removal of all historical versions.

### 2. Replication from A to B

1. Upload a unique object to site A with known non-empty binary content, a content type, and tags.
2. Confirm the source write, then poll until the current version exists at site B.
3. Assert downloaded bytes, content type, and tags match the source.

### 3. Bidirectional replication from B to A

1. Upload a different object with different content and tags directly to site B.
2. Poll site A and assert its complete content and tags.

This detects accidental one-way bucket-replication setup and confirms that either peer accepts writes.

### 4. Metadata updates and deletes

1. Change an existing replicated object's tags at site A and poll until site B reports the new set.
2. Delete its current version at site A.
3. Poll until an unversioned stat/get at site B reports no such key.
4. Inspect versions where necessary to confirm expected versioned-delete behavior rather than claiming all versions were erased.

Do not enable purge-on-delete or noncurrent-version expiration to simplify this assertion; that would change the behavior under test.

### 5. Catch-up after an unavailable peer

1. Wait for earlier activity to converge and stop site B.
2. Upload a new object and update another object at site A.
3. Restart B and wait for S3 and replication health.
4. Poll until the outage-time object and update appear at B.
5. Write at B and verify it reaches A, proving bidirectional replication resumed.

Run scenarios sequentially because this test changes site availability. Diagnostics should distinguish startup failure, replication lag, and incorrect object state.

## Reliability and acceptance criteria

- Keep the two-site cluster separate from the static single-server fixture.
- Never use fixed host ports or require the development stack to be stopped.
- Use fresh sites; initialization requires all peers except at most one to be empty.
- Do not assert replication latency, internal version identifiers, or completion order.
- Pin the concrete `mc` image chosen during implementation and update it deliberately.
- Repeat the suite, especially outage/recovery, before treating it as stable.

The work is complete when:

1. `./gradlew test` remains on the existing fast single-server path.
2. The explicit verification command creates and removes the two-site environment without manual setup.
3. Tests demonstrate bucket/versioning replication, content and tags in both directions, metadata/delete convergence, and catch-up after restart.
4. All asynchronous checks use bounded polling with actionable diagnostics.
5. Production region configuration and development Compose topology are unchanged.
6. No expiration test or lifecycle acceleration is introduced.

## Additional considerations

The open-source minio object storage is no longer maintained. The `pgsty/silo` image is a maintained fork of the open-source `minio/minio` image with its own documentation.
Minor differences or missing pages on minio's side are possible.

## References

- [Site replication behavior](https://docs.min.io/aistor/administration/replication/site-replication/)
- [Initializing site replication](https://docs.min.io/aistor/administration/replication/site-replication/create-initial-site-replication/)
- [MinIO Testcontainers module](https://java.testcontainers.org/modules/minio/)
- [Silo pgsty replication documentation](https://silo.pgsty.com/operations/replication/multi-site-replication/)
