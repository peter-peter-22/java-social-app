import Axios, { type AxiosRequestConfig } from 'axios';

// The API base URL, resolved in order: the Vite-injected `VITE_MEDIA_API_URL` (browser
// bundle), `MEDIA_API_URL` (Node: unit tests, e2e), localhost as the last resort.
const baseURL: string =
  import.meta.env?.VITE_MEDIA_API_URL ??
  (typeof process === 'undefined' ? undefined : process.env.MEDIA_API_URL) ??
  'http://localhost:8090';

// The single axios instance of the media REST client. Token-bearing read URLs
// (`e`, `s`, `k` query parameters) must never be logged: this module installs no
// logging interceptors, and error paths must carry the status only (see
// MediaRestError), never the URL.
export const AXIOS_INSTANCE = Axios.create({
  baseURL,
});

export const axiosClient = <T>(
  config: AxiosRequestConfig,
  options?: AxiosRequestConfig,
): Promise<T> => {
  const promise = AXIOS_INSTANCE({
    ...config,
    ...options,
  }).then(({ data }) => data);

  return promise;
};
