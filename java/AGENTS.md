# Java social media application

This is a learning project about java spring boot, scalable architecture, large applications and social media related algorithms (e.g., ranking, fanout, uploads, notifications).

## Important locations
- Plans and descriptions: `/planning` contains a high level overview of the functions.
- Modules: `/modules` contains all Java code modules. `media` is the media service: it registers named transformations, accepts image uploads, transforms them through a worker, and serves the originals and named variants. See `modules/media/AGENTS.md`. `social` is the social service (the main application): users and posts that reference finalized media uploads. See `modules/social/AGENTS.md`.
- Templates: `/templates` modules templates. Copying a template is a quick way to create a new module.

## Conventions

Binding rules for the whole project. Each rule has one home: it is enforced in the build or the code where possible, and the other documents link here instead of restating it. When work defines a new convention, record it here before committing the change. Plans and handoff journals are history, not the home of a rule.

### One tool per task
- Outbound HTTP uses the Spring `RestClient`, shared by the whole app (no `RestTemplate`, Feign, or other HTTP clients, and no per-module copies of shared client setup).
- Outbound HTTP is tested with `MockRestServiceServer` only (no MockWebServer, no WireMock).
- One test stack: JUnit 5 + AssertJ + Mockito (the `java-test` bundle of the catalog, or the Spring Boot BOM in the Spring modules). `MockMvc` for MVC endpoints, `@SpringBootTest` for wiring, Testcontainers for real dependencies in integration tests.
- Queue names come only from `MediaQueue` in `media-contract`; there are no local copies of the constants.
- JSON is Jackson 3 (`tools.jackson`); the JSON shape of the media messages lives only in `media-json`.

### One version home
- `gradle/libs.versions.toml` is the single home of the dependency and plugin versions. Never inline a `version` in a module build file.
- Libraries the Spring Boot BOM manages are declared without a version; the catalog pins only what no BOM owns (see the catalog header).
- Plugin versions are pinned as buildSrc classpath dependencies from the catalog and applied by id in the convention plugins.
- The Mockito agent is the `mockito-core` of the same test classpath, so the agent and the core can never differ. Keep the whole Mockito family on one version.
- OpenAPI generation has one version home too (`libs.springdoc-openapi-starter-webmvc-ui`); the spec is an output of the build, not a hand file.

### Build logic in buildSrc
- Modules apply the buildSrc convention plugins (`java-library-conventions`, `spring-library-conventions`, `spring-project-conventions`) instead of copying build snippets between build files. Mechanics and commands: `guides/gradle/modules.md`.
- OpenAPI generation is a convention too (`openapi-conventions`): `generateOpenApiDocs` writes `build/generated/openapi/`, `verifyOpenApi` diffs it against the checked-in `openapi/*.yaml` contract.

### Service groups

- `modules/<group>/<module>` is the layout: `media`, `social`, `common` (re-usable only). The Gradle project is namespaced per group (`:social-contract`, not `:contract`) and the Java packages per group (`com.example.social.*`, not shared roots); deployables keep narrow component scans, never blanket-scan `com.example`.
- Dependency direction between groups is one-way: `social-*` may depend on `media-client` (plus `media-contract`/`media-json` for the wire types); `media-*` never depends on `social-*`. No service imports another service's server internals (`*-registry`, `*-api`, workers, object storage); cross-service calls go through the client SDK over HTTP. Enforced by the per-module `ArchitectureTest` classes.
- Social attachments are immutable display snapshots of one finalized media upload: the `uploadId`, original, every variant at confirmation time (with pinned transformation-version ids), asset versions, protocols, and metadata. Social validates the media admin manifest over `media-client` and stores the snapshot; post/user reads never query media. `displayFormat` (including `GIF`) is a social presentation hint, never a replacement for the asset delivery protocol.
- Each stateful group owns one `deployment/` stack definition used by both the dev workflow and that group's end-to-end test (Testcontainers local compose boots the same file). The joint post+upload test is owned by `social-api` and its stack includes the media services; see `modules/social/deployment/AGENTS.md`.

