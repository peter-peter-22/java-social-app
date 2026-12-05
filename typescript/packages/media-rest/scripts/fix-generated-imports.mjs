/**
 * Appends `.js` to extensionless relative imports in orval output. orval emits bundler-style
 * imports (`from '../../axiosClient'`); Node ESM (node --test) needs the extension. Runs as
 * part of `pnpm openapi`, so `src/generated/` is always runtime-ready after regeneration.
 * Plain node:fs recursion, no dependencies, works on any Node in this repo.
 *
 * TODO This can be removed if we replace `node --test` with a test framework that understands ESNext, e.g., vitest.
 */
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

function generatedFiles(dir) {
  const out = [];
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry);
    if (statSync(path).isDirectory()) out.push(...generatedFiles(path));
    else if (path.endsWith('.ts')) out.push(path);
  }
  return out;
}

for (const file of generatedFiles('src/generated')) {
  const before = readFileSync(file, 'utf8');
  const after = before.replace(/(from\s+['"])(\.{1,2}\/[^'"]+)(['"])/g, (match, open, path, close) =>
    path.endsWith('.js') ? match : `${open}${path}.js${close}`,
  );
  if (after !== before) writeFileSync(file, after);
}
