# Social contract

Pure Java types and ports for the social service (users and posts). No Spring, JPA, Minio, or Jackson. Mirrors `modules/media/media-contract/AGENTS.md`.

The domain types are immutable records and `@NullMarked`: the public `User` / `UserHandle` / `UserId`, `PostId` / `PostKind` / `PostVisibility` / `Post`, the media receipt/attachment vocabulary (`UploadPurpose`, `UploadKey`, `UploadReceipt`, `MediaAttachment`, sealed image/video metadata, `DisplayFormat`), plus the registry ports in `contract.port`. `User` contains only id, display name, normalized handle, and optional bio; credential and session vocabulary never enters this module. `Post` is built through its named factories; the kind decides which reply/quote pointers are legal. A plain repost is an edge, not a post. `PostVisibility` is `PUBLIC`/`DELETED` for now.

Media attachments are snapshots of one finalized upload: an attachment owns the upload key, the original, and every historical variant (transformation name/version id, asset version, protocol, content type/extension, and metadata). Closed metadata variants are sealed records, and a social `displayFormat` of `GIF` is presentation rather than a delivery protocol.

The JSON shape of these types — if one is needed beyond the media shape — lives in a future `social-json` module, never here.