### Module boundaries
- The modules follow hexagonal architecture: domain (plain Java), adapter (port implementations and applications), shared infrastructure (`guides/gradle/modules.md`).
- A closed set of domain variants is a sealed interface with one record per variant, so the variant-specific data cannot be null and a `switch` over the type is exhaustive. The flat shape (a discriminator plus nullable columns or JSON properties) belongs to the adapters, which map between it and the variants. Examples: `TransformationSpec` (`media-contract`) and `Post` (`social-contract`).
- ArchUnit guards the media boundaries per module: `media-contract` cannot import Spring, JPA, Minio, or Jackson; `media-json` cannot import Spring, JPA, or Minio; `media-worker-core` cannot import Spring, JPA, Minio, or Jackson; the workers cannot depend on `media-registry` or `media-api`. See the per-module `ArchitectureTest` classes and `modules/media/AGENTS.md`.
- ArchUnit guards the social boundaries the same way: `social-contract` cannot import Spring, JPA, Minio, or Jackson and cannot depend on any server module (social or media); `social-client` cannot depend on `social-registry`, `social-api`, or any media server module; `media-*` cannot depend on `social-*`. See the per-module `ArchitectureTest` classes and `modules/social/AGENTS.md`.
- Auth/credential persistence vocabulary (password hashes, refresh sessions, verification tokens) stays inside the social server (`social-registry`/`social-api`) and never enters `social-contract` (which `social-client` consumes). The public `User`/`Post` vocabulary may live in the contract; secrets may not.


### Workers
- A media worker is a deployable, never a shared service: it selects one `WorkerMedia` constant (`media-contract`) and supplies one `MediaProcessing` adapter. The transform algorithm (`media-worker-core`) and the transport adapters (`media-worker-spring`) are shared, so the worker classes stay thin and cannot drift apart.
- The shared transport base classes are generic and carry no mapping annotation: the `@PostMapping` and the `@RabbitListener` live on the worker's concrete overrides, and the worker's beans declare concrete type arguments and distinct names, so two workers of one generic type cannot collide.
- The worker message shape is frozen wire vocabulary: a change is additive (a new field with a default, a new subtype), and the `media-json` shape tests plus `MediaQueueTest` are the lock. Existing queue names, routing keys, and dead-letter queues stay byte-identical; a new media kind adds names.
- A result asset's delivery protocol is derived from the resolved encoding (`AssetDeliveryProtocol.of`), never hard-coded by a use case.

### Upload identity and credentials
- The upload id (`UploadId`, a UUID) is the one identity of a media upload: generated at upload permission issuance (or at upload start in permission-less mode) and carried unchanged through the permission claims, the `UploadJobContext`, the upload row primary key, the manifest, the outcome webhook, upload responses, and the read/status/delete/admin paths and request DTOs. There is no upload key and no separate permission id; asset ids stay internal to the media service.
- Upload permission tokens are stateless Ed25519 signatures (`up3_`) with a versioned claims payload keyed by the upload id; the issuer holds the private key (the 32-byte seed) and every verifier holds the public keys with `kid` rotation. The regional Hazelcast use counter is keyed by the upload id.
- Download tokens bind the upload id and the file version only (`m2` canonical): the token format carries no upload key.
- Upload finalization never pre-reads the upload row: the upload-row primary-key insert is the one uniqueness check, and a competing insert returns the existing upload idempotently. `media-json`'s `UploadIdMixin` pins the upload id wire shape as one UUID string.
- No registry row exists before finalization. The finalize registers the kept assets and metadata `FINALIZING` in tx1, promotes the kept objects staging→media, then in tx2 inserts the upload row + variants and moves the assets to `READY`. The success webhook is a post-commit notification, never a publication gate. A failed promotion leaves the tx1 rows `FINALIZING` for `AssetCleanup`, which deletes media-bucket objects only; unregistered staging objects expire by the staging bucket lifecycle.

### Database regions
- One multi-region media database (`SURVIVE ZONE FAILURE`); each deployment has one `media.region` identity used for CockroachDB locality, the local object-storage site, the gateway assertion and asset placement. `media.database.primary-region` and `media.database.regions` configure the database bootstrap.
- The region bootstrap (`SET PRIMARY REGION`, `ADD REGION`, `SURVIVE ZONE FAILURE`, idempotent for repeated regional startups) runs before Liquibase, and startup asserts that `gateway_region()` equals `media.region`. The dev/test stack shares `defaultdb` between media and social and starts the node with `--locality=region=test`; production uses a dedicated media database.
- Schema: `named_transformations` and `transformation_versions` are `GLOBAL`; `stored_asset`, `image_metadata`, `video_metadata`, `upload` and `variant` are `LOCALITY REGIONAL BY ROW AS region` with the visible `region crdb_internal_region NOT NULL DEFAULT gateway_region()::crdb_internal_region` column and composite `(region, ...)` PK/unique/FK constraints declared in `CREATE TABLE`. The upload primary key `(id)` is the one global uniqueness check; the upload also carries a local `UNIQUE (region, id)` for the variant composite FK. The cleanup index is `(region, status, created_at)`.
- Asset identity is region-scoped: the key is `(region, assetId)` and ports take the region (or a placement that carries it). Upload lookup by id is the one global lookup; variant and metadata child queries and cleanup scans include the region. `AssetCleanup` operates on the deployment's `media.region`.

