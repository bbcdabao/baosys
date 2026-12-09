import axios, {
  type AxiosRequestConfig,
  type InternalAxiosRequestConfig,
} from "axios";
import {
  authVersion,
  AccountChangedError,
  type AuthVersion,
} from "./authCoordinator";
import type { ApiResponse } from "./api";

export class RequestError extends Error {
  readonly code?: string;
  readonly traceId?: string;

  constructor(
    message: string,
    readonly status?: number,
    details: Partial<Pick<ApiResponse<unknown>, "code" | "traceId">> = {},
  ) {
    super(message);
    this.name = "RequestError";
    this.code = details.code;
    this.traceId = details.traceId;
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function text(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() ? value : undefined;
}

function responseError(
  data: unknown,
  status: number | undefined,
  fallback: string,
): RequestError {
  const body = isRecord(data) ? data : {};
  const code = text(body.code);
  return new RequestError(text(body.message) ?? fallback, status, {
    code: code === "SUCCESS" ? undefined : code,
    traceId: text(body.traceId),
  });
}

export function reportFailure(error: unknown): never {
  if (!axios.isAxiosError<unknown>(error)) throw error;
  throw responseError(
    error.response?.data,
    error.response?.status,
    error.response?.status === 401
      ? "Invalid credentials or expired session. Please sign in again."
      : error.response?.status === 403
        ? "Request denied. Check your permissions or refresh and try again."
        : error.code === "ECONNABORTED" || error.code === "ETIMEDOUT"
          ? "Request timed out. Please try again."
          : "Service is temporarily unavailable. Please try again later.",
  );
}

type CsrfResponse =
  | { enabled: false }
  | { enabled?: true; headerName: string; token: string };
type VersionedConfig = InternalAxiosRequestConfig & {
  authVersion?: AuthVersion;
  requestGeneration?: number;
  retried?: boolean;
};
export type RequestOptions = {
  csrfPath: string;
  /** Optional CSRF endpoint for authClient requests (e.g. Manager's gateway when called from another subsystem). Defaults to csrfPath. */
  authCsrfPath?: string;
  authPrefix?: string;
  recoverSession: (
    sent: AuthVersion,
    assertActive: () => void,
  ) => Promise<void>;
};

/**
 * Each application owns its CSRF endpoint and recovery policy; retry and account checks are shared.
 */
export function createRequests(options: RequestOptions) {
  const defaults = {
    baseURL: "/",
    timeout: 10_000,
    withCredentials: true,
    headers: { "Content-Type": "application/json" },
  };
  const client = axios.create(defaults);
  const authClient = axios.create(defaults);
  let generation = 0;
  const assertCurrent = (config: VersionedConfig): void => {
    if (
      config.requestGeneration !== generation ||
      config.authVersion?.accountEpoch !== authVersion().accountEpoch
    )
      throw new AccountChangedError();
  };
  const csrfPromises = new Map<string, Promise<CsrfResponse>>();
  async function prepareCsrf(
    config: InternalAxiosRequestConfig,
    endpoint: string,
  ) {
    if (
      !["GET", "HEAD", "OPTIONS", "TRACE"].includes(
        config.method?.toUpperCase() || "GET",
      )
    ) {
      let pending = csrfPromises.get(endpoint);
      if (!pending) {
        pending = axios
          .get<CsrfResponse>(endpoint, {
            withCredentials: true,
            timeout: 10_000,
          })
          .then((response) => response.data)
          .finally(() => {
            csrfPromises.delete(endpoint);
          });
        csrfPromises.set(endpoint, pending);
      }
      const csrf = await pending;
      if (csrf.enabled !== false)
        config.headers.set(csrf.headerName, csrf.token);
    }
    return config;
  }
  authClient.interceptors.request.use((config) =>
    prepareCsrf(config, options.authCsrfPath ?? options.csrfPath),
  );
  client.interceptors.request.use(async (config: VersionedConfig) => {
    config.authVersion ??= authVersion();
    assertCurrent(config);
    try {
      await prepareCsrf(config, options.csrfPath);
    } catch (error) {
      assertCurrent(config);
      throw error;
    }
    assertCurrent(config);
    return config;
  });
  client.interceptors.response.use(
    (response) => {
      assertCurrent(response.config as VersionedConfig);
      return response;
    },
    async (error: unknown) => {
      if (!axios.isAxiosError<unknown>(error)) throw error;
      const config = error.config as VersionedConfig | undefined;
      // CSRF failures carry the standalone token request's config, not this business request.
      if (config?.requestGeneration !== undefined) assertCurrent(config);
      if (
        error.response?.status !== 401 ||
        (options.authPrefix && config?.url?.startsWith(options.authPrefix))
      )
        throw error;
      if (!config || config.retried || !config.authVersion) throw error;
      config.retried = true;
      const sent = config.authVersion;
      await options.recoverSession(sent, () => {
        if (config.requestGeneration !== generation)
          throw new AccountChangedError();
      });
      assertCurrent(config);
      config.authVersion = authVersion();
      return client.request(config);
    },
  );
  async function perform<T>(
    config: AxiosRequestConfig,
    authentication = false,
  ): Promise<T> {
    try {
      const versioned = { ...config, requestGeneration: generation };
      const response = await (
        authentication ? authClient : client
      ).request<unknown>(versioned);
      const body = response.data;
      if (
        !isRecord(body) ||
        typeof body.code !== "string" ||
        (body.code === "SUCCESS" && !("data" in body))
      ) {
        throw responseError(body, response.status, "Invalid server response format.");
      }
      if (body.code !== "SUCCESS")
        throw responseError(body, response.status, "Request failed.");
      return body.data as T;
    } catch (error) {
      if (authentication) throw error;
      return reportFailure(error);
    }
  }
  return {
    // Rechecking identity also invalidates pending requests when cookies change on another port.
    invalidate: () => {
      generation++;
    },
    perform,
    get: <T>(url: string, params?: Record<string, unknown>) =>
      perform<T>({ method: "GET", url, params }),
    post: <T, D>(url: string, data: D, config?: AxiosRequestConfig) =>
      perform<T>({ ...config, method: "POST", url, data }),
    put: <T, D>(url: string, data: D) =>
      perform<T>({ method: "PUT", url, data }),
    remove: <T>(url: string) => perform<T>({ method: "DELETE", url }),
  };
}
