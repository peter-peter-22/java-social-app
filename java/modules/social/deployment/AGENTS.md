# Compose deployment for the joint post+upload end-to-end test

This directory holds the joint stack definition: the included media stack plus the media API
container. The social API boots in-process in the end-to-end test.

## Stack and test

- `compose.yaml` includes `../../media/deployment/compose.yaml` and adds the `media-api` service.
  It has no `container_name` and publishes fixed host ports like the media stack. The media API
  container sets `MEDIA_REGION=test`, matching the single node's `--locality=region=test`; on
  startup it bootstraps the shared `defaultdb` as a one-region multi-region database before
  Liquibase, which the in-process social API also uses.
- `./gradlew :social-api:integrationTest` (from the Gradle root) builds both worker jars, the media
  API jar, and the media dev image, boots this compose file, and drives the media API plus the
  in-process social API through `social-client` and `media-client` over HTTP only.

## Rules (mirror `../media/deployment/AGENTS.md`)

- The compose file must not set `container_name:` — Testcontainers rejects fixed names.
- Fixed host ports, so the test runs with the development stack stopped and fails fast otherwise.
- The included media stack provides the opt-in `lgtm` service (`--profile observability`). The
  `media-api` container exports only when `OBSERVABILITY_ENABLED=true` (to
  `host.docker.internal:4318`); the in-process social API exports to `localhost:4318` by default.
  The tests' OTLP exporters are disabled by the Gradle test conventions. See
  `../media/deployment/AGENTS.md` and `../../../planning/observability.md`.
