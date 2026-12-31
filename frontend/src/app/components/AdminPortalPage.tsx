import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import {
  AlertTriangle,
  ArrowLeft,
  Building2,
  CheckCircle2,
  Lock,
  LogOut,
  Moon,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Sun,
  Users,
} from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { adminApi } from '../services/invoxApi'
import { formatDate, formatDateTime } from '../lib/format'
import { SPRING_INDICATOR } from '../lib/motion'
import type {
  AdminAuditLog,
  AdminTenantSummary,
  AuditVisibility,
  PlatformOverview,
  TenantStatus,
} from '../types'
import { InvoxLogo } from './InvoxLogo'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { SpotlightCard } from './motion/SpotlightCard'
import {
  Button,
  Field,
  Input,
  Modal,
  Pagination,
  Select,
  StatusDot,
  Textarea,
  formatStatusLabel,
  statusTone,
} from './UiPrimitives'

type AdminTab = 'workspaces' | 'audit'
type ActionDialogState = {
  tenant: AdminTenantSummary
  mode: 'suspend' | 'reactivate'
} | null

function extractReason(afterJson?: string | null): string | null {
  if (!afterJson) return null
  try {
    const parsed = JSON.parse(afterJson)
    return typeof parsed?.reason === 'string' && parsed.reason.trim() ? parsed.reason.trim() : null
  } catch {
    return null
  }
}

