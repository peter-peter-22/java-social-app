# Object storage module

## Overview

This module contains the codes for interacting with the Minio object storage.
The bucket creations and the region clients are here.

## The Minio adapter of the clean media service

This module is the Minio adapter of the clean media service in `modules/media`:
`MinioObjectStore` implements the `ObjectStore` port of `media-contract`, translating each port
call to Minio calls against the client of the referenced region (`MinioConfig`).
See `modules/media/AGENTS.md` for the service design.

The Minio client types, the buckets, and the reconciliation stay inside this module. Application
services use the `ObjectStore` port only: the staging placement (regional, expire-all lifecycle,
conditional writes with no tags), the home placement (the versioned media bucket), and promotion
(server-side copy staging→media with a best-effort staging delete). Transient Minio failures are
classified as `RecoverableObjectStoreException`, so the shared retry conditions retry them.

`MinioProperties` carries the site topology: the local site (`homeRegion`) and the `regions` list
with per-site endpoint, access key and secret key. It validates a non-empty list, unique names,
absolute http(s) endpoints, and that `homeRegion` names one of the configured sites; `peerRegions()`
and `homeRegionConfiguration()` expose the peers and the local entry. `MinioConfig` builds one shared
client per configured site and fails on an unknown region name. In a regional deployment
`minio.home-region` must equal `media.region` and the MinIO regions must match
`media.database.regions`; `media-api` enforces that at startup (`RegionalConfigurationValidator`).

Reconciliation runs against the local site only (the configured home region): it creates the
staging bucket and sets its expire-all lifecycle, and creates the media bucket with versioning
enabled. It never touches a peer site's buckets. Incomplete multipart uploads are cleaned by the
server-global `api` stale-upload settings because the pinned image drops
`AbortIncompleteMultipartUpload` from bucket lifecycle rules.

Media bucket replication targets and rules are a deployment bootstrap concern, not application
reconciliation: `modules/media/deployment/configure-minio-replication.bash` uses the pinned
`pgsty/mc` admin image to configure, idempotently, one asynchronous rule from the local `media`
bucket to every peer `media` bucket (`delete,delete-marker,existing-objects`). The `staging` bucket
never gets a replication rule. Single-region deployments have only the home site and need no
bootstrap.

## Bucket replication service verification

`src/serviceVerificationTest` is the two-site black-box certificate suite for the pinned Silo and
mc images: per-bucket versioning and two-way async replication of `media`, regional `staging`
isolation and lifecycle, delete markers, server-side copy behavior and catch-up after a site
restart. The replication rules are applied through the production deployment bootstrap script, and
its rerun idempotency is asserted. It is not part of `check`, needs Docker, and runs with
`./gradlew :object-storage:serviceVerificationTest` in about 30 seconds.

Rules this source set must keep following, and the results measured on the pinned images, are in
`src/serviceVerificationTest/AGENTS.md`.