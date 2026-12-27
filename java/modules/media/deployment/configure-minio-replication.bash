#!/bin/bash
# Configures the per-bucket media replication of one regional media deployment using the pinned
# pgsty/mc admin tool. Run once for every region after the local media-api reconciliation created
# the local media bucket (versioned) and the peer media buckets exist with versioning enabled.
#
# The inputs are the same MINIO_* variables as the app configuration, so the deployment has one
# source of truth:
#   MINIO_HOME_REGION                 local region identity (default: test)
#   MINIO_MEDIA_BUCKET_NAME           media bucket name (default: media)
#   MINIO_REGIONS_<i>_NAME            region name (index i = 0,1,...)
#   MINIO_REGIONS_<i>_ENDPOINT        S3 endpoint of the site (for example http://minio-a:9000)
#   MINIO_REGIONS_<i>_ACCESS_KEY      per-site access key
#   MINIO_REGIONS_<i>_SECRET_KEY      per-site secret key
#
# The script is idempotent: every peer gets a deterministic rule id and priority, and a rerun
# updates the existing rule (including remote credentials/endpoint) instead of adding a duplicate.
# A single-region configuration (only the home region) is a no-op: the dev/single-region stack
# never needs replication.
#
# Only the media bucket is replicated. The staging bucket is regional and never gets a rule.
# Remote bucket replication flags are delete,delete-marker,existing-objects (asynchronous; delete
# markers and existing objects are replicated).
#
# The pinned mc image has no jq or grep, so existing rules are matched in bash on the JSON rule
# output. Run inside the pinned image on the deployment network, for example:
#
#   docker run --rm --entrypoint /usr/bin/bash --network <deployment-network> \
#     -v "$PWD/configure-minio-replication.bash:/configure-minio-replication.bash:ro" \
#     -e MINIO_HOME_REGION=region-a \
#     -e MINIO_MEDIA_BUCKET_NAME=media \
#     -e MINIO_REGIONS_0_NAME=region-a -e MINIO_REGIONS_0_ENDPOINT=http://minio-a:9000 \
#     -e MINIO_REGIONS_0_ACCESS_KEY=... -e MINIO_REGIONS_0_SECRET_KEY=... \
#     -e MINIO_REGIONS_1_NAME=region-b -e MINIO_REGIONS_1_ENDPOINT=http://minio-b:9000 \
#     -e MINIO_REGIONS_1_ACCESS_KEY=... -e MINIO_REGIONS_1_SECRET_KEY=... \
#     docker.io/pgsty/mc:RELEASE.2026-11-12T00-00-00Z /configure-minio-replication.bash

set -euo pipefail

MC_BIN="${MC_BIN:-mc}"
HOME_REGION="${MINIO_HOME_REGION:-test}"
MEDIA_BUCKET="${MINIO_MEDIA_BUCKET_NAME:-media}"
REPLICATE_FLAGS="delete,delete-marker,existing-objects"

export MC_DISABLE_PAGER=true

if ! command -v "$MC_BIN" >/dev/null 2>&1; then
  echo "mc executable not found: $MC_BIN" >&2
  exit 1
fi

region_names=()
region_endpoints=()
region_access_keys=()
region_secret_keys=()

index=0
while :; do
  name_var="MINIO_REGIONS_${index}_NAME"
  endpoint_var="MINIO_REGIONS_${index}_ENDPOINT"
  access_var="MINIO_REGIONS_${index}_ACCESS_KEY"
  secret_var="MINIO_REGIONS_${index}_SECRET_KEY"
  name="${!name_var:-}"
  if [[ -z "$name" ]]; then
    break
  fi
  endpoint="${!endpoint_var:-}"
  access_key="${!access_var:-}"
  secret_key="${!secret_var:-}"
  if [[ -z "$endpoint" || -z "$access_key" || -z "$secret_key" ]]; then
    echo "minio region '$name' ($name_var at index $index) needs ENDPOINT, ACCESS_KEY and SECRET_KEY" >&2
    exit 1
  fi
  region_names+=("$name")
  region_endpoints+=("$endpoint")
  region_access_keys+=("$access_key")
  region_secret_keys+=("$secret_key")
  index=$((index + 1))
done

if [[ "${#region_names[@]}" -eq 0 ]]; then
  echo "no MINIO_REGIONS_0_NAME configured" >&2
  exit 1
fi

home_index=-1
for i in "${!region_names[@]}"; do
  if [[ "${region_names[$i]}" == "$HOME_REGION" ]]; then
    home_index="$i"
    break
  fi
done
if [[ "$home_index" -lt 0 ]]; then
  echo "MINIO_HOME_REGION '$HOME_REGION' is not one of the configured regions: ${region_names[*]}" >&2
  exit 1
fi

if [[ "${#region_names[@]}" -eq 1 ]]; then
  echo "single-region deployment (region '$HOME_REGION'): no peer media replication rules required"
  exit 0
fi

config_dir="$(mktemp -d)"
trap 'rm -rf "$config_dir"' EXIT
export MC_CONFIG_DIR="$config_dir"

run_mc() {
  "$MC_BIN" --config-dir "$config_dir" "$@"
}

run_mc alias set source "${region_endpoints[$home_index]}" \
  "${region_access_keys[$home_index]}" "${region_secret_keys[$home_index]}" >/dev/null

priority=0
for i in "${!region_names[@]}"; do
  if [[ "$i" -eq "$home_index" ]]; then
    continue
  fi
  peer_name="${region_names[$i]}"
  alias="peer$i"
  run_mc alias set "$alias" "${region_endpoints[$i]}" \
    "${region_access_keys[$i]}" "${region_secret_keys[$i]}" >/dev/null

  priority=$((priority + 1))
  sanitized="$(printf '%s' "$peer_name" | tr -c 'A-Za-z0-9_-' '_')"
  rule_id="replicate-${sanitized}"
  remote_bucket="$alias/$MEDIA_BUCKET"
  existing_rules="$(run_mc replicate ls --json "source/$MEDIA_BUCKET" 2>/dev/null || true)"
  if [[ "$existing_rules" == *"\"ID\":\"$rule_id\""* ]]; then
    echo "Updating media replication rule '$rule_id' (source '$HOME_REGION' -> peer '$peer_name', remote '$remote_bucket', priority $priority)"
    run_mc replicate update "source/$MEDIA_BUCKET" --id "$rule_id" --priority "$priority" \
      --remote-bucket "$remote_bucket" --replicate "$REPLICATE_FLAGS" --state enable >/dev/null
  else
    echo "Adding media replication rule '$rule_id' (source '$HOME_REGION' -> peer '$peer_name', remote '$remote_bucket', priority $priority)"
    run_mc replicate add "source/$MEDIA_BUCKET" --id "$rule_id" --priority "$priority" \
      --remote-bucket "$remote_bucket" --replicate "$REPLICATE_FLAGS" >/dev/null
  fi

  applied_rules="$(run_mc replicate ls --json "source/$MEDIA_BUCKET")"
  if [[ "$applied_rules" != *"\"ID\":\"$rule_id\""* ]]; then
    echo "replication rule '$rule_id' was not applied to source/$MEDIA_BUCKET" >&2
    exit 1
  fi
done

echo "media replication configured for region '$HOME_REGION': $priority peer rule(s), flags $REPLICATE_FLAGS"
