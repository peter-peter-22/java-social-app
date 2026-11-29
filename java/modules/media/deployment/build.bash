#!/bin/bash
# Build the docker image the compose stack runs: the JDK + libvips/ffmpeg worker image.
# The nginx edge is legacy (see legacy-nginx/) and is not built or tested.

set -euo pipefail

cd "$(dirname "$0")"
docker build -t java-image-test -f media.Dockerfile .
