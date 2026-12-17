/**
 * The hand-written facade over the generated social public API. It pins authentication, normalizes
 * errors to status-only failures, and exposes stable attachment display types. The generated
 * functions are an implementation detail; consumers use `SocialRestClient` and the exported types.
 */
import type { AxiosRequestConfig } from 'axios';
import { z } from 'zod';
import { axiosClient } from './axiosClient.js';
import { create as createPost, read as readPost } from './generated/client/posts.js';
import { readUser, updateProfile } from './generated/client/users.js';
import { issue as issueUploadPermission } from './generated/client/upload-permissions.js';

export type UploadPurpose = 'POST_IMAGE' | 'POST_VIDEO' | 'PROFILE_PICTURE' | 'PROFILE_BANNER';
export type DisplayFormat = 'IMAGE' | 'VIDEO' | 'GIF';
export type DeliveryProtocol = 'IMAGE' | 'VIDEO' | 'HLS_CMAF';
export type MediaKind = 'IMAGE' | 'VIDEO';
export type ProfileMediaAction = 'KEEP' | 'SET' | 'CLEAR';

export interface UploadPermissionRequest {
  purpose: UploadPurpose;
  extension: string;
  contentType: string;
}

export interface UploadRequirements {
  kind: MediaKind;
  extension: string;
  contentType: string;
  maxBytes: number;
  incomingTransformation: string;
  eagerTransformations: string[];
  async: boolean;
}

/** The one-time media permission token and the social receipt used when publishing. */
export interface IssuedUploadPermission {
  receiptId: string;
  uploadKey: string;
  permission: string;
  expiresAt: string;
  upload: UploadRequirements;
}

export interface MediaMetadata {
  kind: MediaKind;
  width: number;
  height: number;
  durationMs: number | null;
}

export interface MediaAsset {
  version: string;
  deliveryProtocol: DeliveryProtocol;
  contentType: string;
  extension: string;
  metadata: MediaMetadata;
}

export interface TransformationReference {
  name: string;
  versionId: string;
}

export interface MediaVariant {
  transformationName: string;
  transformationVersionId: string;
  asset: MediaAsset;
}

/**
 * One complete attached upload. `displayFormat=GIF` is presentation: the delivery protocol remains
 * VIDEO/HLS_CMAF and the future displayer must not infer GIF behavior from the protocol.
 */
export interface MediaAttachment {
  uploadKey: string;
  displayFormat: DisplayFormat;
  original: {
    asset: MediaAsset;
    sourceTransformation: TransformationReference | null;
  };
  variants: MediaVariant[];
}

export interface SocialUser {
  id: string;
  handle: string;
  username: string;
  bio: string | null;
  profilePicture: MediaAttachment | null;
  profileBanner: MediaAttachment | null;
}

export interface SocialPost {
  id: string;
  kind: string;
  text: string;
  author: SocialUser;
  replyToId: string | null;
  rootId: string | null;
  quotedPostId: string | null;
  createdAt: string;
  attachments: MediaAttachment[];
}

export interface ProfileMediaChange {
  action: ProfileMediaAction;
  receiptId?: string;
}

export interface UpdateProfileRequest {
  username?: string;
  profilePicture?: ProfileMediaChange;
  profileBanner?: ProfileMediaChange;
}

const metadataSchema: z.ZodType<MediaMetadata> = z.object({
  kind: z.enum(['IMAGE', 'VIDEO']),
  width: z.number(),
  height: z.number(),
  durationMs: z.number().nullable().optional().transform((value) => value ?? null),
});

const assetSchema: z.ZodType<MediaAsset> = z.object({
  version: z.string(),
  deliveryProtocol: z.enum(['IMAGE', 'VIDEO', 'HLS_CMAF']),
  contentType: z.string(),
  extension: z.string(),
  metadata: metadataSchema,
});

const transformationSchema = z.object({
  name: z.string(),
  versionId: z.string(),
});

const variantSchema: z.ZodType<MediaVariant> = z.object({
  transformationName: z.string(),
  transformationVersionId: z.string(),
  asset: assetSchema,
});

export const attachmentSchema: z.ZodType<MediaAttachment> = z.object({
  uploadKey: z.string(),
  displayFormat: z.enum(['IMAGE', 'VIDEO', 'GIF']),
  original: z.object({
    asset: assetSchema,
    sourceTransformation: transformationSchema.nullable().optional().transform((value) => value ?? null),
  }),
  variants: z.array(variantSchema),
});

