# Compose deployment for the joint post+upload end-to-end test

This directory will hold the joint stack definition: the services `social-api` needs plus the
media stack it is tested against. Planned, not built yet.

## Plan

- `compose.yaml` includes `../../media/deployment/compose.yaml` (single stack definition, no
  `container_name`, fixed host ports like the media stack) and adds the social extras (currently:
  none — the social API boots in-process in the test, like the media API does; the workers, DB,
  object storage, and RabbitMQ come from the media file).
- `run.bash` mirrors the media one: builds the `social-api` jar and starts this compose file for
  the development workflow. The end-to-end test (`PostUploadEndToEndTest` in `social-api`) boots
  the same file with Testcontainers, so the test and the dev stack cannot drift apart.
- `./gradlew :social-api:integrationTest` (from the Gradle root) is the one command that runs the
  joint test: it builds both worker jars and the media dev image, boots this compose file, and
  drives both APIs through `social-client` and `media-client` over HTTP only.

## Rules (mirror `../media/deployment/AGENTS.md`)

- The compose file must not set `container_name:` — Testcontainers rejects fixed names.
- Fixed host ports, so the test runs with the development stack stopped (`run.bash down`) and
  fails fast otherwise.
