# Social service

This tree is the social service (the "main application"): it owns users, posts, and the confirmed display snapshots of media uploads. Media files stay in the media service (`../media/AGENTS.md`): social issues an upload receipt through `media-client`, validates the finalized media manifest over HTTP at publish/update time, and then stores an immutable snapshot (`uploadId`, original, variants, versions, protocols, metadata). Reads never call the media service.

## Design

Three modules plus one deployable (mirrors the media layout, worker-free in v1).

- `social-contract` owns the domain vocabulary and the driven ports (plain Java, no framework): the public `User`/`UserHandle`/`UserId`, `PostId`/`PostKind`/`PostVisibility`, the `Post` sealed interface (`OriginalPost`, `ReplyPost`, `QuotePost`), the media receipt/attachment vocabulary (`UploadPurpose`, `UploadReceipt`, `MediaAttachment`, sealed `MediaMetadata`, `DisplayFormat`), and the registry ports. Each post form owns its pointer rule, so a reply cannot be built without its parent and a quote without the quoted post.
- `social-registry` owns the JPA entities, CRUD repositories, adapter beans, and the Liquibase changelogs: the credential/auth tables (including `pending_registration`), the public `user_profile` table (including current picture/banner references), the `post` table, `upload_receipt`, `media_attachment`, `media_attachment_variant`, and ordered `post_attachment` rows.
- `social-api` owns the user/post requests and runs the registry's migrations. It issues upload permissions and validates finalized media manifests through `media-client`, keeps the remote checks outside the social write transaction, then confirms receipts and persists snapshots in one transaction with the post/profile change. Its upload policies derive their allowed files from the shared `ImageInputFormats` and `VideoInputFormats` catalogs in `media-contract`, so social cannot offer a content type the corresponding media pipeline rejects.
- `social-client` is the client SDK: `SocialClient` over the web API, including upload permission issuance, attachment receipts, profile media updates, and the nested public author view.
- No workers, no object-storage adapter, no queue constants of its own: queue names still come from `MediaQueue` in `media-contract` (root `AGENTS.md`).

## Glossary

- User: an account that authors posts.
- Post: text authored by a user. Replies and quotes are posts with reply/quote pointers (`ReplyPost`, `QuotePost`); a plain repost is an edge (`post_repost`), not a post. The persisted row and the JSON body are flat (`kind` + pointer columns) and the adapters map them to the post form.
- Upload receipt: the social record of one issued media permission: owner, purpose, upload id (the one identity of the media upload, claimed by the permission and the upload row primary key), source file facts, and the single-use `ISSUED` -> `CONFIRMED` transition.
- Post attachment: one confirmed media upload in display order. The attachment snapshot contains its original and every variant captured at confirmation, so historical reads keep the transformation-version list.
- `displayFormat`: social presentation (`IMAGE`, `VIDEO`, `GIF`). It is separate from the media delivery protocol; a GIF attachment still delivers `VIDEO`/`HLS_CMAF`.

## Dependency rules (enforced by ArchUnit)

- `social-contract` cannot import Spring, JPA, Minio, or Jackson, and cannot depend on any `media-*` server module or any `social-*` server module.
- `social-client` cannot depend on `social-registry`, `social-api`, `media-registry`, `media-api`, workers, or object storage.
- `media-*` cannot depend on `social-*` (one-way: social reads media, never the reverse).
- The scans stay narrow per deployable (`com.example.social.api`, never `com.example`).

## Docs

- Media lifecycle, queues, tokens, deployment: `../media/AGENTS.md` and its `deployment/AGENTS.md`.
- Roadmap (post creation, minimal client, full post+upload test): `../../planning/roadmap.md`.

## Tests

`PostUploadEndToEndTest` in `social-api` is the behavior lock of the joint path. It boots the joint compose stack of `deployment` (which includes the media stack and the media API) with Testcontainers, runs the social API in-process, and drives both APIs through `social-client` and `media-client` over HTTP only. One command runs it: `./gradlew :social-api:integrationTest`. There are no edge journeys. Do not fold the compose-backed test into the normal unit-test run.

The media transformation output stays locked where it is (`ImageProcessorTest`, `VideoProcessorTest`, media `EndToEndTest`); the joint test asserts post-visible behavior (attachment URLs resolve, reads return 200) rather than re-locking pixels or segments.

The smaller locks: `PostLifecycleTest` and `UserLifecycleTest` in `social-api` (create/read over HTTP and the real database), the `*StoreIT`/`PostRegistryIT`/`UserRegistryIT` classes in `social-registry`, and `SocialClientTest` in `social-client`.

## Future work (planned, not built)

Leave room for, but do not build yet: feed ranking and fanout, direct messages, Gmail authentication (`planning/roadmap.md`). A `social-json` module mirrors `media-json` only if the social wire shape outgrows the media shape.
