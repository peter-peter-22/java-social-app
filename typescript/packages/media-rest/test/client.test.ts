/**
 * The facade unit tests: the multipart shape the facade sends, the error mapping, and the
 * generated-function → URL mapping the facade relies on. The last one is the future-proofing
 * lock: orval names overloaded paths positionally (`readOriginal`, `readOriginal1`, ...), so a
 * regeneration that reshuffles them fails here instead of silently calling the wrong URL.
 */
import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import type { AxiosRequestConfig } from 'axios';
import { AXIOS_INSTANCE, MediaRestClient, MediaRestError } from '../src/index.js';
import {
  readOriginal,
  readOriginal1,
  readOriginal2,
  readVariant,
  readVariant1,
  readVariantFile,
  readVariantFile1,
} from '../src/generated/client/read.js';

/** Runs `fn` against a stubbed adapter and returns the captured request configs. */
async function capture(
  fn: () => Promise<unknown>,
  answer: unknown = new Blob(['x']),
): Promise<AxiosRequestConfig[]> {
  const seen: AxiosRequestConfig[] = [];
  const adapter = async (config: AxiosRequestConfig) => {
    seen.push(config);
    return { data: answer, status: 200, statusText: 'OK', headers: {}, config };
  };
  AXIOS_INSTANCE.defaults.adapter = adapter as never;
  try {
    await fn();
  } finally {
    delete (AXIOS_INSTANCE.defaults as Record<string, unknown>).adapter;
  }
  return seen;
}

test('generated read functions keep their URL mapping', async () => {
  // readOriginal = video, readOriginal1 = raw, readOriginal2 = image,
  // readVariant/readVariantFile = image, readVariant1/readVariantFile1 = video.
  // If orval renames these after a spec change, this test names the breakage.
  // Thunks: the generated functions fire on call, so construct them inside capture().
  const cases: Array<[() => Promise<unknown>, string, string]> = [
    [() => readOriginal('clip', '123', 'mp4'), '/api/get/video/clip/123.mp4', 'get'],
    [() => readOriginal1('doc', '123', 'pdf'), '/api/get/raw/doc/123.pdf', 'get'],
    [() => readOriginal2('cover', '123', 'jpg'), '/api/get/image/cover/123.jpg', 'get'],
    [() => readVariant('cover', 'profile', '123', 'jpg'), '/api/get/image/cover/profile/123.jpg', 'get'],
    [() => readVariant1('clip', 'hls', '123', 'm3u8'), '/api/get/video/clip/hls/123.m3u8', 'get'],
    [
      () => readVariantFile('cover', 'profile', '123', 'default.jpg'),
      '/api/get/image/cover/profile/123/default.jpg',
      'get',
    ],
    [
      () => readVariantFile1('clip', 'hls', '123', 'var-1080p/index.m3u8'),
      '/api/get/video/clip/hls/123/var-1080p/index.m3u8',
      'get',
    ],
  ];
  for (const [call, url, method] of cases) {
    const seen = await capture(call);
    assert.equal(seen.length, 1);
    assert.equal(seen[0].url, url);
    assert.equal(seen[0].method, method);
  }
});

test('facade builds the two-part multipart upload', async () => {
  const seen = await capture(
    () =>
      new MediaRestClient().uploadImage(
        { permission: 'up1_token', uploadKey: 'cover', extension: 'jpg', async: false },
        new Blob([new Uint8Array([1, 2, 3])], { type: 'image/jpeg' }),
        'cover.jpg',
      ),
    { uploadKey: 'cover', createdAt: '2026-01-01T00:00:00Z', async: false, version: '123' },
  );
  assert.equal(seen.length, 1);
  assert.equal(seen[0].url, '/api/upload/image');
  assert.equal(seen[0].method, 'post');
  const form = seen[0].data as FormData;
  assert.ok(form instanceof FormData);
  const body = form.get('body');
  assert.ok(body instanceof Blob);
  assert.equal(
    await (body as Blob).text(),
    JSON.stringify({ permission: 'up1_token', uploadKey: 'cover', extension: 'jpg', async: false }),
  );
  assert.ok(form.get('file') instanceof Blob);
});

test('facade maps HTTP failures to MediaRestError with the status only', async () => {
  const adapter = async (config: AxiosRequestConfig) => {
    void config;
    const error = new Error('Request failed with status code 403') as Error & {
      response: { status: number };
    };
    error.response = { status: 403 };
    throw error;
  };
  AXIOS_INSTANCE.defaults.adapter = adapter as never;

  try {
    await assert.rejects(
      new MediaRestClient().readImageOriginal('missing', '123', 'jpg'),
      (error: unknown) => {
        assert.ok(error instanceof MediaRestError);
        assert.equal((error as MediaRestError).status, 403);
        assert.ok(!(error as Error).message.includes('missing'));
        return true;
      },
    );
  } finally {
    delete (AXIOS_INSTANCE.defaults as Record<string, unknown>).adapter;
  }
});

test('facade validates the upload request before sending', async () => {
  await assert.rejects(
    new MediaRestClient().uploadImage(
      // @ts-expect-error deliberate shape violation: eagerTransformations must be strings.
      { eagerTransformations: [42] },
      new Blob([]),
      'cover.jpg',
    ),
  );
});
