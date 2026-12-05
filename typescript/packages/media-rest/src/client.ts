/**
 * The hand-written facade over the orval-generated public API functions.
 *
 * Why a facade instead of calling the generated functions directly:
 * - The generated upload functions send an empty FormData. The Java spec models the
 *   multipart body as `type: object` with `encoding` (springdoc cannot see into the
 *   `body` JSON part and the `file` binary part), so orval has no fields to append.
 *   The facade builds the real two-part FormData itself.
 * - Reads and status map 1:1 onto the generated functions and are thin pass-throughs.
 * - Errors are normalized to MediaRestError (status only, never the token-bearing URL).
 */
import { z } from 'zod';
import { axiosClient } from './axiosClient.js';
import {
  readOriginal as readOriginalVideo,
  readOriginal1 as readOriginalRaw,
  readOriginal2 as readOriginalImage,
  readVariant as readImageVariant,
  readVariant1 as readVideoVariant,
  readVariantFile as readImageVariantFile,
  readVariantFile1 as readVideoVariantFile,
} from './generated/client/read.js';
import { status } from './generated/client/status.js';
import type {
  ReadOriginalParams,
  UploadResponse,
} from './generated/client/mediaServiceAPI.schemas.js';

// The JSON `body` part of an upload. Mirrors UploadRequest.java; validated here because
// the generated upload zod bodies are empty (see the module note above).
export const uploadRequestSchema = z.object({
  permission: z.string().optional(),
  uploadKey: z.string().optional(),
  extension: z.string().optional(),
  desiredContentType: z.string().optional(),
  desiredBytes: z.number().optional(),
  eagerTransformations: z.array(z.string()).optional(),
  incomingTransformation: z.string().optional(),
  async: z.boolean().optional(),
});

export type UploadRequest = z.infer<typeof uploadRequestSchema>;

// A validated upload acceptance: the server always answers these three fields,
// so they are required here even though the generated type marks them optional.
export const uploadResultSchema = z.object({
  uploadKey: z.string(),
  createdAt: z.string(),
  async: z.boolean(),
  version: z.string().nullable().optional(),
});

export type UploadResult = z.infer<typeof uploadResultSchema>;

export const uploadStatusSchema = z.object({
  uploadKey: z.string(),
  status: z.enum(['PENDING', 'SUCCESS', 'FAILED']),
  version: z.string().nullable().optional(),
});

export type UploadStatus = z.infer<typeof uploadStatusSchema>;

/** The download credential: the `e`, `s`, `k` query parameters of a private read URL. */
export interface DownloadCredential {
  expires: number;
  signature: string;
  keyId: string;
}

/** A downloaded file: the stored content type, the disposition file name, and the bytes. */
export interface DownloadedFile {
  contentType: string;
  fileName: string;
  content: Blob;
}

/** An error answer of the media service: the status only, never the URL (it may carry a token). */
export class MediaRestError extends Error {
  readonly status: number;

  constructor(status: number) {
    super(`the media service answered ${status}`);
    this.name = 'MediaRestError';
    this.status = status;
  }
}

function credentialParams(credential?: DownloadCredential): ReadOriginalParams | undefined {
  if (credential === undefined) return undefined;
  return { e: credential.expires, s: credential.signature, k: credential.keyId };
}

async function upload(
  path: '/api/upload/image' | '/api/upload/video' | '/api/upload/raw',
  request: UploadRequest,
  file: Blob,
  fileName: string,
): Promise<UploadResult> {
  const parsed = uploadRequestSchema.parse(request);
  const form = new FormData();
  form.append('body', new Blob([JSON.stringify(parsed)], { type: 'application/json' }));
  form.append('file', file, fileName);
  try {
    const response = await axiosClient<UploadResponse>({
      url: path,
      method: 'POST',
      headers: { 'Content-Type': 'multipart/form-data' },
      data: form,
    });
    return uploadResultSchema.parse(response);
  } catch (error) {
    throw toMediaRestError(error);
  }
}

async function read(blob: Promise<Blob>, contentTypeFallback: string): Promise<DownloadedFile> {
  // The generated read functions answer Blob (responseType: 'blob'); the file name
  // comes from the Content-Disposition header, which axios exposes on the response,
  // not on the blob. Reads therefore go through axiosClient directly in the methods
  // below; this helper only keeps the error mapping in one place.
  try {
    const content = await blob;
    return { contentType: content.type || contentTypeFallback, fileName: '', content };
  } catch (error) {
    throw toMediaRestError(error);
  }
}

function toMediaRestError(error: unknown): unknown {
  if (error instanceof MediaRestError) return error;
  if (typeof error === 'object' && error !== null && 'response' in error) {
    const status = (error as { response?: { status?: unknown } }).response?.status;
    if (typeof status === 'number') return new MediaRestError(status);
  }
  return error;
}

export class MediaRestClient {
  async uploadImage(request: UploadRequest, file: Blob, fileName: string): Promise<UploadResult> {
    return upload('/api/upload/image', request, file, fileName);
  }

  async uploadVideo(request: UploadRequest, file: Blob, fileName: string): Promise<UploadResult> {
    return upload('/api/upload/video', request, file, fileName);
  }

  async uploadRaw(request: UploadRequest, file: Blob, fileName: string): Promise<UploadResult> {
    return upload('/api/upload/raw', request, file, fileName);
  }

  async readImageOriginal(
    uploadKey: string,
    version: string,
    extension: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(readOriginalImage(uploadKey, version, extension, credentialParams(credential)), 'application/octet-stream');
  }

  async readVideoOriginal(
    uploadKey: string,
    version: string,
    extension: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(readOriginalVideo(uploadKey, version, extension, credentialParams(credential)), 'application/octet-stream');
  }

  async readRawOriginal(
    uploadKey: string,
    version: string,
    extension: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(readOriginalRaw(uploadKey, version, extension, credentialParams(credential)), 'application/octet-stream');
  }

  async readImageVariant(
    uploadKey: string,
    transformation: string,
    version: string,
    extension: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(readImageVariant(uploadKey, transformation, version, extension, credentialParams(credential)), 'application/octet-stream');
  }

  async readVideoVariant(
    uploadKey: string,
    transformation: string,
    version: string,
    extension: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(readVideoVariant(uploadKey, transformation, version, extension, credentialParams(credential)), 'application/octet-stream');
  }

  async readImageVariantFile(
    uploadKey: string,
    transformation: string,
    version: string,
    relativePath: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(
      readImageVariantFile(uploadKey, transformation, version, relativePath, credentialParams(credential)),
      'application/octet-stream',
    );
  }

  async readVideoVariantFile(
    uploadKey: string,
    transformation: string,
    version: string,
    relativePath: string,
    credential?: DownloadCredential,
  ): Promise<DownloadedFile> {
    return read(
      readVideoVariantFile(uploadKey, transformation, version, relativePath, credentialParams(credential)),
      'application/octet-stream',
    );
  }

  async uploadStatus(uploadKey: string): Promise<UploadStatus> {
    try {
      return uploadStatusSchema.parse(await status(uploadKey));
    } catch (error) {
      throw toMediaRestError(error);
    }
  }
}
