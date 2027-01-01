export type WorkspaceRole = 'OWNER' | 'ADMIN' | 'ACCOUNTANT' | 'VIEWER'
export type TenantStatus = 'ACTIVE' | 'SUSPENDED' | 'DELETED'
export type AuditVisibility = 'WORKSPACE' | 'PLATFORM_ONLY'
export type MemberStatus = 'ACTIVE' | 'SUSPENDED' | 'REMOVED'
export type InvitationStatus = 'INVITED' | 'ACCEPTED' | 'DECLINED' | 'REVOKED' | 'EXPIRED'
export type InvoiceStatus = 'DRAFT' | 'SENT' | 'PARTIAL' | 'PAID' | 'OVERDUE' | 'VOID'
export type PaymentMethod = 'BANK_TRANSFER' | 'CARD' | 'CASH' | 'CHECK' | 'OTHER'
export type PaymentStatus = 'APPLIED' | 'PENDING_SYNC' | 'FAILED'
export type PdfJobStatus = 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED' | 'DEAD_LETTER'
export type AnalyticsRange = '30d' | '6m' | '12m'

export type InvoxPermission =
  | 'workspace:delete'
  | 'ownership:transfer'
  | 'settings:manage'
  | 'members:manage'
  | 'members:invite'
  | 'members:read'
  | 'audit:read'
  | 'customers:read'
  | 'customers:write'
  | 'products:read'
  | 'products:write'
  | 'invoices:read'
  | 'invoices:write'
  | 'invoices:issue'
  | 'invoices:void'
  | 'payments:read'
  | 'payments:record'
  | 'pdf:download'

const ALL_PERMS: InvoxPermission[] = [
  'workspace:delete',
  'ownership:transfer',
  'settings:manage',
  'members:manage',
  'members:invite',
  'members:read',
  'audit:read',
  'customers:read',
  'customers:write',
  'products:read',
  'products:write',
  'invoices:read',
  'invoices:write',
  'invoices:issue',
  'invoices:void',
  'payments:read',
  'payments:record',
  'pdf:download',
]

export const ROLE_PERMISSIONS: Record<WorkspaceRole, Set<InvoxPermission>> = {
  OWNER: new Set(ALL_PERMS),
  ADMIN: new Set(ALL_PERMS.filter((p) => p !== 'workspace:delete' && p !== 'ownership:transfer')),
  ACCOUNTANT: new Set([
    'members:read',
    'customers:read',
    'customers:write',
    'products:read',
    'products:write',
    'invoices:read',
    'invoices:write',
    'invoices:issue',
    'invoices:void',
    'payments:read',
    'payments:record',
    'pdf:download',
  ]),
  VIEWER: new Set([
    'members:read',
    'customers:read',
    'products:read',
    'invoices:read',
    'payments:read',
    'pdf:download',
  ]),
}

export function roleHasPermission(role: WorkspaceRole | null | undefined, perm: InvoxPermission): boolean {
  if (!role) return false
  return ROLE_PERMISSIONS[role]?.has(perm) ?? false
}

export interface PageResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  number: number
  size: number
}

export interface AppUser {
  sub: string
  name: string
  email: string
  initials: string
}

export interface IdentityProfile {
  sub: string
  email?: string | null
  superAdminEligible: boolean
  superAdminActive: boolean
}

export interface PlatformOverview {
  totalTenants: number
  activeTenants: number
  suspendedTenants: number
  deletedTenants: number
  totalActiveMemberships: number
  uniqueUsers: number
  pendingInvitations: number
}

export interface AdminTenantSummary {
  id: string
  name: string
  slug: string
  status: TenantStatus
  currency: string
  hasIssuedInvoice: boolean
  activeMemberCount: number
  ownerEmails: string[]
  createdAt: string
  updatedAt: string
}

export interface AdminAuditLog {
  id: string
  tenantId: string
  actorSub: string
  actorEmail?: string | null
  action: string
  targetType: string
  targetId?: string | null
  visibility: AuditVisibility
  beforeJson?: string | null
  afterJson?: string | null
  correlationId?: string | null
  createdAt: string
}

export interface WorkspaceSummary {
  id: string
  name: string
  slug: string
  currency: string
  role: WorkspaceRole
  status: string
  membershipVersion?: number
}

