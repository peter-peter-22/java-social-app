# Docker end-to-end test

The media service is tested end-to-end with docker compose. One command runs everything from the
Gradle root:

```bash
./gradlew :media-api:integrationTest
```

The task builds both worker jars and the dev image (`build.bash`: the JDK + libvips/ffmpeg worker
image), the test boots the compose stack with Testcontainers (local compose, the
same `compose.yaml` the development workflow uses), and drives the API through the `media-client`
module over HTTP only. The containers are reaped when the test JVM exits. The compose file publishes
fixed host ports, so stop the development stack first (`./run.bash down`); the test fails fast with
this message when the ports are taken.

## Development workflow

`build.bash` builds the images, `run.bash` starts the containers, then start the `media-api`
application (set `MINIO_RECONCILIATION_ENABLED=true` so it provisions the staging and media buckets)
or run the test suite above. The compose `db` service starts with `--locality=region=test`; the API bootstraps the shared `defaultdb` as a
one-region multi-region database before Liquibase (set `MEDIA_REGION=test`, the default). The stack is the
unchanged single-region default (one MinIO site, no replication bootstrap); multi-region deployments and the
media replication bootstrap are described in `AGENTS.md`. The `minio` container sets the server-global incomplete-upload
settings (`MINIO_API_STALE_UPLOADS_EXPIRY`, `MINIO_API_STALE_UPLOADS_CLEANUP_INTERVAL`) because the
pinned image drops `AbortIncompleteMultipartUpload` from bucket lifecycle rules.

## Transformation tests

`./test-transformations.bash` runs the image transformation output tests in the dev image (they
need the native libvips library).

## Async coverage

The async transformations are tested by the same end-to-end suite for both media kinds: the queue
runs in RabbitMQ, the API boots in-process on a real port, and each worker calls the completion
endpoint back through the host gateway (`host.docker.internal`), so the compose file must map the
API's port and add the `extra_hosts` entry. The video journeys register an MP4 transformation, upload
the checked-in fixture blocking and async, and assert the failure journey on a corrupt source.
