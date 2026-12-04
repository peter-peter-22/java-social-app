# Media API OpenAPI contract

YAML is the single canonical format: reviewable diffs, orval reads it natively.
One file per audience (see `../src/main/java/com/example/media/api/openapi/OpenApiGrouping.java`):

| File | Audience | orval input? |
|---|---|---|
| `media-public.yaml` | Browser + future post service: uploads, reads, status | Yes — the only orval input |
| `media-admin.yaml` | Main-application backend: permissions, transformations, deletion | No |
| `media-internal.yaml` | Worker callbacks: completion endpoints with the retry-stop contract | No |

## Regenerate

```bash
./gradlew :media-api:generateOpenApiDocs   # writes build/generated/openapi/*.yaml, no infrastructure needed
```

Then copy over and commit:

```bash
cp build/generated/openapi/*.yaml openapi/   # from modules/media/media-api/
```

`./gradlew :media-api:verifyOpenApi` fails when the checked-in files drift from the generated
ones (this is the CI drift lock). Run the normal suites to prove no behavior change:
`./gradlew :media-api:test` (unit + slice) and `./gradlew :media-api:integrationTest` (compose
end-to-end, unchanged black-box behavior).

## Rules

- The spec is generated from the Java code (springdoc annotations); never hand-edit the YAML.
- No Java client is generated from it: the hand-written `media-client` stays for Java-to-Java.
  The TypeScript browser client is generated from `media-public.yaml` (Step 2, separate package).
- Download credential (`e`, `s`, `k`) stays query parameters, never a security scheme or header.
  Never log the query string.
