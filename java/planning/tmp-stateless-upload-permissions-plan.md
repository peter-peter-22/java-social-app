# Temporary implementation plan: stateless upload permissions and attemptless upload state

> Temporary planning file; not project documentation. Code must be documented as if this plan does not exist.

## Goal

Simplify the media service for a future multi-region database:

- Upload permission becomes a stateless HMAC-signed token. No `upload_permission` table.
- `upload_process` and `upload_attempt` are removed. The first finalization write wins regardless of start order, enforced by the unique `upload_key` index.
- Abuse prevention uses one regional Hazelcast map keyed by permission id: atomic use count, max 3 uses, entry TTL equal to the permission signature expiry. Counters are regional/volatile; loss is accepted.
- Async completion/failure uses an `UploadJobContext` carried by the worker command and echoed in its result; execution identity is `originalAssetId`. No separate job id and no signed job token.
- The completion endpoint is protected with the admin key.
- Terminal outcomes (`SUCCEEDED`/`FAILED`) are sent to an optional, deployment-configured, signed social webhook. The social API receives them on a caller-whitelisted endpoint and updates the upload receipt.
- The TypeScript client polls the social API receipt status endpoint instead of the media status endpoint. The media upload-status endpoint remains active but moves under the admin API.
- The permission id is recorded in the social receipt, included in outcome webhooks, compared with the receipt on webhook receipt, and persisted on the finalized `upload` row for the manifest.

## Confirmed behaviour

- Permission token claims: permissionId, uploadKey, extension, optional contentType, optional maxBytes, ordered eager transformation names, optional incoming transformation name, visibility, expiry, maxUses (<= 3), optional webhookEnabled flag, key id/version.
- Token format: HMAC-SHA256 signed, rotation-capable (current + previous key id/secret), clock-skew tolerant; `up2_` prefix to distinguish from the old format.
- Permission issuance returns the same admin response fields, with permissionId now a UUID claim.
- Social stores `mediaPermissionId` in `UploadReceipt`, compares it with the webhook permissionId, and preserves the manifest permissionId check.
- Hazelcast usage counter: `IMap<permissionId, Integer>` with atomic entry-processor increment, per-entry TTL to permission expiry, same-region backups; fail closed if unavailable. No Hazelcast upload-status/failure map.
- Upload preparation registers the original FINALIZING asset, stores the temporary source, and returns the plan. No process/attempt rows.
- `UploadRegistry.registerUpload` inserts directly; unique key violation is `UploadKeyTakenException`. Manifest reads `upload.upload_permission_id` (migration backfills from old process/attempt rows before dropping tables).
- Async `TransformCommand`/`TransformResult` carry `UploadJobContext` (originalAssetId, uploadKey, eager/incoming names, visibility, permissionId, webhookEnabled). Workers treat it as opaque and echo it. Completion endpoints are guarded by the admin key; workers send `X-Admin-Key`.
- Completion: idempotent if upload already exists for the key; validate outputs; register result assets FINALIZING; attach metadata; set kept objects permanent; if webhook enabled call social success webhook (payload includes uploadKey, permissionId, outcome). Non-2xx (permission-id/receipt mismatch, unknown receipt) or exhausted retries means unrecoverable failure: no upload row, no publication; finalizing assets are left for cleanup. On success, finalize transaction inserts upload (with permissionId) and variants.
- Failure path (blocking failure, async publish failure, DLQ listener): if upload already exists, ignore; otherwise call failure webhook when enabled (retry transport/5xx; exhaustion logged). No attempt/status state written.
- Media status endpoint: remains active but moves to `/api/admin/upload/status/{uploadKey}` under the admin key; reports finalized upload success/version when present, otherwise 404. Public/TS media status polling is removed.
- Media upload-status endpoint stays active under admin API only.

## Confirmed social/webhook behaviour

- Social webhook endpoint: internal route, caller whitelist + HMAC signature/timestamp verification; verifies uploadKey and permissionId against receipt; forward-only transitions:
  - SUCCESS: ISSUED -> READY (idempotent on READY/CONFIRMED; conflict on FAILED)
  - FAILURE: ISSUED/READY -> FAILED (idempotent on FAILED; conflict/ignore on CONFIRMED)
- Social receipt statuses: ISSUED, READY, CONFIRMED, FAILED; update invariants/timestamps; confirmation accepts ISSUED or READY, rejects FAILED.
- Social status endpoint: owner-authenticated GET receipt status; reads only the social receipt row (no media lookup on poll; no cross-region missing-row lookup).
- Typescript client: uploads to media, then for async polls social receipt status until READY/FAILED/CONFIRMED; still confirms/attaches via social. Media-rest uploadStatus removed.
- Expiry: only the upload permission signature expiry; no social-side expiration of ISSUED/READY; READY never expires for now.
- Explicitly deferred: cleanup of READY-unconfirmed and ISSUED-with-lost-webhook receipts (future cleanup must consider lost-webhook ready uploads); optional outbox/webhook delivery guarantee; revocation-on-unrecoverable-failure is dropped.
- Accepted known limitation: brief window where social is READY before the media finalize transaction/manifest is visible; confirmation treats manifest 404 as retryable conflict. If finalize fails after success webhook acceptance, failure webhook transitions READY -> FAILED.

## Implementation layers

1. media-contract: remove process/attempt/permission-registry/status types; simplify `UploadPermission`; `NewUpload` carries permission id; replace `AttemptId` with `UploadJobContext` in worker command/result; keep permission id type.
2. media-registry: delete permission/process/attempt entities/repositories; simplify JPA upload registry; add `upload.upload_permission_id` mapping; Liquibase migration add/backfill/drop; manifest from upload row.
3. media-api: HMAC permission service/validator/properties; Hazelcast config + usage store; upload plan/job context everywhere; no process/attempt writes; completion protected by admin key; social outcome webhook client/config on success and failure; failure handler/listeners; admin upload-status endpoint; remove public status polling; cleanup attempt removal; manifest permission id; OpenAPI/docs.
4. social: receipt statuses/timestamps/migration; confirmation allows ISSUED/READY and rejects FAILED; internal webhook controller with caller whitelist + HMAC verification and permissionId/uploadKey check; owner status endpoint; config/env/OpenAPI/social-client; tests.
5. typescript: remove media-rest status polling; add/maintain social-rest receipt status polling; update generated client/tests.
6. deployment/docs/tests: env variables for upload-permission secret/rotation/clock-skew/uses, Hazelcast config, webhook URL/secret/whitelist; update media/social docs; unit + integration/end-to-end test updates.
