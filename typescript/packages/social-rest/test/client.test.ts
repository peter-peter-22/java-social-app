import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import type { AxiosRequestConfig } from 'axios';
import { AXIOS_INSTANCE, SocialRestClient, SocialRestError } from '../src/index.js';

async function capture(fn: () => Promise<unknown>, answer: unknown): Promise<AxiosRequestConfig[]> {
  const seen: AxiosRequestConfig[] = [];
  AXIOS_INSTANCE.defaults.adapter = (async (config: AxiosRequestConfig) => {
    seen.push(config);
    return { data: answer, status: 200, statusText: 'OK', headers: {}, config };
  }) as never;
  try {
    await fn();
  } finally {
    delete (AXIOS_INSTANCE.defaults as Record<string, unknown>).adapter;
  }
  return seen;
}

const user = {
  id: 'u1',
  handle: 'ada',
  username: 'Ada',
  bio: null,
  profilePicture: null,
  profileBanner: null,
};

const post = {
  id: 'p1',
  kind: 'ORIGINAL',
  text: 'hello',
  author: user,
  replyToId: null,
  rootId: null,
  quotedPostId: null,
  createdAt: '2026-12-10T12:00:00Z',
  attachments: [
    {
      uploadKey: 'gif_1',
      displayFormat: 'GIF',
      original: {
        asset: {
          version: '1790000000123',
          deliveryProtocol: 'VIDEO',
          contentType: 'video/mp4',
          extension: 'mp4',
          metadata: { kind: 'VIDEO', width: 640, height: 360, durationMs: 4200 },
        },
        sourceTransformation: {
          name: 'post-video-original',
          versionId: '11111111-1111-1111-1111-111111111111',
        },
      },
      variants: [
        {
          transformationName: 'post-video-hls',
          transformationVersionId: '22222222-2222-2222-2222-222222222222',
          asset: {
            version: '1790000000124',
            deliveryProtocol: 'HLS_CMAF',
            contentType: 'application/vnd.apple.mpegurl',
            extension: 'm3u8',
            metadata: { kind: 'VIDEO', width: 640, height: 360, durationMs: 4200 },
          },
        },
      ],
    },
  ],
};

test('requests an upload permission with bearer auth', async () => {
  const answer = {
    receiptId: '11111111-1111-4111-8111-111111111111',
    uploadKey: 'gif_1',
    permission: 'up1_secret',
    expiresAt: '2026-12-10T12:15:00Z',
    upload: {
      kind: 'VIDEO',
      extension: 'gif',
      contentType: 'image/gif',
      maxBytes: 250000000,
      incomingTransformation: 'post-video-original',
      eagerTransformations: ['post-video-hls'],
      async: true,
    },
  };
  const seen = await capture(
    () => new SocialRestClient('access-token').requestUploadPermission({
      purpose: 'POST_VIDEO',
      extension: 'gif',
      contentType: 'image/gif',
    }),
    answer,
  );

  assert.equal(seen.length, 1);
  assert.equal(seen[0].url, '/api/upload-permissions');
  assert.equal(seen[0].method, 'post');
  assert.equal(
    (seen[0].headers as { get(name: string): unknown }).get('Authorization'),
    'Bearer access-token',
  );
  const body = JSON.parse(seen[0].data as string);
  assert.deepEqual(body, {
    purpose: 'POST_VIDEO',
    extension: 'gif',
    contentType: 'image/gif',
  });
});

test('creates a post and exposes GIF display separately from video delivery', async () => {
  let created: Awaited<ReturnType<SocialRestClient['createPost']>> | undefined;
  const seen = await capture(async () => {
    created = await new SocialRestClient('access-token').createPost('hello', [
      '11111111-1111-1111-1111-111111111111',
    ]);
  }, post);

  assert.equal(seen[0].url, '/api/posts');
  assert.ok(created);
  assert.equal(created.attachments[0].displayFormat, 'GIF');
  assert.equal(created.attachments[0].original.asset.deliveryProtocol, 'VIDEO');
  assert.equal(created.attachments[0].variants[0].asset.deliveryProtocol, 'HLS_CMAF');
});

test('updates profile media with explicit actions', async () => {
  const seen = await capture(
    () => new SocialRestClient('access-token').updateProfile({
      username: 'New Name',
      profilePicture: { action: 'SET', receiptId: 'r1' },
      profileBanner: { action: 'CLEAR' },
    }),
    user,
  );

  assert.equal(seen[0].url, '/api/users/me/profile');
  assert.equal(seen[0].method, 'patch');
  assert.deepEqual(JSON.parse(seen[0].data as string), {
    username: 'New Name',
    profilePicture: { action: 'SET', receiptId: 'r1' },
    profileBanner: { action: 'CLEAR' },
  });
});

test('normalizes failures to the status only', async () => {
  AXIOS_INSTANCE.defaults.adapter = (async (config: AxiosRequestConfig) => {
    void config;
    const error = new Error('Request failed with status code 409') as Error & {
      response: { status: number };
    };
    error.response = { status: 409 };
    throw error;
  }) as never;

  try {
    await assert.rejects(
      new SocialRestClient('access-token').getPost('missing'),
      (error: unknown) => {
        assert.ok(error instanceof SocialRestError);
        assert.equal(error.status, 409);
        assert.ok(!error.message.includes('missing'));
        return true;
      },
    );
  } finally {
    delete (AXIOS_INSTANCE.defaults as Record<string, unknown>).adapter;
  }
});

test('reads the upload receipt status with bearer auth', async () => {
  const receiptId = '11111111-1111-4111-8111-111111111111';
  const seen = await capture(
    () => new SocialRestClient('access-token').uploadReceiptStatus('access-token', receiptId),
    { receiptId, uploadKey: 'gif_1', status: 'READY', expiresAt: '2026-12-10T12:15:00Z' },
  );

  assert.equal(seen.length, 1);
  assert.equal(seen[0].url, `/api/upload-permissions/${receiptId}`);
  assert.equal(seen[0].method, 'get');
  assert.equal(
    (seen[0].headers as { get(name: string): unknown }).get('Authorization'),
    'Bearer access-token',
  );
});
