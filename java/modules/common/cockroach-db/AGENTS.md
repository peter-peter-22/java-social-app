# CockroachDB module
This module contains the required packages for using cockroachDB and a few utilities.

## Multi-region service verification

`src/serviceVerificationTest` is a black-box certificate suite for the pinned CockroachDB image: six
nodes across three regions and five zones, zone and region failures, replica placement, global
uniqueness and the table shapes the social schema is considering. It is not part of `check`, needs
Docker with about 4 GiB of headroom, and runs with
`./gradlew :cockroach-db:serviceVerificationTest`.

Rules this source set must keep following, and the results measured on the pinned image, are in
`src/serviceVerificationTest/AGENTS.md`.