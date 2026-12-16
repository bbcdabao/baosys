import axios, { type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import { authVersion, AccountChangedError, type AuthVersion } from './authCoordinator'
import type { ApiResponse } from './api'

export type RequestErrorDetails = Partial<Pick<ApiResponse<unknown>, 'code' | 'traceId'>> & {
  fromServer?: boolean
}

export class RequestError extends Error {
  readonly code?: string
  readonly traceId?: string
  readonly fromServer: boolean

  constructor(
    message: string,
    readonly status?: number,
    details: RequestErrorDetails = {}
  ) {
    super(message)
    this.name = 'RequestError'
    this.code = details.code
    this.traceId = details.traceId
    this.fromServer = details.fromServer ?? false
  }
}

export class UnauthorizedRequestError extends RequestError {
  static readonly defaultMessage = 'Invalid credentials or expired session. Please sign in again.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? UnauthorizedRequestError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'UnauthorizedRequestError'
  }
}

export class ForbiddenRequestError extends RequestError {
  static readonly defaultMessage =
    'Request denied. Check your permissions or refresh and try again.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? ForbiddenRequestError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'ForbiddenRequestError'
  }
}

export class RequestTimeoutError extends RequestError {
  static readonly defaultMessage = 'Request timed out. Please try again.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? RequestTimeoutError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'RequestTimeoutError'
  }
}

export class ServiceUnavailableError extends RequestError {
  static readonly defaultMessage = 'Service is temporarily unavailable. Please try again later.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? ServiceUnavailableError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'ServiceUnavailableError'
  }
}

export class InvalidResponseError extends RequestError {
  static readonly defaultMessage = 'Invalid server response format.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? InvalidResponseError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'InvalidResponseError'
  }
}

export class RequestFailedError extends RequestError {
  static readonly defaultMessage = 'Request failed.'

  constructor(message?: string, status?: number, details: RequestErrorDetails = {}) {
    super(message ?? RequestFailedError.defaultMessage, status, {
      ...details,
      fromServer: details.fromServer ?? message !== undefined
    })
    this.name = 'RequestFailedError'
  }
}

type RequestErrorConstructor = new (
  message?: string,
  status?: number,
  details?: RequestErrorDetails
) => RequestError

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value : undefined
}

function responseError(
  data: unknown,
  status: number | undefined,
  ErrorClass: RequestErrorConstructor
): RequestError {
  const body = isRecord(data) ? data : {}
  const code = text(body.code)
  const serverMessage = text(body.message)
  return new ErrorClass(serverMessage, status, {
    code: code === 'SUCCESS' ? undefined : code,
    traceId: text(body.traceId),
    fromServer: serverMessage !== undefined
  })
}

export function reportFailure(error: unknown): never {
  if (!axios.isAxiosError<unknown>(error)) throw error
  const status = error.response?.status
  const ErrorClass: RequestErrorConstructor =
    status === 401
      ? UnauthorizedRequestError
      : status === 403
        ? ForbiddenRequestError
        : error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT'
          ? RequestTimeoutError
          : ServiceUnavailableError
  throw responseError(error.response?.data, status, ErrorClass)
}

export const DEFAULT_CSRF_PATH = '/api/baosys-manager/v1/browser-auth/csrf'

export type CsrfMode = boolean | 'auto'

type CsrfResponse = { enabled: false } | { enabled?: true; headerName: string; token: string }
type VersionedConfig = InternalAxiosRequestConfig & {
  authVersion?: AuthVersion
  requestGeneration?: number
  retried?: boolean
}
export type RequestOptions = {
  /** Shared CSRF token endpoint issued by Manager. Defaults to `/api/baosys-manager/v1/browser-auth/csrf`. */
  csrfPath?: string
  /**
   * Controls client-side CSRF token fetching:
   * - `false`: skip all CSRF requests (useful for local development when backend CSRF is off).
   * - `true`: always fetch CSRF token before mutating requests without caching `{ enabled: false }`.
   * - `'auto'` (default): probe once per endpoint and skip subsequent fetches when the server reports `{ enabled: false }`.
   * When omitted, falls back to `import.meta.env.VITE_CSRF_ENABLED` (`'false'`/`'0'`/`'off'`, `'true'`/`'1'`/`'on'`, otherwise `'auto'`).
   */
  csrfEnabled?: CsrfMode
  authPrefix?: string
  recoverSession: (sent: AuthVersion, assertActive: () => void) => Promise<void>
}

function parseCsrfMode(value: unknown): CsrfMode {
  if (typeof value === 'boolean') return value
  if (typeof value !== 'string') return 'auto'
  const normalized = value.trim().toLowerCase()
  if (normalized === 'false' || normalized === '0' || normalized === 'off') return false
  if (normalized === 'true' || normalized === '1' || normalized === 'on') return true
  return 'auto'
}

