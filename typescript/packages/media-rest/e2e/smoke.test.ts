/**
 * The smoke journey of the generated client against the real stack: register a
 * transformation, mint a permission, upload the fixture, read the original and the variant
 * back, fetch one HLS segment by its path relative to the variant, and poll the status.
 * It runs against the compose stack started by the Java end-to-end test's one command
 * (`./gradlew :media-api:integrationTest` in `../../../java`, with the stack left running)
 * or by `modules/media/deployment/run.bash`. Without a reachable API the test is skipped,
 * so `pnpm test` stays green on a machine without the stack.
 */
import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { MediaRestClient, MediaRestError } from '../src/index.js';

const API_URL = process.env.MEDIA_API_URL ?? 'http://localhost:8090';
const ADMIN_KEY = process.env.MEDIA_ADMIN_KEY ?? 'dev-admin-key';

process.env.MEDIA_API_URL = API_URL;

const reachable = await fetch(API_URL + '/api/upload/status/probe')
  .then(() => true)
  .catch(() => false);

async function admin(path: string, body: unknown): Promise<Response> {
  return fetch(API_URL + path, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'X-Admin-Key': ADMIN_KEY },
    body: JSON.stringify(body),
  });
}

test('upload and read through the generated client', { skip: !reachable }, async () => {
  const uploadKey = 'smoke' + Date.now();
  const client = new MediaRestClient();

  const registered = await admin('/api/admin/transformation', {
    name: 'smoke-profile',
    spec: {
      type: 'image',
      aspectRatio: { width: 1, height: 1, mode: 'FILL' },
      encoding: { type: 'jpeg', quality: 80 },
    },
  });
  assert.equal(registered.status, 200);

  const issued = await admin('/api/admin/upload-permission', {
    uploadKey,
    extension: 'jpg',
    eagerTransformations: ['smoke-profile'],
    visibility: 'PUBLIC',
    maxUses: 1,
  });
  assert.equal(issued.status, 200);
  const { permission } = (await issued.json()) as { permission: string };

  const fixture = new Blob(
    [await readFile(fileURLToPath(new URL('../../e2e-fixtures/image.jpg', import.meta.url)))],
    { type: 'image/jpeg' },
  );
  const result = await client.uploadImage(
    { permission, uploadKey, extension: 'jpg', eagerTransformations: ['smoke-profile'], async: false },
    fixture,
    'image.jpg',
  );

  assert.equal(result.uploadKey, uploadKey);
  assert.equal(result.async, false);
  assert.ok(result.version);

  const original = await client.readImageOriginal(uploadKey, result.version as string, 'jpg');
  assert.ok(original.content.size > 0);

  const variant = await client.readImageVariant(uploadKey, 'smoke-profile', result.version as string, 'jpg');
  assert.ok(variant.content.size > 0);

  const file = await client.readImageVariantFile(
    uploadKey,
    'smoke-profile',
    result.version as string,
    'default.jpg',
  );
  assert.ok(file.content.size > 0);

  const status = await client.uploadStatus(uploadKey);
  assert.equal(status.status, 'SUCCESS');
});

test('private upload and read through the generated client', { skip: !reachable }, async () => {
  const uploadKey = 'smoke-private' + Date.now();
  const client = new MediaRestClient();

  const registered = await admin('/api/admin/transformation', {
    name: 'smoke-private-profile',
    spec: {
      type: 'image',
      aspectRatio: { width: 1, height: 1, mode: 'FILL' },
      encoding: { type: 'jpeg', quality: 80 },
    },
  });
  assert.equal(registered.status, 200);

  const issued = await admin('/api/admin/upload-permission', {
    uploadKey,
    extension: 'jpg',
    eagerTransformations: ['smoke-private-profile'],
    visibility: 'PRIVATE',
    maxUses: 1,
  });
  assert.equal(issued.status, 200);
  const { permission } = (await issued.json()) as { permission: string };

  const fixture = new Blob(
    [await readFile(fileURLToPath(new URL('../../e2e-fixtures/image.jpg', import.meta.url)))],
    { type: 'image/jpeg' },
  );
  const result = await client.uploadImage(
    { permission, uploadKey, extension: 'jpg', eagerTransformations: ['smoke-private-profile'], async: false },
    fixture,
    'image.jpg',
  );
  assert.equal(result.uploadKey, uploadKey);

  // Without a download token the private read is closed.
  await assert.rejects(
    client.readImageOriginal(uploadKey, result.version as string, 'jpg'),
    (error: unknown) => error instanceof MediaRestError && error.status === 403,
  );

  const download = await admin('/api/admin/download-permission', { uploadKey });
  assert.equal(download.status, 200);
  const token = (await download.json()) as {
    version: string;
    expires: number;
    signature: string;
    keyId: string;
  };
  const credential = { expires: token.expires, signature: token.signature, keyId: token.keyId };

  const original = await client.readImageOriginal(uploadKey, token.version, 'jpg', credential);
  assert.ok(original.content.size > 0);

  const variant = await client.readImageVariant(uploadKey, 'smoke-private-profile', token.version, 'jpg', credential);
  assert.ok(variant.content.size > 0);
});
