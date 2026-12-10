# Social service

This tree is the social service (the "main application"): it owns users and posts. Media files stay in the media service (`../media/AGENTS.md`): posts reference finalized media uploads by `uploadKey` + `version`, and the social API resolves them through the Java `media-client`, never through media server internals.

## Design

Three modules plus one deployable (mirrors the media layout, worker-free in v1).

- `social-contract` owns the domain vocabulary and the driven ports (plain Java, no framework): the public `User`/`UserHandle`/`UserId`, `PostId`/`PostKind`/`PostVisibility`, the `Post` sealed interface (`OriginalPost`, `ReplyPost`, `QuotePost`), and the `UserRegistry`/`PostRegistry` ports. Each post form owns its pointer rule, so a reply cannot be built without its parent and a quote without the quoted post.
- `social-registry` owns the JPA entities, CRUD repositories, adapter beans, and the Liquibase changelogs: the credential/auth tables (entity-only `*Store` adapters), the public `user_profile` table behind `JpaUserRegistry`, and the `post` table behind `JpaPostRegistry`.
- `social-api` owns the user/post requests and runs the registry's migrations. It composes the public author into every post-facing use case and exposes the reusable `UserResponse`/`PostResponse` views. It depends on `social-registry` and `social-contract`; `media-client` is wired in the `integrationTest` suite for the joint post+upload test (the main classpath does not need it yet, because posts are text-only).
- `social-client` is the client SDK: `SocialClient` over the web API, including the nested public author view and user-by-handle reads. The joint post+upload end-to-end test drives the stack through it plus `media-client`.
- No workers, no object-storage adapter, no queue constants of its own: queue names still come only from `MediaQueue` in `media-contract` (root `AGENTS.md`).

## Glossary

- User: an account that authors posts.
- Post: text authored by a user. Replies and quotes are posts with reply/quote pointers (`ReplyPost`, `QuotePost`); a plain repost is an edge (`post_repost`), not a post. The persisted row and the JSON body are flat (`kind` + pointer columns) and the adapters map them to the post form.
- Post attachment: a reference to one finalized media upload (`uploadKey` + file asset `version` + optional `transformation`); deferred until the attachment/rendition model is decided.

## Dependency rules (enforced by ArchUnit)

- `social-contract` cannot import Spring, JPA, Minio, or Jackson, and cannot depend on any `media-*` server module or any `social-*` server module.
- `social-client` cannot depend on `social-registry`, `social-api`, `media-registry`, `media-api`, workers, or object storage.
- `media-*` cannot depend on `social-*` (one-way: social reads media, never the reverse).
- The scans stay narrow per deployable (`com.example.social.api`, never `com.example`).

## Docs

- Media lifecycle, queues, tokens, deployment: `../media/AGENTS.md` and its `deployment/AGENTS.md`.
- Roadmap (post creation, minimal client, full post+upload test): `../../planning/roadmap.md`.

## Tests

`PostUploadEndToEndTest` in `social-api` (planned, not built yet) is the behavior lock of the joint path. It boots the joint compose stack of `deployment` (which includes the media stack) with Testcontainers and drives both APIs through `social-client` and `media-client` over HTTP only. One command runs it: `./gradlew :social-api:integrationTest`. There are no edge journeys. Do not fold the compose-backed test into the normal unit-test run.

The media transformation output stays locked where it is (`ImageProcessorTest`, `VideoProcessorTest`, media `EndToEndTest`); the joint test asserts post-visible behavior (attachment URLs resolve, reads return 200) rather than re-locking pixels or segments.

The smaller locks: `PostLifecycleTest` and `UserLifecycleTest` in `social-api` (create/read over HTTP and the real database), the `*StoreIT`/`PostRegistryIT`/`UserRegistryIT` classes in `social-registry`, and `SocialClientTest` in `social-client`.

## Future work (planned, not built)

Leave room for, but do not build yet: feed ranking and fanout, direct messages, Gmail authentication (`planning/roadmap.md`). A `social-json` module mirrors `media-json` only if the social wire shape outgrows the media shape.