function readEnvCsrfMode(): CsrfMode {
  const raw =
    typeof import.meta !== 'undefined' && import.meta.env
      ? import.meta.env.VITE_CSRF_ENABLED
      : undefined
  return parseCsrfMode(raw)
}

/**
 * Each application owns its CSRF endpoint and recovery policy; retry and account checks are shared.
 */
export function createRequests(options: RequestOptions) {
  const defaults = {
    baseURL: '/',
    timeout: 10_000,
    withCredentials: true,
    headers: { 'Content-Type': 'application/json' }
  }
  const client = axios.create(defaults)
  const authClient = axios.create(defaults)
  let generation = 0
  const assertCurrent = (config: VersionedConfig): void => {
    if (
      config.requestGeneration !== generation ||
      config.authVersion?.accountEpoch !== authVersion().accountEpoch
    )
      throw new AccountChangedError()
  }
  const csrfPath = options.csrfPath ?? DEFAULT_CSRF_PATH
  const csrfMode = options.csrfEnabled ?? readEnvCsrfMode()
  const csrfPromises = new Map<string, Promise<CsrfResponse>>()
  const disabledCsrfEndpoints = new Set<string>()
  async function prepareCsrf(config: InternalAxiosRequestConfig, endpoint: string) {
    if (csrfMode === false || disabledCsrfEndpoints.has(endpoint)) return config
    if (!['GET', 'HEAD', 'OPTIONS', 'TRACE'].includes(config.method?.toUpperCase() || 'GET')) {
      let pending = csrfPromises.get(endpoint)
      if (!pending) {
        pending = axios
          .get<CsrfResponse>(endpoint, {
            withCredentials: true,
            timeout: 10_000
          })
          .then((response) => response.data)
          .finally(() => {
            csrfPromises.delete(endpoint)
          })
        csrfPromises.set(endpoint, pending)
      }
      const csrf = await pending
      if (isRecord(csrf) && csrf.enabled === false) {
        if (csrfMode === 'auto') disabledCsrfEndpoints.add(endpoint)
      } else {
        config.headers.set(csrf.headerName, csrf.token)
      }
    }
    return config
  }
  authClient.interceptors.request.use((config) => prepareCsrf(config, csrfPath))
  client.interceptors.request.use(async (config: VersionedConfig) => {
    config.authVersion ??= authVersion()
    assertCurrent(config)
    try {
      await prepareCsrf(config, csrfPath)
    } catch (error) {
      assertCurrent(config)
      throw error
    }
    assertCurrent(config)
    return config
  })
  client.interceptors.response.use(
    (response) => {
      assertCurrent(response.config as VersionedConfig)
      return response
    },
    async (error: unknown) => {
      if (!axios.isAxiosError<unknown>(error)) throw error
      const config = error.config as VersionedConfig | undefined
      // CSRF failures carry the standalone token request's config, not this business request.
      if (config?.requestGeneration !== undefined) assertCurrent(config)
      if (
        error.response?.status !== 401 ||
        (options.authPrefix && config?.url?.startsWith(options.authPrefix))
      )
        throw error
      if (!config || config.retried || !config.authVersion) throw error
      config.retried = true
      const sent = config.authVersion
      await options.recoverSession(sent, () => {
        if (config.requestGeneration !== generation) throw new AccountChangedError()
      })
      assertCurrent(config)
      config.authVersion = authVersion()
      return client.request(config)
    }
  )
  async function perform<T>(config: AxiosRequestConfig, authentication = false): Promise<T> {
    try {
      const versioned = { ...config, requestGeneration: generation }
      const response = await (authentication ? authClient : client).request<unknown>(versioned)
      const body = response.data
      if (
        !isRecord(body) ||
        typeof body.code !== 'string' ||
        (body.code === 'SUCCESS' && !('data' in body))
      ) {
        throw responseError(body, response.status, InvalidResponseError)
      }
      if (body.code !== 'SUCCESS') throw responseError(body, response.status, RequestFailedError)
      return body.data as T
    } catch (error) {
      if (authentication) throw error
      return reportFailure(error)
    }
  }
  return {
    // Rechecking identity also invalidates pending requests when cookies change on another port.
    invalidate: () => {
      generation++
    },
    perform,
    get: <T>(url: string, params?: Record<string, unknown>) =>
      perform<T>({ method: 'GET', url, params }),
    post: <T, D>(url: string, data: D, config?: AxiosRequestConfig) =>
      perform<T>({ ...config, method: 'POST', url, data }),
    put: <T, D>(url: string, data: D) => perform<T>({ method: 'PUT', url, data }),
    remove: <T>(url: string) => perform<T>({ method: 'DELETE', url })
  }
}