export function AdminPortalPage() {
  const {
    isDark,
    toggleDark,
    isAuthenticated,
    identityChecked,
    identityError,
    superAdminEligible,
    superAdminActive,
    resetAdminElevation,
    refreshIdentity,
    currentUser,
    currentWorkspace,
    workspaces,
    startAdminSignIn,
    signOut,
  } = useApp()
  const navigate = useNavigate()

  const [tab, setTab] = useState<AdminTab>('workspaces')

  // Overview & Workspaces directory state
  const [overview, setOverview] = useState<PlatformOverview | null>(null)
  const [tenants, setTenants] = useState<AdminTenantSummary[]>([])
  const [tenantSearch, setTenantSearch] = useState('')
  const [debouncedTenantSearch, setDebouncedTenantSearch] = useState('')
  const [tenantStatusFilter, setTenantStatusFilter] = useState<TenantStatus | ''>('')
  const [tenantPage, setTenantPage] = useState(0)
  const [tenantTotalPages, setTenantTotalPages] = useState(0)
  const [tenantTotal, setTenantTotal] = useState(0)
  const [loadingTenants, setLoadingTenants] = useState(false)
  const tenantsSeqRef = useRef(0)

  // Suspend / Reactivate modal state
  const [actionDialog, setActionDialog] = useState<ActionDialogState>(null)
  const [reason, setReason] = useState('')
  const [actionBusy, setActionBusy] = useState(false)

  // Platform audit log state
  const [auditRows, setAuditRows] = useState<AdminAuditLog[]>([])
  const [auditAction, setAuditAction] = useState('')
  const [debouncedAuditAction, setDebouncedAuditAction] = useState('')
  const [auditActor, setAuditActor] = useState('')
  const [debouncedAuditActor, setDebouncedAuditActor] = useState('')
  const [auditVisibility, setAuditVisibility] = useState<AuditVisibility | ''>('')
  const [auditPage, setAuditPage] = useState(0)
  const [auditTotalPages, setAuditTotalPages] = useState(0)
  const [auditTotal, setAuditTotal] = useState(0)
  const [loadingAudit, setLoadingAudit] = useState(false)
  const auditSeqRef = useRef(0)

  useEffect(() => {
    const id = window.setTimeout(() => setDebouncedTenantSearch(tenantSearch), 250)
    return () => window.clearTimeout(id)
  }, [tenantSearch])

  useEffect(() => {
    const id = window.setTimeout(() => setDebouncedAuditAction(auditAction), 250)
    return () => window.clearTimeout(id)
  }, [auditAction])

  useEffect(() => {
    const id = window.setTimeout(() => setDebouncedAuditActor(auditActor), 250)
    return () => window.clearTimeout(id)
  }, [auditActor])

  const workspaceReturnPath = currentWorkspace
    ? `/${currentWorkspace.slug}/dashboard`
    : workspaces.length > 0
      ? `/${workspaces[0].slug}/dashboard`
      : '/register'

  const loadOverview = useCallback(async () => {
    if (!superAdminActive) return
    try {
      const ov = await adminApi.overview()
      setOverview(ov)
    } catch (err: any) {
      if (err?.status === 401) {
        toast.error('Admin session expired — please re-authenticate')
        resetAdminElevation()
        return
      }
      toast.error(err?.message || 'Could not load platform overview')
    }
  }, [superAdminActive, resetAdminElevation])

  const loadTenants = useCallback(async () => {
    if (!superAdminActive) return
    const seq = ++tenantsSeqRef.current
    setLoadingTenants(true)
    try {
      const dir = await adminApi.listTenants({
        q: debouncedTenantSearch.trim() || undefined,
        status: tenantStatusFilter || undefined,
        page: tenantPage,
        size: 20,
      })
      if (seq !== tenantsSeqRef.current) return
      setTenants(dir?.content || [])
      setTenantTotalPages(dir?.totalPages || 0)
      setTenantTotal(dir?.totalElements || 0)
    } catch (err: any) {
      if (seq === tenantsSeqRef.current) {
        if (err?.status === 401) {
          toast.error('Admin session expired — please re-authenticate')
          resetAdminElevation()
          return
        }
        toast.error(err?.message || 'Could not load platform workspaces')
      }
    } finally {
      if (seq === tenantsSeqRef.current) {
        setLoadingTenants(false)
      }
    }
  }, [superAdminActive, debouncedTenantSearch, tenantStatusFilter, tenantPage, resetAdminElevation])

  const loadAuditLogs = useCallback(async () => {
    if (!superAdminActive) return
    const seq = ++auditSeqRef.current
    setLoadingAudit(true)
    try {
      const res = await adminApi.listAuditLogs({
        action: debouncedAuditAction.trim() || undefined,
        actor: debouncedAuditActor.trim() || undefined,
        visibility: auditVisibility || undefined,
        page: auditPage,
        size: 25,
      })
      if (seq !== auditSeqRef.current) return
      setAuditRows(res?.content || [])
      setAuditTotalPages(res?.totalPages || 0)
      setAuditTotal(res?.totalElements || 0)
    } catch (err: any) {
      if (seq === auditSeqRef.current) {
        if (err?.status === 401) {
          toast.error('Admin session expired — please re-authenticate')
          resetAdminElevation()
          return
        }
        toast.error(err?.message || 'Could not load platform audit log')
      }
    } finally {
      if (seq === auditSeqRef.current) {
        setLoadingAudit(false)
      }
    }
  }, [superAdminActive, debouncedAuditAction, debouncedAuditActor, auditVisibility, auditPage, resetAdminElevation])

  useEffect(() => {
    if (superAdminActive) {
      loadOverview()
    }
  }, [superAdminActive, loadOverview])

  useEffect(() => {
    if (!superAdminActive) return
    if (tab === 'workspaces') loadTenants()
    if (tab === 'audit') loadAuditLogs()
  }, [superAdminActive, tab, loadTenants, loadAuditLogs])

  const handleConfirmStatusChange = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!actionDialog) return
    const trimmed = reason.trim()
    if (trimmed.length < 10 || trimmed.length > 500) {
      toast.error('Reason must be between 10 and 500 characters')
      return
    }
    setActionBusy(true)
    try {
      if (actionDialog.mode === 'suspend') {
        await adminApi.suspendTenant(actionDialog.tenant.id, trimmed)
        toast.success(`Suspended ${actionDialog.tenant.name}`)
      } else {
        await adminApi.reactivateTenant(actionDialog.tenant.id, trimmed)
        toast.success(`Reactivated ${actionDialog.tenant.name}`)
      }
      setActionDialog(null)
      setReason('')
      await Promise.all([loadOverview(), loadTenants()])
    } catch (err: any) {
      if (err?.status === 401) {
        toast.error('Admin session expired — please re-authenticate')
        setActionDialog(null)
        resetAdminElevation()
        return
      }
      toast.error(err?.message || 'Workspace status update failed')
    } finally {
      setActionBusy(false)
    }
  }

  // State 1: Unauthenticated -> Dedicated Platform Admin Sign In
  if (!isAuthenticated) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="expressive" />
        <SpotlightCard className="relative z-10 w-full max-w-md rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-xl p-8 text-center space-y-6">
          <div className="flex justify-center">
            <InvoxLogo />
          </div>
          <div className="w-11 h-11 rounded-[12px] bg-[var(--accent-soft)] text-[var(--accent)] flex items-center justify-center mx-auto">
            <ShieldCheck size={20} strokeWidth={1.6} />
          </div>
          <div className="space-y-1.5">
            <h1 className="text-[20px] font-medium text-[var(--text-primary)] tracking-[-0.02em]">
              Invox Platform Admin
            </h1>
            <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
              Sign in with an authorized platform operator account to monitor workspaces and platform audit logs.
            </p>
          </div>
          <div className="flex flex-col gap-2">
            <Button variant="accent" size="lg" className="w-full rounded-full" onClick={startAdminSignIn}>
              Sign in as Platform Admin
            </Button>
            <Button variant="ghost" className="w-full rounded-full" onClick={() => navigate('/')}>
              Return home
            </Button>
          </div>
        </SpotlightCard>
      </div>
    )
  }

  // State 2: Checking identity profile
  if (!identityChecked) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="expressive" />
        <div className="relative z-10 w-full max-w-sm rounded-[18px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-xl p-8 text-center space-y-4">
          <div className="flex justify-center">
            <InvoxLogo />
          </div>
          <p className="text-[14px] text-[var(--text-secondary)]">Verifying operator access…</p>
          <div className="h-1 w-full rounded-full bg-[var(--bg-raised)] overflow-hidden">
            <div className="invox-shimmer-bar h-full w-2/5 rounded-full bg-[var(--accent)]" />
          </div>
        </div>
      </div>
    )
  }

  // State 2b: Transient network/5xx error verifying identity -> Retry UI (never falsely say Access Restricted)
  if (identityError) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="subtle" />
        <SpotlightCard className="relative z-10 w-full max-w-md rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-xl p-8 text-center space-y-5">
          <div className="w-11 h-11 rounded-[12px] bg-[var(--accent-soft)] text-[var(--accent)] flex items-center justify-center mx-auto">
            <AlertTriangle size={19} strokeWidth={1.6} />
          </div>
          <div className="space-y-1.5">
            <h1 className="text-[20px] font-medium text-[var(--text-primary)] tracking-[-0.02em]">
              Could not verify operator access
            </h1>
            <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
              The workspace identity service is starting up or temporarily unreachable. Retry in a moment.
            </p>
          </div>
          <div className="flex flex-col sm:flex-row items-center justify-center gap-2.5 pt-1">
            <Button variant="accent" className="w-full sm:w-auto rounded-full" onClick={() => void refreshIdentity()}>
              <RefreshCw size={14} strokeWidth={1.6} />
              Retry verification
            </Button>
            <Button variant="ghost" className="w-full sm:w-auto rounded-full" onClick={() => navigate(workspaceReturnPath)}>
              <ArrowLeft size={14} strokeWidth={1.6} />
              Back to Workspace
            </Button>
          </div>
        </SpotlightCard>
      </div>
    )
  }

  // State 3: Regular user (!superAdminEligible) -> Direct Access Restricted (never bounces through OAuth)
  if (!superAdminEligible) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="subtle" />
        <SpotlightCard className="relative z-10 w-full max-w-md rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-xl p-8 text-center space-y-5">
          <div className="w-11 h-11 rounded-[12px] bg-[var(--negative-soft)] text-[var(--negative)] flex items-center justify-center mx-auto">
            <Lock size={19} strokeWidth={1.6} />
          </div>
          <div className="space-y-1.5">
            <h1 className="text-[20px] font-medium text-[var(--text-primary)] tracking-[-0.02em]">
              Access restricted
            </h1>
            <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
              Signed in as <span className="font-mono-tabular text-[var(--text-primary)]">{currentUser?.email}</span>.
              This area is reserved for authorized Invox platform operators.
            </p>
          </div>
          <div className="flex flex-col sm:flex-row items-center justify-center gap-2.5 pt-1">
            <Button variant="accent" className="w-full sm:w-auto rounded-full" onClick={() => navigate(workspaceReturnPath)}>
              <ArrowLeft size={14} strokeWidth={1.6} />
              Back to Workspace
            </Button>
            <Button variant="ghost" className="w-full sm:w-auto rounded-full" onClick={signOut}>
              Sign out
            </Button>
          </div>
        </SpotlightCard>
      </div>
    )
  }

  // State 4: Eligible operator signed in with standard customer scopes -> Explicit Scope Elevation CTA
  if (!superAdminActive) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="expressive" />
        <SpotlightCard className="relative z-10 w-full max-w-md rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-xl p-8 text-center space-y-5">
          <div className="w-11 h-11 rounded-[12px] bg-[var(--accent-soft)] text-[var(--accent)] flex items-center justify-center mx-auto">
            <ShieldAlert size={20} strokeWidth={1.6} />
          </div>
          <div className="space-y-1.5">
            <h1 className="text-[20px] font-medium text-[var(--text-primary)] tracking-[-0.02em]">
              Elevate admin session
            </h1>
            <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
              Your account is authorized for platform administration, but this session uses standard workspace scopes.
              Re-authenticate to activate elevated platform controls.
            </p>
          </div>
          <div className="flex flex-col gap-2">
            <Button variant="accent" size="lg" className="w-full rounded-full" onClick={startAdminSignIn}>
              <ShieldCheck size={15} strokeWidth={1.7} />
              Elevate Admin Session
            </Button>
            <Button variant="ghost" className="w-full rounded-full" onClick={() => navigate(workspaceReturnPath)}>
              <ArrowLeft size={14} strokeWidth={1.6} />
              Back to Workspace
            </Button>
          </div>
        </SpotlightCard>
      </div>
    )
  }

  const trimmedReasonLen = reason.trim().length
  const reasonValid = trimmedReasonLen >= 10 && trimmedReasonLen <= 500

  // State 5: Active Super Admin Console
  return (
    <div className="relative min-h-screen bg-[var(--bg-canvas)] text-[var(--text-primary)] overflow-x-hidden">
      <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="subtle" />

      {/* Top Executive Header Bar ("Back to Workspace" is a dedicated nav button, never a tab) */}
      <header className="sticky top-0 z-20 border-b border-[var(--hairline)] bg-[var(--bg-surface)]/90 backdrop-blur-xl">
        <div className="max-w-[1380px] mx-auto px-4 lg:px-8 h-16 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <InvoxLogo />
            <span className="h-4 w-px bg-[var(--hairline-strong)] hidden sm:block" />
            <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-medium bg-[var(--accent-soft)] text-[var(--accent)] border border-[var(--accent)]/25">
              <ShieldCheck size={12} strokeWidth={1.8} />
              Platform Admin
            </span>
          </div>

          <div className="flex items-center gap-2">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => navigate(workspaceReturnPath)}
            >
              <ArrowLeft size={14} strokeWidth={1.6} />
              <span className="hidden sm:inline">Back to Workspace</span>
            </Button>

            <button
              onClick={toggleDark}
              className="w-8 h-8 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-canvas)] hover:bg-[var(--bg-raised)] flex items-center justify-center text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors cursor-pointer"
              title={isDark ? 'Switch to light mode' : 'Switch to dark mode'}
              aria-label="Toggle color mode"
            >
              {isDark ? <Sun size={15} strokeWidth={1.6} /> : <Moon size={15} strokeWidth={1.6} />}
            </button>

            <button
              onClick={signOut}
              className="w-8 h-8 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-canvas)] hover:bg-[var(--negative-soft)] flex items-center justify-center text-[var(--text-secondary)] hover:text-[var(--negative)] transition-colors cursor-pointer"
              title="Sign out"
              aria-label="Sign out"
            >
              <LogOut size={15} strokeWidth={1.6} />
            </button>
          </div>
        </div>
      </header>

      <main className="relative z-10 max-w-[1380px] mx-auto px-4 lg:px-8 py-7 space-y-6">
        {/* Title & Operator Context */}
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div>
            <h1 className="text-[24px] font-medium tracking-[-0.025em] text-[var(--text-primary)]">
              Platform Operations
            </h1>
            <p className="text-[13px] text-[var(--text-secondary)] mt-0.5">
              Tenant lifecycle governance &amp; cross-workspace security audit · Signed in as{' '}
              <span className="font-mono-tabular text-[var(--text-primary)]">{currentUser?.email}</span>
            </p>
          </div>

          <Button
            variant="ghost"
            size="sm"
            onClick={() => (tab === 'workspaces' ? Promise.all([loadOverview(), loadTenants()]) : loadAuditLogs())}
          >
            <RefreshCw size={14} strokeWidth={1.6} className={loadingTenants || loadingAudit ? 'animate-spin' : ''} />
            Refresh
          </Button>
        </div>

        {/* Two In-Place View Tabs */}
        <div className="flex items-center gap-1 border-b border-[var(--hairline)]">
          {(
            [
              { id: 'workspaces', label: 'Overview & Workspaces' },
              { id: 'audit', label: 'Platform Audit Log' },
            ] as const
          ).map((item) => {
            const active = tab === item.id
            return (
              <button
                key={item.id}
                onClick={() => setTab(item.id)}
                className={`relative h-10 px-4 text-[13px] whitespace-nowrap cursor-pointer transition-colors ${
                  active
                    ? 'text-[var(--text-primary)] font-medium'
                    : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                }`}
              >
                {item.label}
                {active && (
                  <motion.span
                    layoutId="admin-tab-line"
                    transition={SPRING_INDICATOR}
                    className="absolute inset-x-2 bottom-0 h-[2px] bg-[var(--accent)] rounded-full"
                  />
                )}
              </button>
            )
          })}
        </div>

        {/* TAB 1: Overview KPIs & Workspace Directory */}
        {tab === 'workspaces' && (
          <div className="space-y-6">
            <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5 gap-3.5">
              {[
                {
                  label: 'Total workspaces',
                  value: overview?.totalTenants ?? '—',
                  sub: `${overview?.deletedTenants ?? 0} deleted`,
                  icon: Building2,
                },
                {
                  label: 'Active workspaces',
                  value: overview?.activeTenants ?? '—',
                  sub: 'Operating normally',
                  icon: CheckCircle2,
                },
                {
                  label: 'Suspended',
                  value: overview?.suspendedTenants ?? '—',
                  sub: 'Access paused',
                  icon: AlertTriangle,
                },
                {
                  label: 'Unique users',
                  value: overview?.uniqueUsers ?? '—',
                  sub: `${overview?.totalActiveMemberships ?? 0} active seats`,
                  icon: Users,
                },
                {
                  label: 'Pending invites',
                  value: overview?.pendingInvitations ?? '—',
                  sub: 'Unexpired & active',
                  icon: ShieldCheck,
                },
              ].map((card) => {
                const Icon = card.icon
                return (
                  <div
                    key={card.label}
                    className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/92 backdrop-blur-sm p-4 space-y-2"
                  >
                    <div className="flex items-center justify-between text-[12px] text-[var(--text-muted)]">
                      <span>{card.label}</span>
                      <Icon size={14} strokeWidth={1.6} />
                    </div>
                    <p className="text-[26px] font-mono-tabular font-medium tracking-[-0.02em] text-[var(--text-primary)] leading-none">
                      {card.value}
                    </p>
                    <p className="text-[11.5px] text-[var(--text-muted)]">{card.sub}</p>
                  </div>
                )
              })}
            </div>

            {/* Search & Status Filter */}
            <div className="flex flex-wrap items-center gap-3">
              <div className="relative flex-1 min-w-[220px] max-w-sm">
                <Search
                  size={14}
                  strokeWidth={1.6}
                  className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)] pointer-events-none"
                />
                <Input
                  value={tenantSearch}
                  onChange={(e) => {
                    setTenantSearch(e.target.value)
                    setTenantPage(0)
                  }}
                  placeholder="Search workspace name or slug…"
                  className="pl-8"
                />
              </div>

              <Select
                className="w-44"
                value={tenantStatusFilter}
                onChange={(e) => {
                  setTenantStatusFilter(e.target.value as TenantStatus | '')
                  setTenantPage(0)
                }}
              >
                <option value="">All statuses</option>
                <option value="ACTIVE">Active</option>
                <option value="SUSPENDED">Suspended</option>
                <option value="DELETED">Deleted</option>
              </Select>
            </div>

            {/* Workspace Directory Table */}
            <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden">
              <div className="overflow-x-auto">
                <table className="w-full text-[13px]">
                  <thead>
                    <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                      <th className="px-4 py-3 font-medium">Workspace</th>
                      <th className="px-4 py-3 font-medium">Owner(s)</th>
                      <th className="px-4 py-3 font-medium">Members</th>
                      <th className="px-4 py-3 font-medium">Currency</th>
                      <th className="px-4 py-3 font-medium">Status</th>
                      <th className="px-4 py-3 font-medium">Created</th>
                      <th className="px-4 py-3 font-medium text-right">Governance</th>
                    </tr>
                  </thead>
                  <tbody>
                    {tenants.length === 0 ? (
                      <tr>
                        <td colSpan={7} className="px-4 py-10 text-center text-[var(--text-muted)]">
                          {loadingTenants ? 'Loading workspaces…' : 'No workspaces match your filter.'}
                        </td>
                      </tr>
                    ) : (
                      tenants.map((t) => (
                        <tr key={t.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                          <td className="px-4 py-3">
                            <p className="font-medium text-[var(--text-primary)]">{t.name}</p>
                            <p className="font-mono-tabular text-[11.5px] text-[var(--text-muted)]">/{t.slug}</p>
                          </td>
                          <td className="px-4 py-3">
                            {t.ownerEmails.length === 0 ? (
                              <span className="text-[12px] text-[var(--text-muted)]">No active owner</span>
                            ) : (
                              <div className="flex flex-col gap-0.5">
                                {t.ownerEmails.map((em) => (
                                  <span key={em} className="font-mono-tabular text-[12px] text-[var(--text-secondary)]">
                                    {em}
                                  </span>
                                ))}
                              </div>
                            )}
                          </td>
                          <td className="px-4 py-3 font-mono-tabular text-[var(--text-primary)]">
                            {t.activeMemberCount}
                          </td>
                          <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-secondary)]">
                            {t.currency}
                          </td>
                          <td className="px-4 py-3">
                            <StatusDot tone={statusTone(t.status)} label={formatStatusLabel(t.status)} />
                          </td>
                          <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)] whitespace-nowrap">
                            {formatDate(t.createdAt)}
                          </td>
                          <td className="px-4 py-3 text-right">
                            {t.status === 'ACTIVE' && (
                              <Button
                                variant="danger"
                                size="sm"
                                onClick={() => {
                                  setReason('')
                                  setActionDialog({ tenant: t, mode: 'suspend' })
                                }}
                              >
                                Suspend
                              </Button>
                            )}
                            {t.status === 'SUSPENDED' && (
                              <Button
                                variant="secondary"
                                size="sm"
                                onClick={() => {
                                  setReason('')
                                  setActionDialog({ tenant: t, mode: 'reactivate' })
                                }}
                              >
                                Reactivate
                              </Button>
                            )}
                            {t.status === 'DELETED' && (
                              <span className="text-[12px] text-[var(--text-muted)]">—</span>
                            )}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
              <Pagination
                page={tenantPage}
                totalPages={tenantTotalPages}
                totalElements={tenantTotal}
                onPageChange={setTenantPage}
              />
            </div>
          </div>
        )}

        {/* TAB 2: Platform Audit Log */}
        {tab === 'audit' && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-3">
              <Input
                placeholder="Filter by actor email or subject…"
                className="max-w-xs"
                value={auditActor}
                onChange={(e) => {
                  setAuditActor(e.target.value)
                  setAuditPage(0)
                }}
              />
              <Input
                placeholder="Action (e.g. TENANT_SUSPENDED)"
                className="max-w-xs font-mono-tabular"
                value={auditAction}
                onChange={(e) => {
                  setAuditAction(e.target.value)
                  setAuditPage(0)
                }}
              />
              <Select
                className="w-44"
                value={auditVisibility}
                onChange={(e) => {
                  setAuditVisibility(e.target.value as AuditVisibility | '')
                  setAuditPage(0)
                }}
              >
                <option value="">All visibility</option>
                <option value="PLATFORM_ONLY">Platform only</option>
                <option value="WORKSPACE">Workspace</option>
              </Select>
            </div>

            <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden">
              <div className="overflow-x-auto">
                <table className="w-full text-[13px]">
                  <thead>
                    <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                      <th className="px-4 py-3 font-medium">Time</th>
                      <th className="px-4 py-3 font-medium">Action</th>
                      <th className="px-4 py-3 font-medium">Scope</th>
                      <th className="px-4 py-3 font-medium">Actor</th>
                      <th className="px-4 py-3 font-medium">Details / Reason</th>
                      <th className="px-4 py-3 font-medium">Correlation</th>
                    </tr>
                  </thead>
                  <tbody>
                    {auditRows.length === 0 ? (
                      <tr>
                        <td colSpan={6} className="px-4 py-10 text-center text-[var(--text-muted)]">
                          {loadingAudit ? 'Loading audit log…' : 'No audit entries found.'}
                        </td>
                      </tr>
                    ) : (
                      auditRows.map((entry) => {
                        const parsedReason = extractReason(entry.afterJson)
                        return (
                          <tr key={entry.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                            <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)] whitespace-nowrap">
                              {formatDateTime(entry.createdAt)}
                            </td>
                            <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-primary)]">
                              {entry.action}
                            </td>
                            <td className="px-4 py-3">
                              <span
                                className={`inline-flex px-2 py-0.5 rounded-[5px] font-mono-tabular text-[11px] ${
                                  entry.visibility === 'PLATFORM_ONLY'
                                    ? 'bg-[var(--accent-soft)] text-[var(--accent)]'
                                    : 'bg-[var(--bg-raised)] text-[var(--text-secondary)]'
                                }`}
                              >
                                {entry.visibility === 'PLATFORM_ONLY' ? 'Platform only' : 'Workspace'}
                              </span>
                            </td>
                            <td className="px-4 py-3 text-[var(--text-secondary)]">
                              {entry.actorEmail || entry.actorSub}
                            </td>
                            <td className="px-4 py-3 text-[12px] text-[var(--text-secondary)] max-w-md truncate">
                              {parsedReason || `${entry.targetType} · ${entry.tenantId.slice(0, 8)}`}
                            </td>
                            <td className="px-4 py-3 font-mono-tabular text-[11px] text-[var(--text-muted)]">
                              {entry.correlationId ? entry.correlationId.slice(0, 8) : '—'}
                            </td>
                          </tr>
                        )
                      })
                    )}
                  </tbody>
                </table>
              </div>
              <Pagination
                page={auditPage}
                totalPages={auditTotalPages}
                totalElements={auditTotal}
                onPageChange={setAuditPage}
              />
            </div>
          </div>
        )}
      </main>

      {/* Suspend / Reactivate Confirmation Modal */}
      <Modal
        open={Boolean(actionDialog)}
        onClose={() => {
          if (!actionBusy) {
            setActionDialog(null)
            setReason('')
          }
        }}
        title={
          actionDialog?.mode === 'suspend'
            ? `Suspend ${actionDialog.tenant.name}`
            : `Reactivate ${actionDialog?.tenant.name ?? ''}`
        }
      >
        <form onSubmit={handleConfirmStatusChange} className="space-y-4">
          <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
            {actionDialog?.mode === 'suspend'
              ? 'Suspending immediately blocks new workspace sessions and invitation acceptances. Any active workspace tokens expire within 5 minutes. Your reason is stored privately in the Platform Audit Log.'
              : 'Reactivating restores member access to this workspace. Your reason is recorded in the Platform Audit Log.'}
          </p>

          <Field
            label="Operator reason"
            hint={
              <span className={`font-mono-tabular text-[11px] ${reasonValid ? 'text-[var(--text-muted)]' : 'text-[var(--warning)]'}`}>
                {trimmedReasonLen}/500 (min 10)
              </span>
            }
          >
            <Textarea
              rows={3}
              required
              minLength={10}
              maxLength={500}
              placeholder={
                actionDialog?.mode === 'suspend'
                  ? 'e.g. Suspected fraudulent invoicing activity under ticket #402'
                  : 'e.g. Compliance verification completed under ticket #402'
              }
              value={reason}
              onChange={(e) => setReason(e.target.value)}
            />
          </Field>

          <div className="flex items-center justify-end gap-2 pt-1">
            <Button
              type="button"
              variant="ghost"
              disabled={actionBusy}
              onClick={() => {
                setActionDialog(null)
                setReason('')
              }}
            >
              Cancel
            </Button>
            <Button
              type="submit"
              variant={actionDialog?.mode === 'suspend' ? 'danger' : 'accent'}
              disabled={actionBusy || !reasonValid}
            >
              {actionBusy
                ? 'Updating…'
                : actionDialog?.mode === 'suspend'
                  ? 'Confirm suspension'
                  : 'Confirm reactivation'}
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  )
}
