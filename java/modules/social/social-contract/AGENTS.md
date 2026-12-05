# Social contract

Pure Java types and ports for the social service (users and posts). No Spring, JPA, Minio, or Jackson. Mirrors `modules/media/media-contract/AGENTS.md`.

The domain types are immutable (records or Lombok `@Value`) and `@NullMarked`: user, post, and post attachment (a reference to a finalized media upload by `uploadKey` + `version`, never media internals). No JPA entities, Minio argument classes, or Spring repositories.

The JSON shape of these types — if one is needed beyond the media shape — lives in a future `social-json` module, never here.
