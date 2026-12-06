# Social API OpenAPI contract (planned, not built yet)

YAML is the single canonical format: reviewable diffs, orval reads it natively.
One file per audience (mirrors `media-api/openapi/`):

| File | Audience | orval input? |
|---|---|---|
| `social-public.yaml` | Browser: users, posts, feed | Yes, once the endpoints exist |
| `social-admin.yaml` | Backend-only endpoints (`X-Admin-Key`) | No |
| `social-internal.yaml` | Service-to-service callbacks (if any) | No |

## Enable

The `openapi-conventions` plugin is intentionally not applied yet: it requires an
`OpenApiGenerationTest` (like the media one) plus the `openapi/*.yaml` contract files, and
`verifyOpenApi` fails without them. Apply the plugin together with the first controller, the
generation test (MockMvc slice with mocked use cases, no infrastructure), and the generated YAML:

```kotlin
id("openapi-conventions")
```

```bash
./gradlew :social-api:generateOpenApiDocs   # writes build/generated/openapi/*.yaml, no infrastructure needed
```

Then copy over and commit:

```bash
cp build/generated/openapi/*.yaml openapi/   # from modules/social/social-api/
```

`./gradlew :social-api:verifyOpenApi` fails when the checked-in files drift from the generated
ones (this is the CI drift lock).
