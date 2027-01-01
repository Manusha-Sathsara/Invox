/// <reference types="vite/client" />

const defaultOrigin =
  typeof window !== 'undefined' ? window.location.origin : 'http://localhost:5173'

const parsedScopes = import.meta.env.VITE_ASGARDEO_SCOPES
  ? (import.meta.env.VITE_ASGARDEO_SCOPES as string)
      .split(',')
      .map((scope) => scope.trim())
      .filter(Boolean)
  : ['openid', 'profile', 'email']

// Option A: React SPA strictly requests presentation scopes only.
// Roles and workspace permissions come from tenant-service's X-Workspace-Token.
export const asgardeoConfig = {
  baseUrl: import.meta.env.VITE_ASGARDEO_BASE_URL || 'https://api.asgardeo.io/t/invox',
  clientId: import.meta.env.VITE_ASGARDEO_CLIENT_ID || 'ngkzdr_MqLyTWSyjV6kh4xyB29wa',
  afterSignInUrl: import.meta.env.VITE_ASGARDEO_SIGN_IN_REDIRECT_URL || `${defaultOrigin}/callback`,
  afterSignOutUrl: import.meta.env.VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL || defaultOrigin,
  scope: parsedScopes,
}

// Dedicated elevation scopes requested strictly via /admin sign-in (never during normal customer login).
export const ADMIN_ELEVATION_SCOPES = [
  'openid',
  'profile',
  'email',
  'invox:admin:read',
  'invox:admin:manage',
] as const

// WSO2 APIM 4.7.0 Gateway base URL (no trailing slash).
export const API_GATEWAY_URL = (
  import.meta.env.VITE_API_BASE_URL || 'https://localhost:8243'
).replace(/\/+$/, '')

// Backwards-compatible alias until Phase 4 switches views to apiClient.ts.
export const API_BASE_URL = `${API_GATEWAY_URL}/api/v1/tenants`

export const SERVICE_API_URLS = {
  tenants: `${API_GATEWAY_URL}/api/v1/tenants`,
  admin: `${API_GATEWAY_URL}/api/v1/admin`,
  customers: `${API_GATEWAY_URL}/api/v1/customers`,
  products: `${API_GATEWAY_URL}/api/v1/products`,
  invoices: `${API_GATEWAY_URL}/api/v1/invoices`,
  payments: `${API_GATEWAY_URL}/api/v1/payments`,
  invoicePdf: `${API_GATEWAY_URL}/api/v1/invoice-pdf`,
  notifications: `${API_GATEWAY_URL}/api/v1/notifications`,
} as const
