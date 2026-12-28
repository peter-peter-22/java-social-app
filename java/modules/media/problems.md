# Risks, limitations and flaws of the media service

Check here first when something goes wrong: this is the known-vulnerability log. Binding rules
live in `AGENTS.md`; this document records accepted flaws and deferred revisions, not plans to
execute.

## Upload versioning in the authentication
The version in the upload read URLs refers to the asset version of the upload/variant
that is derived from the creation date of the asset to ensure one immutable cache per read URL.

The download authentication is issued to upload id + version (+ expiration and key id).
Binding the version is over-complicated, and it requires separate download tokens per variant file.
Keeping the upload id alone in the download token should be sufficient.
Here is why:
- The authentication is in the media-api that can see the upload id.
- The upload visibility is decided per upload id.
- The upload id is one unique group of assets with immutable visibility; the upload permissions are immutable.
- The upload id is never reused, so a token for a deleted upload can never match another upload.

Revision is deferred until the final CDN architecture is visible or until this behavior is complicating the development.

## Region-local upload-permission use counters
The upload-permission use budget (maximum three uses) is a regional Hazelcast map with entries that
expire with the signature. A full regional memory loss or a token used in another region can allow
up to the budget again; this is accepted as an insignificant abuse threat. The counter is not
replicated across regions. Async upload outcomes are delivered to the social API through an
optional webhook after the finalize commit; delivery is retried but not guaranteed (a rejection is
logged and leaves the finalized upload published), so a rare social receipt can remain ISSUED or
READY until future cleanup. Cleanup of READY-unconfirmed and ISSUED-with-lost-webhook receipts is
now handled by social `UploadReceiptCleanup`: stale unconfirmed receipts become `EXPIRED`, their
finalized media uploads are deleted through the media admin endpoint, and the receipt is retained
until that succeeds.

## Social quota and upload endpoint guards
The social issuance quota counts receipt rows in a sliding window per user/purpose plus a global
per-user window. Issuances count even when the upload is never confirmed, because token hoarding is
itself abuse. The media upload filter's rate counters are process-local today; multiple media
replicas multiply the effective per-IP limit, and a production gateway should enforce the same
boundary globally. A receipt expiration that happens before a slow worker completes can still race
a late media finalize; retention is longer than the media finalizing deadline, and a future media
cancellation tombstone can close that residual race. The social cleanup deletes only unconfirmed
receipts; confirmed attachment history stays.

## Deleted objects remain as noncurrent versions
The media bucket is versioned and replicated, and deleting an upload only writes delete markers;
every earlier version of a deleted or replaced object stays in both sites' media buckets. Deletion
propagation itself is in place (delete-marker replication), so a deleted upload is not readable
through the media API, but there is no noncurrent-version retention (ILM) rule yet. Adding one
needs a retention decision and a certificate run against the pinned Silo image with replication
(the two-site suite currently treats lifecycle execution as out of scope). Accepted until a
production deployment defines the retention policy.

## Static admin key has no rotation overlap
`media.admin-key` (`X-Admin-Key`) is a single static key. Unlike the upload-permission (Ed25519),
download-token, and webhook keys, it has no previous-key pair, so rotating it needs a coordinated
restart of the media API, the social API, and the workers. The admin endpoints are additionally
meant to be reachable only from the social API and workers at the production gateway/network
layer. Deferred with that deployment work.

## Original EXIF metadata
The public image/video path no longer exposes source EXIF/GPS metadata: image and video uploads
require an incoming transformation, the worker replaces the original with the transformed result,
and the worker removes metadata while applying the source orientation. The old risk was an
original upload promoted unchanged when no incoming transformation existed; that path is now
rejected for image/video. Raw uploads remain opaque, so a caller can still store arbitrary bytes
there; raw is not an image/video processing path and must not be used for public social media.
The OSS/dev compose stack is not a production-hardened worker runtime (non-root image, read-only
filesystem, cgroup/network policies, pinned toolchain and malware scanning are deferred), so those
are not accepted as production controls.
