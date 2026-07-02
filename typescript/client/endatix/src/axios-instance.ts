import Axios, { AxiosError, AxiosRequestConfig } from "axios";

/**
 * The shared Axios instance used by every generated hook.
 *
 * Consumers configure it at runtime without touching generated code:
 *
 * ```ts
 * import { AXIOS_INSTANCE } from "@endatix/api-client";
 *
 * AXIOS_INSTANCE.defaults.baseURL = "https://api.example.com";
 * AXIOS_INSTANCE.interceptors.request.use((config) => {
 *   config.headers.Authorization = `Bearer ${getToken()}`;
 *   return config;
 * });
 * ```
 */
export const AXIOS_INSTANCE = Axios.create();

/**
 * Custom Orval mutator: executes a request on the shared instance and
 * unwraps the response body. Supports react-query cancellation.
 */
export const customInstance = <T>(
  config: AxiosRequestConfig,
  options?: AxiosRequestConfig,
): Promise<T> => {
  const controller = new AbortController();
  const promise = AXIOS_INSTANCE({
    ...config,
    ...options,
    signal: controller.signal,
  }).then(({ data }) => data);

  // react-query calls .cancel() when a query is invalidated/unmounted.
  (promise as Promise<T> & { cancel: () => void }).cancel = () => {
    controller.abort();
  };

  return promise;
};

export type ErrorType<Error> = AxiosError<Error>;
export type BodyType<BodyData> = BodyData;
