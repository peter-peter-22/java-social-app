/**
 * Appends `.js` to extensionless relative imports in orval output so Node ESM tests can execute it.
 * This mirrors the media-rest package's generator post-step.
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
