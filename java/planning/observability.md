# Observability plan (developer stack)

Status: implemented for developer use. Plans are a starting idea; binding conventions discovered
by this work are in the root `java/AGENTS.md`.

## Goal

Add one OpenTelemetry pipeline to the four Spring Boot deployables (`media-api`, `image-worker`,
`video-worker`, `social-api`) for development: traces, metrics, and logs exported over OTLP/HTTP to
a single Grafana LGTM container. No production stack, dashboards, or alerts in this step; those
stay in `production-preparations.md`.

## Stack decision

- **Grafana LGTM all-in-one** (`grafana/otel-lgtm:0.30.1`, opt-in compose profile `observability`):
  Grafana UI, Tempo, Loki, Prometheus, and an OpenTelemetry collector. Developer-only, ephemeral.
- **Prometheus**, not Mimir, for dev. Mimir is the production-scale replacement; it is not needed
  for one developer node.
- **`spring-boot-starter-opentelemetry`** in the shared `:observability` module (Boot 4.0.7 manages
  the OTel SDK and the OTLP exporters).
- **Datasource Micrometer 2.1.1** in `media-api` and `social-api` for JDBC spans and metrics (the
  Boot 4.0.x line; newer 2.3.x targets Boot 4.1 / Micrometer 1.17).
- **Logback + SLF4J** with `opentelemetry-logback-appender-1.0:2.21.0-alpha` (built against OTel
  API 1.55.0, the version Boot 4.0.7 manages). Boot 4.0 builds the `SdkLoggerProvider` but does not
  install the appender, so `ObservabilityAutoConfiguration` calls `OpenTelemetryAppender.install`.
- Manual spans use Micrometer's explicit `Observation` API; no `@Observed`/AOP. The learning
  project enabled `@Observed` without AspectJ, so its annotations were ignored.

## Shared module (`modules/common/observability`)

- `observability-defaults.yaml`: OTLP endpoints (base `${OTEL_EXPORTER_OTLP_ENDPOINT}`, default
  `http://localhost:4318`), 100% trace sampling (dev only), 10s metric step, `spring.application.group`
  (`service.namespace`), `deployment.environment.name`, and enabled RabbitMQ publisher/listener
  observations. Imported by every deployable through `spring.config.import`.
- `logback-spring.xml`: console + `OTEL` appender; MDC capture list:
  `user.id,upload.id,receipt.id,asset.id,media.kind,transformation.name,region,entrypoint,upload.purpose`.
- `MdcContext`: scoped MDC fields that restore the previous value on close (servlet/listener threads
  are reused).
- `ObservabilityAutoConfiguration`: installs the appender into Spring Boot's OpenTelemetry SDK; the
  deployables keep their narrow component scans.

## Instrumentation map

Automatic:

- HTTP server spans/metrics from Spring MVC in all four deployables.
- HTTP client spans/metrics from every production `RestClient.Builder.observationRegistry(...)`
  (`SocialApiConfiguration`, `SocialMediaConfiguration`, `MediaApiConfiguration`,
  `SocialOutcomeWebhook`, `CompletionClientFactory`).
- JDBC spans/metrics via `datasource-micrometer` in `media-api` and `social-api`.
- RabbitMQ publisher/consumer observation (`spring.rabbitmq.*.observation-enabled: true`), so the
  async upload trace continues from the API publish to the worker consume and the completion call.

Manual observations (Micrometer `Observation`):

| Service | Observation | Low-cardinality tags | High-cardinality tags |
| --- | --- | --- | --- |
| media-api | `media.upload.start` | `media.kind`, `async` | `upload.id`, `region` |
| media-api | `media.upload.finalize` | `media.kind` | `upload.id` |
| media-api | `media.cleanup.run` | `region` | — |
| workers | `media.transform` (`TransformObserver`) | `media.kind` | `upload.id`, `source.asset.id` |
| object-storage | `media.object_store.operation` (`ObservedObjectStore`) | `operation`, `bucket` | — |
| social-api | `social.upload.permission.issue` | `purpose` | `user.id` |
| social-api | `social.upload.confirm.prepare` / `social.upload.confirm` | — | `user.id`, ids in logs |
| social-api | `social.upload.cleanup.run` | — | — |
| social-api | `social.media.webhook.apply` | `outcome` | `upload.id` |

Custom counters (bounded tags only; ids never become metric tags):

- media-api: `media.upload.started{media.kind,async}`, `media.upload.finalized{media.kind}`,
  `media.upload.failed{media.kind,reason}`, `media.cleanup.assets{action}`.
- workers: `media.transform.started{media.kind}`, `media.transform.completed{media.kind}`,
  `media.transform.failed{media.kind,reason}` (reason: busy/invalid/processing).
- social-api: `social.upload.permission.issued{purpose}`,
  `social.upload.permission.rejected{purpose,reason}`,
  `social.upload.receipt.confirmed{purpose}`, `social.upload.cleanup.receipts{action}`.
- object store observations also emit `media.object_store.operation` timers.

Logs: existing `@Slf4j` parameterized messages are kept; the new lifecycle lines carry the ids in
the observation map. Authenticated social requests set `user.id` (JWT subject) in an MDC filter
(`AuthenticatedUserMdcFilter`) and on the current span. Never log permission/download tokens, admin
keys, webhook secrets/signatures, refresh tokens, or the download query string.

## Developer usage

- IDE: start the LGTM container (from `modules/media/deployment`) with
  `docker compose --profile observability up`; applications export to `localhost:4318` by default.
  Grafana: `http://localhost:3000`.
- Compose: `OBSERVABILITY_ENABLED=true ./run.bash --profile observability up` (workers and
  media-api export to `host.docker.internal:4318`). Without `OBSERVABILITY_ENABLED=true` the compose
  services keep their exporters off, so the Testcontainers integration tests stay quiet.
- Verify in Grafana: traces (Tempo), logs with trace/span ids and MDC fields (Loki), metrics with
  bounded labels (Prometheus/Explore). Check that private-read query parameters and tokens never
  appear in spans or logs.

## Out of scope

- Production stack: separate Grafana/Tempo/Loki/Prometheus or Mimir, object storage, TLS/auth,
  retention, backups, alerting. See `production-preparations.md`.
- Infrastructure telemetry for RabbitMQ, MinIO replication, and CockroachDB: the dev management
  UIs remain the way to inspect them; production alerts remain in `production-preparations.md`.
- Dashboards, alert rules, k6 load tests, browser tracing.

