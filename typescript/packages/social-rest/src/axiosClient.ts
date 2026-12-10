import Axios, { type AxiosRequestConfig } from 'axios';

// Browser requests use VITE_SOCIAL_API_URL; Node tests/e2e use SOCIAL_API_URL. Access JWTs are
// sent per request by the facade and are never logged by this module.
const baseURL: string =
  import.meta.env?.VITE_SOCIAL_API_URL ??
  (typeof process === 'undefined' ? undefined : process.env.SOCIAL_API_URL) ??
  'http://localhost:8100';

export const AXIOS_INSTANCE = Axios.create({ baseURL });

export const axiosClient = <T>(
  config: AxiosRequestConfig,
  options?: AxiosRequestConfig,
): Promise<T> => {
  return AXIOS_INSTANCE({ ...config, ...options }).then(({ data }) => data);
};
