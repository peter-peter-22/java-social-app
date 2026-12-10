# Social API OpenAPI contract

YAML is the single canonical format: reviewable diffs, orval reads it natively.
One file per audience (mirrors `media-api/openapi/`):

| File | Audience | orval input? |
|---|---|---|
| `social-public.yaml` | Browser: auth, users, posts, upload permissions | Yes (`@social-app/social-rest`) |
| `social-admin.yaml` | Backend-only endpoints (`X-Admin-Key`) | No |
| `social-internal.yaml` | Service-to-service callbacks (if any) | No |

## Regenerate

```bash
./gradlew :social-api:generateOpenApiDocs   # writes build/generated/openapi/, no infrastructure needed
```

Then copy over and commit:

```bash
cp build/generated/openapi/*.yaml openapi/   # from modules/social/social-api/
```

`./gradlew :social-api:verifyOpenApi` fails when the checked-in files drift from the generated
ones (this is the CI drift lock). The TypeScript client is generated from the public file by
`pnpm openapi` at the workspace root; never hand-edit the YAML.
