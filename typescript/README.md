# TypeScript side (pnpm workspace)

One workspace, one package per REST API module today, the React application later:

- `packages/media-rest` (`@social-app/media-rest`) — the generated client for the media
  service public API. orval + axios + zod, generated from the checked-in
  `media-public.yaml`. See its README.
- `media-client/` — the deprecated hand-written prototype (npm, frozen, untested). It proved
  the web API is reachable from TypeScript; it is superseded by `packages/media-rest` and
  stays untouched.

## Toolchain

- pnpm 10 (`pnpm-workspace.yaml`, `packages/*`). Per-package toolchain, no root coupling:
  adding a module means adding a directory.
- Node 24 for orval generation (orval 7.21 needs import attributes; system Node 18 fails
  with `ERR_IMPORT_ASSERTION_TYPE_MISSING`). Unit tests run on either.
- Vite 7 library mode per package; React 19 plugin present but unused until the app shell
  arrives (`jsx: react-jsx` is already on, so the future app consumes these packages
  unchanged).

## Commands (workspace root)

- `pnpm openapi` — regenerate all packages from the checked-in Java YAML.
- `pnpm -r build` / `pnpm -r test` — build / unit-test every package.
