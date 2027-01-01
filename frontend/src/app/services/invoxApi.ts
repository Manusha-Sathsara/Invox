import { apiRequest, toQueryString } from './apiClient'
import type {
  AdminAuditLog,
  AdminTenantSummary,
  AnalyticsRange,
  AnalyticsSummary,
  AuditLogResponse,
  AuditVisibility,
  ContextTokenResponse,
  Customer,
  EmailLogEntry,
  IdentityProfile,
  InvitationResponse,
  Invoice,
  InvoiceItem,
  InvoiceStatus,
  MemberResponse,
  MemberStatus,
  PageResponse,
  Payment,
  PaymentMethod,
  PdfJob,
  PlatformOverview,
  Product,
  TenantStatus,
  WorkspaceDetail,
  WorkspaceRole,
  WorkspaceSummary,
} from '../types'

// ─── Workspaces, RBAC & Audit Log (tenant-service :8081) ─────────────────────

export const tenantApi = {
  getMe: () =>
    apiRequest<IdentityProfile>({
      service: 'tenants',
      path: '/me',
      identityOnly: true,
    }),

  createWorkspace: (payload: {
    name: string
    slug: string
    currency: string
    defaultTaxRate?: number
    invoicePrefix?: string
    paymentTermsDays?: number
  }) =>
    apiRequest<WorkspaceDetail>({
      service: 'tenants',
      method: 'POST',
      identityOnly: true,
      body: JSON.stringify(payload),
    }),

  getMyWorkspaces: async (): Promise<WorkspaceSummary[]> => {
    const raw = await apiRequest<Array<WorkspaceSummary & { tenantId?: string }>>({
      service: 'tenants',
      path: '/my-workspaces',
      identityOnly: true,
    })
    return (Array.isArray(raw) ? raw : []).map((w) => ({
      ...w,
      id: w.id || w.tenantId || w.slug,
    }))
  },

  checkSlug: (slug: string) =>
    apiRequest<{ slug: string; available: boolean }>({
      service: 'tenants',
      path: `/check-slug/${encodeURIComponent(slug)}`,
      identityOnly: true,
    }),

  mintContextToken: (slug: string) =>
    apiRequest<ContextTokenResponse>({
      service: 'tenants',
      path: `/${encodeURIComponent(slug)}/context-token`,
      method: 'POST',
      identityOnly: true,
    }),

  getMyInvitations: () =>
    apiRequest<InvitationResponse[]>({
      service: 'tenants',
      path: '/invitations/me',
      identityOnly: true,
    }),

  acceptInvitation: async (payload: { token?: string; invitationId?: string }): Promise<WorkspaceSummary> => {
    const raw = await apiRequest<
      Partial<WorkspaceSummary> & { tenantId?: string; tenantSlug?: string; tenantName?: string }
    >({
      service: 'tenants',
      path: '/invitations/accept',
      method: 'POST',
      identityOnly: true,
      body: JSON.stringify(payload),
    })
    return {
      id: raw.id || raw.tenantId || '',
      slug: raw.slug || raw.tenantSlug || '',
      name: raw.name || raw.tenantName || 'Workspace',
      currency: raw.currency || 'USD',
      role: raw.role || 'VIEWER',
      status: raw.status || 'ACTIVE',
      membershipVersion: raw.membershipVersion,
    }
  },

  declineInvitation: (invitationId: string) =>
    apiRequest<void>({
      service: 'tenants',
      path: `/invitations/${invitationId}/decline`,
      method: 'POST',
      identityOnly: true,
    }),

  getCurrent: () =>
    apiRequest<WorkspaceDetail>({
      service: 'tenants',
      path: '/current',
    }),

  updateCurrent: (payload: Partial<WorkspaceDetail>) =>
    apiRequest<WorkspaceDetail>({
      service: 'tenants',
      path: '/current',
      method: 'PUT',
      body: JSON.stringify(payload),
    }),

  deleteCurrent: () =>
    apiRequest<void>({
      service: 'tenants',
      path: '/current',
      method: 'DELETE',
    }),

  listMembers: (params?: { role?: WorkspaceRole; status?: MemberStatus; q?: string; page?: number; size?: number }) =>
    apiRequest<PageResponse<MemberResponse>>({
      service: 'tenants',
      path: `/current/members${toQueryString(params || {})}`,
    }),

  updateMemberRole: (membershipId: string, role: WorkspaceRole) =>
    apiRequest<MemberResponse>({
      service: 'tenants',
      path: `/current/members/${membershipId}/role`,
      method: 'PATCH',
      body: JSON.stringify({ role }),
    }),

  suspendMember: (membershipId: string) =>
    apiRequest<MemberResponse>({
      service: 'tenants',
      path: `/current/members/${membershipId}/suspend`,
      method: 'POST',
    }),

  reactivateMember: (membershipId: string) =>
    apiRequest<MemberResponse>({
      service: 'tenants',
      path: `/current/members/${membershipId}/reactivate`,
      method: 'POST',
    }),

  removeMember: (membershipId: string) =>
    apiRequest<void>({
      service: 'tenants',
      path: `/current/members/${membershipId}`,
      method: 'DELETE',
    }),

  leaveWorkspace: () =>
    apiRequest<void>({
      service: 'tenants',
      path: '/current/members/leave',
      method: 'POST',
    }),

  transferOwnership: (targetMembershipId: string) =>
    apiRequest<void>({
      service: 'tenants',
      path: '/current/ownership/transfer',
      method: 'POST',
      body: JSON.stringify({ targetMembershipId }),
    }),

  listInvitations: async (): Promise<InvitationResponse[]> => {
    const raw = await apiRequest<InvitationResponse[] | PageResponse<InvitationResponse>>({
      service: 'tenants',
      path: '/current/invitations',
    })
    if (Array.isArray(raw)) return raw
    return Array.isArray(raw?.content) ? raw.content : []
  },

  createInvitation: (payload: { email: string; role: Exclude<WorkspaceRole, 'OWNER'> }) =>
    apiRequest<InvitationResponse>({
      service: 'tenants',
      path: '/current/invitations',
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  resendInvitation: (id: string) =>
    apiRequest<InvitationResponse>({
      service: 'tenants',
      path: `/current/invitations/${id}/resend`,
      method: 'POST',
    }),

  revokeInvitation: (id: string) =>
    apiRequest<void>({
      service: 'tenants',
      path: `/current/invitations/${id}`,
      method: 'DELETE',
    }),

  listAuditLogs: (params?: { action?: string; actorSub?: string; from?: string; to?: string; page?: number; size?: number }) =>
    apiRequest<PageResponse<AuditLogResponse>>({
      service: 'tenants',
      path: `/current/audit-logs${toQueryString(params || {})}`,
    }),
}

// ─── Platform Super Admin (tenant-service :8081 / InvoxAdminAPI) ─────────────

export const adminApi = {
  overview: () =>
    apiRequest<PlatformOverview>({
      service: 'admin',
      path: '/overview',
      identityOnly: true,
    }),

  listTenants: (params?: { q?: string; status?: TenantStatus | ''; page?: number; size?: number }) =>
    apiRequest<PageResponse<AdminTenantSummary>>({
      service: 'admin',
      path: `/tenants${toQueryString(params || {})}`,
      identityOnly: true,
    }),

  suspendTenant: (tenantId: string, reason: string) =>
    apiRequest<AdminTenantSummary>({
      service: 'admin',
      path: `/tenants/${encodeURIComponent(tenantId)}/suspend`,
      method: 'POST',
      identityOnly: true,
      body: JSON.stringify({ reason }),
    }),

  reactivateTenant: (tenantId: string, reason: string) =>
    apiRequest<AdminTenantSummary>({
      service: 'admin',
      path: `/tenants/${encodeURIComponent(tenantId)}/reactivate`,
      method: 'POST',
      identityOnly: true,
      body: JSON.stringify({ reason }),
    }),

  listAuditLogs: (params?: {
    tenantId?: string
    action?: string
    actor?: string
    visibility?: AuditVisibility | ''
    page?: number
    size?: number
  }) =>
    apiRequest<PageResponse<AdminAuditLog>>({
      service: 'admin',
      path: `/audit-logs${toQueryString(params || {})}`,
      identityOnly: true,
    }),
}

// ─── Customers (customer-service :8082) ──────────────────────────────────────

export const customerApi = {
  list: (params?: { q?: string; active?: boolean; page?: number; size?: number }) =>
    apiRequest<PageResponse<Customer>>({
      service: 'customers',
      path: toQueryString(params || {}),
    }),
  get: (id: string) => apiRequest<Customer>({ service: 'customers', path: `/${id}` }),
  create: (payload: Partial<Customer>) =>
    apiRequest<Customer>({ service: 'customers', method: 'POST', body: JSON.stringify(payload) }),
  update: (id: string, payload: Partial<Customer>) =>
    apiRequest<Customer>({ service: 'customers', path: `/${id}`, method: 'PUT', body: JSON.stringify(payload) }),
  archive: (id: string) =>
    apiRequest<Customer>({ service: 'customers', path: `/${id}/archive`, method: 'POST' }),
  restore: (id: string) =>
    apiRequest<Customer>({ service: 'customers', path: `/${id}/restore`, method: 'POST' }),
}

// ─── Products (product-service :8083) ────────────────────────────────────────

export const productApi = {
  list: (params?: { q?: string; active?: boolean; page?: number; size?: number }) =>
    apiRequest<PageResponse<Product>>({
      service: 'products',
      path: toQueryString(params || {}),
    }),
  get: (id: string) => apiRequest<Product>({ service: 'products', path: `/${id}` }),
  create: (payload: Partial<Product>) =>
    apiRequest<Product>({ service: 'products', method: 'POST', body: JSON.stringify(payload) }),
  update: (id: string, payload: Partial<Product>) =>
    apiRequest<Product>({ service: 'products', path: `/${id}`, method: 'PUT', body: JSON.stringify(payload) }),
  archive: (id: string) =>
    apiRequest<Product>({ service: 'products', path: `/${id}/archive`, method: 'POST' }),
  restore: (id: string) =>
    apiRequest<Product>({ service: 'products', path: `/${id}/restore`, method: 'POST' }),
}

// ─── Invoices & Analytics (invoice-service :8084) ────────────────────────────

export interface InvoiceWritePayload {
  customerId: string
  customerName: string
  customerEmail?: string
  customerAddress?: string
  currency: string
  issueDate: string
  dueDate: string
  discountAmount?: number
  notes?: string
  paymentInstructions?: string
  expectedVersion?: number
  items: InvoiceItem[]
}

export const invoiceApi = {
  list: (params?: { status?: InvoiceStatus | ''; customerId?: string; q?: string; from?: string; to?: string; page?: number; size?: number }) =>
    apiRequest<PageResponse<Invoice>>({
      service: 'invoices',
      path: toQueryString(params || {}),
    }),
  get: (id: string) => apiRequest<Invoice>({ service: 'invoices', path: `/${id}` }),
  create: (payload: InvoiceWritePayload) =>
    apiRequest<Invoice>({ service: 'invoices', method: 'POST', body: JSON.stringify(payload) }),
  update: (id: string, payload: InvoiceWritePayload) =>
    apiRequest<Invoice>({ service: 'invoices', path: `/${id}`, method: 'PUT', body: JSON.stringify(payload) }),
  remove: (id: string) =>
    apiRequest<void>({ service: 'invoices', path: `/${id}`, method: 'DELETE' }),
  issue: (id: string) =>
    apiRequest<Invoice>({ service: 'invoices', path: `/${id}/issue`, method: 'POST' }),
  void: (id: string) =>
    apiRequest<Invoice>({ service: 'invoices', path: `/${id}/void`, method: 'POST' }),
  duplicate: (id: string) =>
    apiRequest<Invoice>({ service: 'invoices', path: `/${id}/duplicate`, method: 'POST' }),
  analytics: (range: AnalyticsRange = '6m') =>
    apiRequest<AnalyticsSummary>({
      service: 'invoices',
      path: `/analytics/summary${toQueryString({ range })}`,
    }),
}

// ─── Payments (payment-service :8085) ────────────────────────────────────────

export const paymentApi = {
  list: (params?: { invoiceId?: string; status?: string; method?: string; page?: number; size?: number }) =>
    apiRequest<PageResponse<Payment>>({
      service: 'payments',
      path: toQueryString(params || {}),
    }),
  forInvoice: (invoiceId: string) =>
    apiRequest<Payment[]>({
      service: 'payments',
      path: `/invoice/${invoiceId}`,
    }),
  record: (
    payload: {
      invoiceId: string
      amount: number
      method: PaymentMethod
      reference?: string
      paymentDate: string
      notes?: string
    },
    idempotencyKey: string
  ) =>
    apiRequest<Payment>({
      service: 'payments',
      method: 'POST',
      idempotencyKey,
      body: JSON.stringify(payload),
    }),
  retrySync: (id: string) =>
    apiRequest<Payment>({
      service: 'payments',
      path: `/${id}/retry-sync`,
      method: 'POST',
    }),
}

// ─── Async PDF Queue & Email Outbox (notification-pdf-service :8086) ─────────

export const pdfApi = {
  enqueue: (invoiceId: string) =>
    apiRequest<PdfJob>({
      service: 'invoicePdf',
      path: `/${invoiceId}/pdf/jobs`,
      method: 'POST',
    }),
  poll: (invoiceId: string, jobId: string) =>
    apiRequest<PdfJob>({
      service: 'invoicePdf',
      path: `/${invoiceId}/pdf/jobs/${jobId}`,
    }),
  downloadBlob: async (invoiceId: string, jobId: string, filename: string) => {
    const response = await apiRequest<Response>({
      service: 'invoicePdf',
      path: `/${invoiceId}/pdf/jobs/${jobId}/download`,
      rawResponse: true,
    })
    const blob = await response.blob()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    document.body.appendChild(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 5000)
  },
  listDlq: async (): Promise<PdfJob[]> => {
    const raw = await apiRequest<PdfJob[] | PageResponse<PdfJob>>({
      service: 'notifications',
      path: '/pdf-jobs/dlq',
    })
    if (Array.isArray(raw)) return raw
    return Array.isArray(raw?.content) ? raw.content : []
  },
  retryDlq: (jobId: string) =>
    apiRequest<PdfJob>({
      service: 'notifications',
      path: `/pdf-jobs/${jobId}/retry`,
      method: 'POST',
    }),
  listEmails: (params?: { page?: number; size?: number }) =>
    apiRequest<PageResponse<EmailLogEntry>>({
      service: 'notifications',
      path: `/emails${toQueryString(params || {})}`,
    }),
  sendInvoiceIssuedEmail: (
    payload: {
      invoiceId: string
      customerEmail?: string
      workspaceName?: string
      attachPdf?: boolean
    },
    idempotencyKey?: string
  ) =>
    apiRequest<EmailLogEntry>({
      service: 'notifications',
      path: '/emails/invoice-issued',
      method: 'POST',
      idempotencyKey,
      body: JSON.stringify({ attachPdf: true, ...payload }),
    }),
}

/** Poll async PDF job until READY or DEAD_LETTER, then download it. */
export async function generateAndDownloadInvoicePdf(
  invoiceId: string,
  filename: string,
  onStatus?: (status: PdfJob['status']) => void
): Promise<PdfJob> {
  let job = await pdfApi.enqueue(invoiceId)
  onStatus?.(job.status)
  let delayMs = 450
  for (let attempt = 0; attempt < 18 && (job.status === 'PENDING' || job.status === 'PROCESSING' || job.status === 'FAILED'); attempt++) {
    await new Promise((r) => setTimeout(r, delayMs))
    delayMs = Math.min(2000, Math.round(delayMs * 1.35))
    job = await pdfApi.poll(invoiceId, job.jobId)
    onStatus?.(job.status)
  }
  if (job.status !== 'READY') {
    throw new Error(job.lastError || `PDF job ended in state ${job.status}`)
  }
  await pdfApi.downloadBlob(invoiceId, job.jobId, filename)
  return job
}