### Testing
- The compose-backed end-to-end test drives the stack only through the client module `media-client`. The legacy nginx edge (`modules/media/deployment/legacy-nginx/`, frozen, untested) is never driven. End-to-end tests never set up or assert through in-process ports or registry internals; the admin web API and the upload status endpoint exist so the tests stay black-box.
- The OpenAPI contract is a second lock: `media-api/openapi/*.yaml` and `social-api/openapi/*.yaml` (one file per audience: public, admin, internal) are generated from the code by `OpenApiGenerationTest` (no infrastructure) and `verifyOpenApi` fails on drift. The TypeScript client (`typescript/packages/media-rest`, orval from `media-public.yaml`) is generated; the Java clients (`media-client`, `social-client`) stay hand-written (same-language clients are not generated).
- The image transformation output is locked at the image processing seam (`ImageProcessorTest` in the `image-worker`'s `integrationTest` suite). It asserts structure — dimensions, encodings, sampled pixels — never byte-exact goldens (the libvips version drifts), and runs in the JDK + libvips dev image (`modules/media/deployment/test-transformations.bash`), not in the normal unit-test run. The video output is locked the same way by `VideoProcessorTest` (ffmpeg, `test-video-transformations.bash`). The compose-backed end-to-end test stays out of the normal run too.
- `modules/media/deployment/compose.yaml` is the single stack definition for both the development workflow and the end-to-end test (Testcontainers local compose boots the same file). It must not set `container_name`. It publishes fixed host ports, so the end-to-end test runs with the development stack stopped (`run.bash down`) and fails fast otherwise.
- `modules/common/cockroach-db/src/serviceVerificationTest` is the CockroachDB certificate suite (six containers, zone and region outages, two to four minutes). It never runs in `check`, never shares its cluster with the fast single-node fixture, and always re-runs when invoked. Rules and measured results: `modules/common/cockroach-db/src/serviceVerificationTest/AGENTS.md`.
- `modules/media/object-storage/src/serviceVerificationTest` is the MinIO bucket-replication certificate suite (two Silo sites plus pinned `pgsty/mc` admin containers, about 20 seconds). It never runs in `check`, never configures site replication, and always re-runs when invoked. Rules and measured results (versioning requirement, staging isolation, lifecycle/copy limits of the pinned image): `modules/media/object-storage/src/serviceVerificationTest/AGENTS.md`.
- `modules/media/media-registry/src/serviceVerificationTest` is the media-registry multi-region certificate suite (a three-region cluster plus a single-node one-region cluster, real Liquibase migrations, Hibernate validate and region-column CRUD, about one minute). It never runs in `check`, never shares its clusters with the fast `CockroachIntegrationTest` fixture, and always re-runs when invoked. Rules and measured results (region-column choice, composite constraint locality, `EXPLAIN INSERT` checks): `modules/media/media-registry/src/serviceVerificationTest/AGENTS.md`.

### Object storage
- The object store has two placements per site: the regional staging bucket holds temporary upload and worker objects (unversioned, expire-all lifecycle, never replicated) and the media bucket holds the permanent objects of finalized assets (versioned). Asset rows record the media placement; staging objects are never registered.
- Staging objects are created with conditional `PutObject`/`UploadObject` (`If-None-Match: *`) so an existing staging key is never replaced; a collision allocates a fresh asset id. Staging objects carry no tags: the staging bucket's expire-all lifecycle removes failed uploads, and the server-global `api.stale_uploads_expiry`/`stale_uploads_cleanup_interval` settings clean incomplete multipart uploads (the pinned image drops `AbortIncompleteMultipartUpload`).
- Finalization promotes kept objects with a server-side copy staging→media; a missing source fails the copy (the existence check), and the staging source is deleted best-effort after the copy. Permanent media keys are fresh asset-id keys and are never reused, so the copy has no no-replace guard and no pre-copy existence check (a stat-before-copy check is racy and omitted). The pinned Silo image ignores CopyObject destination `If-None-Match`: `modules/media/object-storage/src/serviceVerificationTest/AGENTS.md`.
- Reconciliation configures only the local site (the configured home region): the staging bucket and its expire-all lifecycle, and the media bucket with versioning. Regional replication wiring is a separate deployment concern.

### Configuration
- Shared configuration has one home (e.g. the `minio-defaults.yaml` of object-storage, imported by both deployables) and is overridden through environment variables. Do not duplicate yaml blocks verbatim between deployables.