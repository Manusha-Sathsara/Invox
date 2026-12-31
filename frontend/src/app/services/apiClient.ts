import { SERVICE_API_URLS } from '../config/asgardeoConfig'
import { newIdempotencyKey } from '../lib/format'

export interface ProblemDetailPayload {
  title?: string
  status?: number
  detail?: string
  errorCode?: string
  correlationId?: string
  errors?: Record<string, string>
}

export class ApiError extends Error {
  status: number
  detail: string
  errorCode?: string
  correlationId?: string
  fieldErrors?: Record<string, string>

  constructor(status: number, payload: ProblemDetailPayload | null, fallback: string) {
    const message = payload?.detail || payload?.title || fallback
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.detail = message
    this.errorCode = payload?.errorCode
    this.correlationId = payload?.correlationId
    this.fieldErrors = payload?.errors
  }
}

interface AuthBindings {
  getAccessToken: () => Promise<string>
  getWorkspaceToken: () => Promise<string>
  refreshWorkspaceToken?: () => Promise<string>
}

let bindings: AuthBindings = {
  getAccessToken: async () => sessionStorage.getItem('invox_token') || '',
  getWorkspaceToken: async () => sessionStorage.getItem('invox_workspace_token') || '',
}

export function configureApiAuth(next: AuthBindings) {
  bindings = next
}

export type ServiceKey = keyof typeof SERVICE_API_URLS

export interface RequestOptions extends Omit<RequestInit, 'headers'> {
  service: ServiceKey
  path?: string
  headers?: Record<string, string>
  identityOnly?: boolean
  idempotencyKey?: string
  rawResponse?: boolean
  retried?: boolean
}

export async function apiRequest<T>(options: RequestOptions): Promise<T> {
  const {
    service,
    path = '',
    headers = {},
    identityOnly = false,
    idempotencyKey,
    rawResponse = false,
    retried = false,
    ...rest
  } = options

  const base = SERVICE_API_URLS[service]
  const normalizedPath = path ? (path.startsWith('/') ? path : `/${path}`) : ''
  const url = `${base}${normalizedPath}`

  const requestHeaders: Record<string, string> = {
    Accept: rawResponse ? '*/*' : 'application/json',
    'X-Correlation-Id': headers['X-Correlation-Id'] || newIdempotencyKey(),
    ...headers,
  }

  if (rest.body && typeof rest.body === 'string' && !requestHeaders['Content-Type']) {
    requestHeaders['Content-Type'] = 'application/json'
  }

  const accessToken = await bindings.getAccessToken()
  if (accessToken) {
    requestHeaders.Authorization = `Bearer ${accessToken}`
  }

  if (!identityOnly) {
    const wsToken = await bindings.getWorkspaceToken()
    if (wsToken) {
      requestHeaders['X-Workspace-Token'] = wsToken
    }
  }

  if (idempotencyKey) {
    requestHeaders['Idempotency-Key'] = idempotencyKey
  }

  let response: Response
  try {
    response = await fetch(url, { ...rest, headers: requestHeaders })
  } catch {
    throw new ApiError(0, null, 'Gateway unreachable. Check that APIM and backend services are running.')
  }

  // Refresh X-Workspace-Token once on 401 for tenant-scoped requests
  if (
    response.status === 401 &&
    !identityOnly &&
    !retried &&
    bindings.refreshWorkspaceToken
  ) {
    const refreshed = await bindings.refreshWorkspaceToken()
    if (refreshed) {
      return apiRequest<T>({ ...options, retried: true })
    }
  }

  if (rawResponse) {
    if (!response.ok && response.status !== 304) {
      const errBody = (await response.json().catch(() => null)) as ProblemDetailPayload | null
      throw new ApiError(response.status, errBody, `Request failed (${response.status})`)
    }
    return response as unknown as T
  }

  if (response.status === 204) {
    return undefined as T
  }

  if (!response.ok) {
    const errBody = (await response.json().catch(() => null)) as ProblemDetailPayload | null
    throw new ApiError(response.status, errBody, `Request failed (${response.status})`)
  }

  const contentType = response.headers.get('content-type') || ''
  if (!contentType.includes('json')) {
    return undefined as T
  }
  return (await response.json()) as T
}

export function toQueryString(params: Record<string, string | number | boolean | undefined | null>): string {
  const sp = new URLSearchParams()
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') {
      sp.set(k, String(v))
    }
  })
  const str = sp.toString()
  return str ? `?${str}` : ''
}
