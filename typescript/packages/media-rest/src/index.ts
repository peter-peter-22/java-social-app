/**
 * The public surface of @social-app/media-rest: the hand-written facade, its credential
 * and result types, and the zod schemas for the upload boundary. The orval-generated
 * functions (`./generated/**`) are an implementation detail: their positional names
 * (`readOriginal`, `readOriginal1`, ...) are unstable across regenerations, so consumers
 * must not import them directly.
 */
export {
  MediaRestClient,
  MediaRestError,
  uploadRequestSchema,
  uploadResultSchema,
  uploadStatusSchema,
  type UploadRequest,
  type UploadResult,
  type UploadStatus,
  type DownloadCredential,
  type DownloadedFile,
} from './client.js';
export { AXIOS_INSTANCE, axiosClient } from './axiosClient.js';
