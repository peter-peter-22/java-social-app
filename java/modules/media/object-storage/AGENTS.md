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

Reconciliation runs against the local site only (the configured home region): it creates the
staging bucket and sets its expire-all lifecycle, and creates the media bucket with versioning
enabled. Incomplete multipart uploads are cleaned by the server-global `api` stale-upload settings
because the pinned image drops `AbortIncompleteMultipartUpload` from bucket lifecycle rules.

## Bucket replication service verification

`src/serviceVerificationTest` is the two-site black-box certificate suite for the pinned Silo and
mc images: per-bucket versioning and two-way async replication of `media`, regional `staging`
isolation and lifecycle, delete markers, server-side copy behavior and catch-up after a site
restart. It is not part of `check`, needs Docker, and runs with
`./gradlew :object-storage:serviceVerificationTest` in about 20 seconds.

Rules this source set must keep following, and the results measured on the pinned images, are in
`src/serviceVerificationTest/AGENTS.md`.