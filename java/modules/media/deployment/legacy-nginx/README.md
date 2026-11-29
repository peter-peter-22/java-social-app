# Legacy nginx edge (frozen, not tested)

This directory keeps the old `/cdn/` edge as reference only: `nginx.conf`, `download_token.js`
(njs `js_access` verifier), `nginx.Dockerfile`, and a copy of the legacy compose file
(`compose.yaml.legacy`).

- It is not built (`../build.bash` skips it), not part of `../compose.yaml`, and not covered by any
  test.
- Do not update its token logic. It predates the `uploadId`-bound, per-file-version tokens
  (`m1 + uploadId + uploadKey + version + expires`, one token per file) and is intentionally stale.
- The API (`media-api`) is the only download authority; download tokens travel only in the `e`,
  `s`, `k` query parameters.