export const userSchema: z.ZodType<SocialUser> = z.object({
  id: z.string(),
  handle: z.string(),
  username: z.string(),
  bio: z.string().nullable().optional().transform((value) => value ?? null),
  profilePicture: attachmentSchema.nullable().optional().transform((value) => value ?? null),
  profileBanner: attachmentSchema.nullable().optional().transform((value) => value ?? null),
});

export const postSchema: z.ZodType<SocialPost> = z.object({
  id: z.string(),
  kind: z.string(),
  text: z.string(),
  author: userSchema,
  replyToId: z.string().nullable().optional().transform((value) => value ?? null),
  rootId: z.string().nullable().optional().transform((value) => value ?? null),
  quotedPostId: z.string().nullable().optional().transform((value) => value ?? null),
  createdAt: z.string(),
  attachments: z.array(attachmentSchema),
});

const requirementsSchema: z.ZodType<UploadRequirements> = z.object({
  kind: z.enum(['IMAGE', 'VIDEO']),
  extension: z.string(),
  contentType: z.string(),
  maxBytes: z.number(),
  incomingTransformation: z.string(),
  eagerTransformations: z.array(z.string()),
  async: z.boolean(),
});

export const issuedPermissionSchema: z.ZodType<IssuedUploadPermission> = z.object({
  receiptId: z.uuid(),
  uploadKey: z.string(),
  permission: z.string(),
  expiresAt: z.string(),
  upload: requirementsSchema,
});

export interface UploadReceiptStatus {
  receiptId: string;
  uploadKey: string;
  status: 'ISSUED' | 'READY' | 'CONFIRMED' | 'FAILED';
  expiresAt: string;
}

export const uploadReceiptStatusSchema: z.ZodType<UploadReceiptStatus> = z.object({
  receiptId: z.uuid(),
  uploadKey: z.string(),
  status: z.enum(['ISSUED', 'READY', 'CONFIRMED', 'FAILED']),
  expiresAt: z.string(),
});

/** A social API failure. Only the status is retained; tokens and response bodies are never logged. */
export class SocialRestError extends Error {
  readonly status: number;

  constructor(status: number) {
    super(`the social service answered ${status}`);
    this.name = 'SocialRestError';
    this.status = status;
  }
}

function toSocialRestError(error: unknown): unknown {
  if (error instanceof SocialRestError) return error;
  if (typeof error === 'object' && error !== null && 'response' in error) {
    const status = (error as { response?: { status?: unknown } }).response?.status;
    if (typeof status === 'number') return new SocialRestError(status);
  }
  return error;
}

async function invoke<T>(call: () => Promise<unknown>, schema: z.ZodType<T>): Promise<T> {
  try {
    return schema.parse(await call());
  } catch (error) {
    throw toSocialRestError(error);
  }
}

/**
 * The social API facade. The access token is supplied once at construction and attached to every
 * request. Construct a new client after refreshing the token.
 */
export class SocialRestClient {
  private readonly accessToken: string;

  constructor(accessToken: string) {
    if (accessToken.trim().length === 0) throw new Error('an access token is required');
    this.accessToken = accessToken;
  }

  private options(): AxiosRequestConfig {
    return { headers: { Authorization: `Bearer ${this.accessToken}` } };
  }

  /** Issues a social receipt and the one-time media upload permission for a post/profile file. */
  requestUploadPermission(request: UploadPermissionRequest): Promise<IssuedUploadPermission> {
    return invoke(
      () => issueUploadPermission(request, this.options()),
      issuedPermissionSchema,
    );
  }

  /** Reads the authenticated user's upload receipt status from the social API. */
  uploadReceiptStatus(accessToken: string, receiptId: string): Promise<UploadReceiptStatus> {
    return invoke(
      () => axiosClient({
        url: `/api/upload-permissions/${receiptId}`,
        method: 'GET',
        headers: { Authorization: `Bearer ${accessToken}` },
      }),
      uploadReceiptStatusSchema,
    );
  }

  /** Creates a post; receipt ids are in display order. */
  createPost(text: string, attachmentReceiptIds: string[] = []): Promise<SocialPost> {
    return invoke(
      () => createPost({ text, attachmentReceiptIds }, this.options()),
      postSchema,
    );
  }

  getPost(id: string): Promise<SocialPost> {
    return invoke(() => readPost(id, this.options()), postSchema);
  }

  getUser(handle: string): Promise<SocialUser> {
    return invoke(() => readUser(handle, this.options()), userSchema);
  }

  /** Updates the caller's display name and profile media atomically. */
  updateProfile(request: UpdateProfileRequest): Promise<SocialUser> {
    return invoke(() => updateProfile(request, this.options()), userSchema);
  }
}