export interface WorkspaceDetail {
  id: string
  name: string
  slug: string
  status: string
  currency: string
  hasIssuedInvoice: boolean
  defaultTaxRate: number
  invoicePrefix: string
  paymentTermsDays: number
  taxId?: string | null
  address?: string | null
  logoUrl?: string | null
  bankInstructions?: string | null
  version: number
  createdAt: string
  updatedAt: string
}

export interface ContextTokenResponse {
  token: string
  expiresIn: number
  tenantId: string
  slug: string
  name: string
  currency: string
  role: WorkspaceRole
  membershipVersion: number
}

export interface MemberResponse {
  id: string
  tenantId: string
  userSub: string
  email: string
  displayName?: string | null
  role: WorkspaceRole
  status: MemberStatus
  membershipVersion: number
  createdAt: string
  updatedAt: string
}

export interface InvitationResponse {
  id: string
  tenantId?: string
  tenantName?: string
  tenantSlug?: string
  email: string
  role: WorkspaceRole
  status: InvitationStatus
  invitedBySub?: string
  expiresAt: string
  createdAt?: string
  inviteUrl?: string | null
}

export interface AuditLogResponse {
  id: string
  actorSub: string
  actorEmail?: string | null
  action: string
  targetType: string
  targetId?: string | null
  beforeJson?: string | null
  afterJson?: string | null
  correlationId?: string | null
  createdAt: string
}

export interface Customer {
  id: string
  name: string
  email: string
  phone?: string | null
  contactPerson?: string | null
  country?: string | null
  addressLine1?: string | null
  addressLine2?: string | null
  city?: string | null
  state?: string | null
  postalCode?: string | null
  taxId?: string | null
  notes?: string | null
  active: boolean
  version: number
  createdAt: string
  updatedAt: string
}

export interface Product {
  id: string
  sku?: string | null
  name: string
  description?: string | null
  unitPrice: number
  unit: string
  taxRate: number
  active: boolean
  version: number
  createdAt: string
  updatedAt: string
}

export interface InvoiceItem {
  id?: string
  productId?: string | null
  sku?: string | null
  description: string
  unit?: string | null
  quantity: number
  unitPrice: number
  taxRate: number
  lineSubtotal?: number
  lineTax?: number
  lineTotal?: number
  sortOrder?: number
}

export interface Invoice {
  id: string
  tenantId?: string
  invoiceNumber?: string | null
  customerId: string
  customerName: string
  customerEmail?: string | null
  customerAddress?: string | null
  currency: string
  status: InvoiceStatus
  issueDate: string
  dueDate: string
  subtotal: number
  discountAmount: number
  taxTotal: number
  totalAmount: number
  amountPaid: number
  balanceDue: number
  notes?: string | null
  paymentInstructions?: string | null
  version: number
  issuedAt?: string | null
  voidedAt?: string | null
  createdAt: string
  updatedAt: string
  items: InvoiceItem[]
}

export interface AnalyticsSummary {
  currency: string
  range: AnalyticsRange
  collectedTotal: number
  collectedPrevPeriod: number
  outstandingTotal: number
  overdueTotal: number
  overdueCount: number
  paidRate: number
  invoiceCount: number
  series: Array<{ label: string; issued: number; collected: number }>
  agingBuckets: {
    current: number
    days1To30: number
    days31To60: number
    days60Plus: number
  }
  topCustomers: Array<{
    customerId: string
    customerName: string
    totalInvoiced: number
    outstanding: number
  }>
}

export interface Payment {
  id: string
  invoiceId: string
  idempotencyKey: string
  amount: number
  method: PaymentMethod
  reference?: string | null
  paymentDate: string
  notes?: string | null
  status: PaymentStatus
  syncAttempts: number
  lastSyncError?: string | null
  createdAt: string
  updatedAt: string
}

export interface PdfJob {
  jobId: string
  invoiceId: string
  invoiceVersion: number
  status: PdfJobStatus
  etag?: string | null
  sizeBytes?: number | null
  attempts?: number
  maxAttempts?: number
  lastError?: string | null
  downloadUrl?: string | null
  updatedAt?: string
}

export interface EmailLogEntry {
  id: string
  recipientEmail: string
  subject: string
  invoiceId?: string | null
  status: string
  attempts: number
  lastError?: string | null
  hasAttachment?: boolean
  attachmentFilename?: string | null
  createdAt: string
  updatedAt: string
}

export const SUPPORTED_CURRENCIES = ['USD', 'EUR', 'GBP', 'LKR', 'AUD', 'CAD', 'SGD', 'INR'] as const
