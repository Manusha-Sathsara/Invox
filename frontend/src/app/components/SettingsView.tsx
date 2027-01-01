import { useCallback, useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import {
  Copy,
  Mail,
  Moon,
  RefreshCw,
  RotateCcw,
  Sun,
  Trash2,
  UserPlus,
  Lock,
} from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { pdfApi, tenantApi } from '../services/invoxApi'
import { formatDateTime } from '../lib/format'
import {
  SUPPORTED_CURRENCIES,
  type AuditLogResponse,
  type EmailLogEntry,
  type InvitationResponse,
  type MemberResponse,
  type PdfJob,
  type WorkspaceDetail,
  type WorkspaceRole,
} from '../types'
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
import { SPRING_INDICATOR } from '../lib/motion'

type SettingsTab = 'workspace' | 'team' | 'audit' | 'queues' | 'appearance'

export function SettingsView() {
  const {
    currentWorkspace,
    currentUser,
    isDark,
    setDark,
    can,
    refreshWorkspaces,
    signOut,
  } = useApp()
  const navigate = useNavigate()
  const [tab, setTab] = useState<SettingsTab>('workspace')

  // Workspace profile state
  const [ws, setWs] = useState<WorkspaceDetail | null>(null)
  const [wsSaving, setWsSaving] = useState(false)

  // Team state
  const [members, setMembers] = useState<MemberResponse[]>([])
  const [invites, setInvites] = useState<InvitationResponse[]>([])
  const [inviteOpen, setInviteOpen] = useState(false)
  const [inviteEmail, setInviteEmail] = useState('')
  const [inviteRole, setInviteRole] = useState<Exclude<WorkspaceRole, 'OWNER'>>('ACCOUNTANT')
  const [lastInviteUrl, setLastInviteUrl] = useState<string | null>(null)
  const [transferTarget, setTransferTarget] = useState<MemberResponse | null>(null)

  // Audit state
  const [auditRows, setAuditRows] = useState<AuditLogResponse[]>([])
  const [auditPage, setAuditPage] = useState(0)
  const [auditTotalPages, setAuditTotalPages] = useState(0)
  const [auditTotal, setAuditTotal] = useState(0)
  const [auditAction, setAuditAction] = useState('')

  // Queues state
  const [dlqJobs, setDlqJobs] = useState<PdfJob[]>([])
  const [emailLogs, setEmailLogs] = useState<EmailLogEntry[]>([])

  const loadWorkspace = useCallback(async () => {
    try {
      const detail = await tenantApi.getCurrent()
      setWs(detail)
    } catch (err: any) {
      toast.error(err?.message || 'Could not load workspace settings')
    }
  }, [])

  const loadTeam = useCallback(async () => {
    try {
      const mRes = await tenantApi.listMembers({ page: 0, size: 100 })
      setMembers(mRes?.content || [])
      if (can('members:invite')) {
        const iRes = await tenantApi.listInvitations()
        setInvites(Array.isArray(iRes) ? iRes : [])
      }
    } catch (err: any) {
      toast.error(err?.message || 'Could not load team')
    }
  }, [can])

  const loadAudit = useCallback(async () => {
    if (!can('audit:read')) return
    try {
      const res = await tenantApi.listAuditLogs({
        action: auditAction.trim() || undefined,
        page: auditPage,
        size: 20,
      })
      setAuditRows(res?.content || [])
      setAuditTotalPages(res?.totalPages || 0)
      setAuditTotal(res?.totalElements || 0)
    } catch (err: any) {
      toast.error(err?.message || 'Could not load audit logs')
    }
  }, [can, auditAction, auditPage])

  const loadQueues = useCallback(async () => {
    try {
      const [emails, dlq] = await Promise.all([
        pdfApi.listEmails({ page: 0, size: 25 }),
        can('settings:manage') ? pdfApi.listDlq() : Promise.resolve([]),
      ])
      setEmailLogs(emails?.content || [])
      setDlqJobs(Array.isArray(dlq) ? dlq : [])
    } catch (err: any) {
      toast.error(err?.message || 'Could not load queue logs')
    }
  }, [can])

  useEffect(() => {
    if (!currentWorkspace) return
    if (tab === 'workspace') loadWorkspace()
    if (tab === 'team') loadTeam()
    if (tab === 'audit') loadAudit()
    if (tab === 'queues') loadQueues()
  }, [currentWorkspace?.id, tab, loadWorkspace, loadTeam, loadAudit, loadQueues])

  if (!currentWorkspace) return null

  const tabs: Array<{ id: SettingsTab; label: string; visible: boolean }> = [
    { id: 'workspace', label: 'Business profile', visible: true },
    { id: 'team', label: 'Team & roles', visible: true },
    { id: 'audit', label: 'Activity log', visible: can('audit:read') },
    { id: 'queues', label: 'Documents & emails', visible: true },
    { id: 'appearance', label: 'Appearance', visible: true },
  ]

  const saveWorkspace = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!ws) return
    setWsSaving(true)
    try {
      const updated = await tenantApi.updateCurrent({
        name: ws.name,
        currency: ws.currency,
        defaultTaxRate: Number(ws.defaultTaxRate) || 0,
        invoicePrefix: ws.invoicePrefix,
        paymentTermsDays: Number(ws.paymentTermsDays) || 30,
        taxId: ws.taxId || undefined,
        address: ws.address || undefined,
        logoUrl: ws.logoUrl || undefined,
        bankInstructions: ws.bankInstructions || undefined,
      })
      setWs(updated)
      await refreshWorkspaces()
      toast.success('Workspace updated')
    } catch (err: any) {
      toast.error(err?.message || 'Could not save settings')
    } finally {
      setWsSaving(false)
    }
  }

  const handleInvite = async (e: React.FormEvent) => {
    e.preventDefault()
    try {
      const created = await tenantApi.createInvitation({
        email: inviteEmail.trim(),
        role: inviteRole,
      })
      setLastInviteUrl(created.inviteUrl || null)
      setInviteEmail('')
      toast.success('Invitation created')
      await loadTeam()
    } catch (err: any) {
      toast.error(err?.message || 'Could not send invitation')
    }
  }

  const handleCopy = (text: string) => {
    navigator.clipboard?.writeText(text)
    toast.success('Copied to clipboard')
  }

  const handleRoleChange = async (member: MemberResponse, role: WorkspaceRole) => {
    try {
      await tenantApi.updateMemberRole(member.id, role)
      toast.success(`Updated role to ${role}`)
      await loadTeam()
    } catch (err: any) {
      toast.error(err?.message || 'Could not update role')
    }
  }

  const handleTransferOwnership = async () => {
    if (!transferTarget) return
    try {
      await tenantApi.transferOwnership(transferTarget.id)
      toast.success(`Ownership transferred to ${transferTarget.email}`)
      setTransferTarget(null)
      await refreshWorkspaces()
      await loadTeam()
    } catch (err: any) {
      toast.error(err?.message || 'Ownership transfer failed')
    }
  }

  const handleDeleteWorkspace = async () => {
    if (!window.confirm(`Delete workspace "${currentWorkspace.name}"? This cannot be undone easily.`)) return
    try {
      await tenantApi.deleteCurrent()
      toast.success('Workspace deleted')
      await refreshWorkspaces()
      navigate('/register', { replace: true })
    } catch (err: any) {
      toast.error(err?.message || 'Could not delete workspace')
    }
  }

  const handleLeave = async () => {
    if (!window.confirm(`Leave workspace "${currentWorkspace.name}"?`)) return
    try {
      await tenantApi.leaveWorkspace()
      toast.success('Left workspace')
      const next = await refreshWorkspaces()
      navigate(next.length > 0 ? `/${next[0].slug}/dashboard` : '/register', { replace: true })
    } catch (err: any) {
      toast.error(err?.message || 'Could not leave workspace')
    }
  }

  return (
    <div className="space-y-6">
      {/* Tabs */}
      <div className="flex items-center gap-1 border-b border-[var(--hairline)] overflow-x-auto">
        {tabs
          .filter((t) => t.visible)
          .map((item) => {
            const active = tab === item.id
            return (
              <button
                key={item.id}
                onClick={() => setTab(item.id)}
                className={`relative h-10 px-3.5 text-[13px] whitespace-nowrap cursor-pointer transition-colors ${
                  active
                    ? 'text-[var(--text-primary)] font-medium'
                    : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                }`}
              >
                {item.label}
                {active && (
                  <motion.span
                    layoutId="settings-tab-line"
                    transition={SPRING_INDICATOR}
                    className="absolute inset-x-2 bottom-0 h-[2px] bg-[var(--accent)] rounded-full"
                  />
                )}
              </button>
            )
          })}
      </div>

      {/* Tab 1: Workspace Profile */}
      {tab === 'workspace' && ws && (
        <div className="space-y-6 max-w-2xl">
          <form
            onSubmit={saveWorkspace}
            className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] p-6 space-y-4"
          >
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <Field label="Workspace name">
                <Input
                  disabled={!can('settings:manage')}
                  value={ws.name}
                  onChange={(e) => setWs({ ...ws, name: e.target.value })}
                />
              </Field>
              <Field
                label="Currency"
                hint={
                  ws.hasIssuedInvoice ? (
                    <span className="inline-flex items-center gap-1 text-[var(--warning)]">
                      <Lock size={11} /> Locked
                    </span>
                  ) : (
                    'Single currency'
                  )
                }
              >
                <Select
                  disabled={!can('settings:manage') || ws.hasIssuedInvoice}
                  value={ws.currency}
                  onChange={(e) => setWs({ ...ws, currency: e.target.value })}
                >
                  {SUPPORTED_CURRENCIES.map((c) => (
                    <option key={c} value={c}>{c}</option>
                  ))}
                </Select>
              </Field>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
              <Field label="Invoice prefix">
                <Input
                  disabled={!can('settings:manage')}
                  className="font-mono-tabular uppercase"
                  value={ws.invoicePrefix}
                  onChange={(e) => setWs({ ...ws, invoicePrefix: e.target.value.toUpperCase() })}
                />
              </Field>
              <Field label="Default tax %">
                <Input
                  type="number"
                  step="0.5"
                  min={0}
                  max={100}
                  disabled={!can('settings:manage')}
                  className="font-mono-tabular"
                  value={ws.defaultTaxRate}
                  onChange={(e) => setWs({ ...ws, defaultTaxRate: Number(e.target.value) })}
                />
              </Field>
              <Field label="Payment terms (days)">
                <Input
                  type="number"
                  min={0}
                  max={365}
                  disabled={!can('settings:manage')}
                  className="font-mono-tabular"
                  value={ws.paymentTermsDays}
                  onChange={(e) => setWs({ ...ws, paymentTermsDays: Number(e.target.value) })}
                />
              </Field>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <Field label="Tax / VAT ID">
                <Input
                  disabled={!can('settings:manage')}
                  className="font-mono-tabular"
                  value={ws.taxId || ''}
                  onChange={(e) => setWs({ ...ws, taxId: e.target.value })}
                />
              </Field>
              <Field label="Logo URL">
                <Input
                  disabled={!can('settings:manage')}
                  placeholder="https://…"
                  value={ws.logoUrl || ''}
                  onChange={(e) => setWs({ ...ws, logoUrl: e.target.value })}
                />
              </Field>
            </div>

            <Field label="Business address">
              <Textarea
                disabled={!can('settings:manage')}
                value={ws.address || ''}
                onChange={(e) => setWs({ ...ws, address: e.target.value })}
              />
            </Field>

            <Field label="Bank & payment instructions">
              <Textarea
                disabled={!can('settings:manage')}
                value={ws.bankInstructions || ''}
                onChange={(e) => setWs({ ...ws, bankInstructions: e.target.value })}
              />
            </Field>

            {can('settings:manage') && (
              <div className="flex justify-end pt-2">
                <Button variant="accent" type="submit" disabled={wsSaving}>
                  {wsSaving ? 'Saving…' : 'Save changes'}
                </Button>
              </div>
            )}
          </form>

          <div className="rounded-[14px] border border-[var(--negative)]/25 bg-[var(--bg-surface)] p-5 flex flex-wrap items-center justify-between gap-4">
            <div>
              <h3 className="text-[14px] font-medium text-[var(--text-primary)]">Workspace access</h3>
              <p className="text-[12px] text-[var(--text-secondary)] mt-0.5">
                Leave this workspace, or delete it if you are an owner.
              </p>
            </div>
            <div className="flex items-center gap-2">
              <Button variant="secondary" size="sm" onClick={handleLeave}>
                Leave workspace
              </Button>
              {can('workspace:delete') && (
                <Button variant="danger" size="sm" onClick={handleDeleteWorkspace}>
                  <Trash2 size={14} strokeWidth={1.5} />
                  Delete
                </Button>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Tab 2: Team & Full RBAC Lifecycle */}
      {tab === 'team' && (
        <div className="space-y-6">
          <div className="flex items-center justify-between gap-3">
            <p className="text-[13px] text-[var(--text-secondary)]">
              <span className="font-mono-tabular text-[var(--text-primary)]">{members.length}</span> members
            </p>
            {can('members:invite') && (
              <Button
                variant="accent"
                size="sm"
                onClick={() => { setLastInviteUrl(null); setInviteOpen(true) }}
              >
                <UserPlus size={14} strokeWidth={1.5} />
                Invite member
              </Button>
            )}
          </div>

          <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-[13px]">
                <thead>
                  <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                    <th className="px-4 py-3 font-medium">Member</th>
                    <th className="px-4 py-3 font-medium">Role</th>
                    <th className="px-4 py-3 font-medium">Status</th>
                    <th className="px-4 py-3 font-medium text-right">Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {members.map((m) => {
                    const isSelf = m.userSub === currentUser?.sub
                    const isOwner = m.role === 'OWNER'
                    const canManageRow =
                      can('members:manage') && m.status !== 'REMOVED' && (!isOwner || can('ownership:transfer'))

                    return (
                      <tr key={m.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                        <td className="px-4 py-3">
                          <p className="font-medium text-[var(--text-primary)]">
                            {m.displayName || m.email} {isSelf && <span className="text-[11px] text-[var(--text-muted)]">(you)</span>}
                          </p>
                          <p className="font-mono-tabular text-[12px] text-[var(--text-muted)]">{m.email}</p>
                        </td>
                        <td className="px-4 py-3">
                          {canManageRow && !isOwner ? (
                            <Select
                              className="w-36 h-8"
                              value={m.role}
                              onChange={(e) => handleRoleChange(m, e.target.value as WorkspaceRole)}
                            >
                              <option value="ADMIN">Admin</option>
                              <option value="ACCOUNTANT">Accountant</option>
                              <option value="VIEWER">Viewer</option>
                            </Select>
                          ) : (
                            <span className="font-mono-tabular text-[12px] text-[var(--text-primary)]">
                              {m.role}
                            </span>
                          )}
                        </td>
                        <td className="px-4 py-3">
                          <StatusDot tone={statusTone(m.status)} label={formatStatusLabel(m.status)} />
                        </td>
                        <td className="px-4 py-3 text-right">
                          <div className="inline-flex items-center gap-1.5">
                            {can('ownership:transfer') && !isOwner && m.status === 'ACTIVE' && (
                              <Button variant="ghost" size="sm" onClick={() => setTransferTarget(m)}>
                                Make owner
                              </Button>
                            )}
                            {canManageRow && !isSelf && m.status === 'ACTIVE' && (
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={async () => {
                                  try {
                                    await tenantApi.suspendMember(m.id)
                                    toast.success('Member suspended')
                                    await loadTeam()
                                  } catch (err: any) {
                                    toast.error(err?.message || 'Failed')
                                  }
                                }}
                              >
                                Suspend
                              </Button>
                            )}
                            {canManageRow && m.status === 'SUSPENDED' && (
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={async () => {
                                  try {
                                    await tenantApi.reactivateMember(m.id)
                                    toast.success('Member reactivated')
                                    await loadTeam()
                                  } catch (err: any) {
                                    toast.error(err?.message || 'Failed')
                                  }
                                }}
                              >
                                Reactivate
                              </Button>
                            )}
                            {canManageRow && !isSelf && (
                              <button
                                onClick={async () => {
                                  if (!window.confirm(`Remove ${m.email}?`)) return
                                  try {
                                    await tenantApi.removeMember(m.id)
                                    toast.success('Member removed')
                                    await loadTeam()
                                  } catch (err: any) {
                                    toast.error(err?.message || 'Failed')
                                  }
                                }}
                                className="w-7 h-7 rounded-[6px] inline-flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] cursor-pointer"
                                title="Remove member"
                              >
                                <Trash2 size={14} strokeWidth={1.5} />
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          </div>

          {can('members:invite') && invites.length > 0 && (
            <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] overflow-hidden">
              <div className="px-4 py-3 border-b border-[var(--hairline)] text-[13px] font-medium text-[var(--text-primary)]">
                Invitations
              </div>
              <div className="overflow-x-auto">
                <table className="w-full text-[13px]">
                  <tbody>
                    {invites.map((inv) => (
                      <tr key={inv.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-primary)]">
                          {inv.email}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)]">
                          {inv.role}
                        </td>
                        <td className="px-4 py-3">
                          <StatusDot tone={statusTone(inv.status)} label={formatStatusLabel(inv.status)} />
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)]">
                          Expires {formatDateTime(inv.expiresAt)}
                        </td>
                        <td className="px-4 py-3 text-right">
                          {inv.status === 'INVITED' && (
                            <div className="inline-flex items-center gap-1.5">
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={async () => {
                                  try {
                                    const updated = await tenantApi.resendInvitation(inv.id)
                                    if (updated.inviteUrl) handleCopy(updated.inviteUrl)
                                    else toast.success('Invitation resent')
                                    await loadTeam()
                                  } catch (err: any) {
                                    toast.error(err?.message || 'Could not resend')
                                  }
                                }}
                              >
                                <RefreshCw size={13} strokeWidth={1.5} />
                                Resend
                              </Button>
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={async () => {
                                  try {
                                    await tenantApi.revokeInvitation(inv.id)
                                    toast.success('Invitation revoked')
                                    await loadTeam()
                                  } catch (err: any) {
                                    toast.error(err?.message || 'Could not revoke')
                                  }
                                }}
                              >
                                Revoke
                              </Button>
                            </div>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </div>
      )}

      {/* Tab 3: Immutable Audit Log */}
      {tab === 'audit' && can('audit:read') && (
        <div className="space-y-4">
          <Input
            placeholder="Filter by action (e.g. MEMBER_ROLE_CHANGED)"
            className="max-w-sm font-mono-tabular"
            value={auditAction}
            onChange={(e) => { setAuditAction(e.target.value); setAuditPage(0) }}
          />
          <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-[13px]">
                <thead>
                  <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                    <th className="px-4 py-3 font-medium">Time</th>
                    <th className="px-4 py-3 font-medium">Action</th>
                    <th className="px-4 py-3 font-medium">Actor</th>
                    <th className="px-4 py-3 font-medium">Target</th>
                    <th className="px-4 py-3 font-medium">Correlation</th>
                  </tr>
                </thead>
                <tbody>
                  {auditRows.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="px-4 py-8 text-center text-[var(--text-muted)]">
                        No audit entries found.
                      </td>
                    </tr>
                  ) : (
                    auditRows.map((entry) => (
                      <tr key={entry.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)] whitespace-nowrap">
                          {formatDateTime(entry.createdAt)}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-primary)]">
                          {entry.action}
                        </td>
                        <td className="px-4 py-3 text-[var(--text-secondary)]">
                          {entry.actorEmail || entry.actorSub}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)]">
                          {entry.targetType}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[11px] text-[var(--text-muted)]">
                          {entry.correlationId ? entry.correlationId.slice(0, 8) : '—'}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
            <Pagination page={auditPage} totalPages={auditTotalPages} totalElements={auditTotal} onPageChange={setAuditPage} />
          </div>
        </div>
      )}

      {/* Tab 4: PDF Queue DLQ & Email Outbox */}
      {tab === 'queues' && (
        <div className="space-y-6">
          {can('settings:manage') && (
            <div className="invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden">
              <div className="px-4 py-3 border-b border-[var(--hairline)] flex items-center justify-between">
                <h3 className="text-[14px] font-medium text-[var(--text-primary)]">Failed PDF exports</h3>
                <Button variant="ghost" size="sm" onClick={loadQueues}>
                  <RefreshCw size={13} strokeWidth={1.5} />
                  Refresh
                </Button>
              </div>
              {dlqJobs.length === 0 ? (
                <p className="px-4 py-6 text-[13px] text-[var(--text-muted)] text-center">
                  All invoice PDFs exported cleanly.
                </p>
              ) : (
                <table className="w-full text-[13px]">
                  <tbody>
                    {dlqJobs.map((j) => (
                      <tr key={j.jobId} className="border-b last:border-b-0 border-[var(--hairline)]">
                        <td className="px-4 py-3 font-mono-tabular text-[12px]">{j.invoiceId.slice(0, 8)}</td>
                        <td className="px-4 py-3 text-[var(--negative)] text-[12px]">{j.lastError || 'Export failed after retries'}</td>
                        <td className="px-4 py-3 text-right">
                          <Button
                            variant="secondary"
                            size="sm"
                            onClick={async () => {
                              try {
                                await pdfApi.retryDlq(j.jobId)
                                toast.success('Export restarted')
                                await loadQueues()
                              } catch (err: any) {
                                toast.error(err?.message || 'Retry failed')
                              }
                            }}
                          >
                            <RotateCcw size={13} strokeWidth={1.5} />
                            Retry export
                          </Button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
            </div>
          )}

          <div className="invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden">
            <div className="px-4 py-3 border-b border-[var(--hairline)] flex items-center gap-2 text-[14px] font-medium text-[var(--text-primary)]">
              <Mail size={15} strokeWidth={1.5} className="text-[var(--text-muted)]" />
              Email delivery log
            </div>
            {emailLogs.length === 0 ? (
              <p className="px-4 py-6 text-[13px] text-[var(--text-muted)] text-center">
                No emails sent yet.
              </p>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-[13px]">
                  <tbody>
                    {emailLogs.map((e) => (
                      <tr key={e.id} className="border-b last:border-b-0 border-[var(--hairline)]">
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-primary)]">{e.recipientEmail}</td>
                        <td className="px-4 py-3 text-[var(--text-secondary)]">
                          <div className="flex items-center gap-2">
                            <span>{e.subject}</span>
                            {e.hasAttachment && (
                              <span
                                className="inline-flex items-center px-1.5 py-0.5 rounded-[5px] bg-[var(--accent-soft)] text-[var(--accent)] font-mono-tabular text-[10px] font-medium shrink-0"
                                title={e.attachmentFilename || 'PDF attached'}
                              >
                                PDF
                              </span>
                            )}
                          </div>
                        </td>
                        <td className="px-4 py-3">
                          <StatusDot
                            tone={e.status === 'SENT' ? 'green' : statusTone(e.status)}
                            label={formatStatusLabel(e.status)}
                          />
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)]">{formatDateTime(e.createdAt)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Tab 5: Appearance */}
      {tab === 'appearance' && (
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 max-w-xl">
          {[
            { dark: false, label: 'Ivory light', desc: 'Warm archival paper with burnt amber accents', icon: Sun, previewBg: '#F7F5F0', previewCard: '#FFFFFF', previewAccent: '#C84E06' },
            { dark: true, label: 'Obsidian dark', desc: 'Matte obsidian surfaces with luminous amber accents', icon: Moon, previewBg: '#08080A', previewCard: '#111114', previewAccent: '#FF6B00' },
          ].map((opt) => {
            const Icon = opt.icon
            const selected = isDark === opt.dark
            return (
              <button
                key={opt.label}
                onClick={() => setDark(opt.dark)}
                className={`text-left rounded-[14px] border p-4 transition-colors cursor-pointer space-y-3 ${
                  selected
                    ? 'border-[var(--accent)] bg-[var(--bg-surface)]'
                    : 'border-[var(--hairline)] bg-[var(--bg-surface)] hover:border-[var(--hairline-strong)]'
                }`}
              >
                <div
                  className="h-20 rounded-[10px] p-3 flex items-end justify-between border border-black/10"
                  style={{ background: opt.previewBg }}
                >
                  <div className="w-16 h-8 rounded-[6px]" style={{ background: opt.previewCard }} />
                  <div className="w-6 h-6 rounded-full" style={{ background: opt.previewAccent }} />
                </div>
                <div className="flex items-center gap-2 text-[14px] font-medium text-[var(--text-primary)]">
                  <Icon size={15} strokeWidth={1.5} />
                  {opt.label}
                </div>
                <p className="text-[12px] text-[var(--text-secondary)]">{opt.desc}</p>
              </button>
            )
          })}
          <div className="sm:col-span-2 pt-2">
            <Button variant="ghost" size="sm" onClick={signOut}>
              Sign out
            </Button>
          </div>
        </div>
      )}

      {/* Invite Modal */}
      <Modal
        open={inviteOpen}
        onClose={() => setInviteOpen(false)}
        title="Invite team member"
        description="Creates an expiring 7-day invite link tied to their verified Asgardeo email."
        footer={
          lastInviteUrl ? (
            <Button variant="primary" onClick={() => setInviteOpen(false)}>Done</Button>
          ) : (
            <>
              <Button variant="secondary" onClick={() => setInviteOpen(false)}>Cancel</Button>
              <Button variant="accent" type="submit" form="invite-member-form">Create invite</Button>
            </>
          )
        }
      >
        {lastInviteUrl ? (
          <div className="space-y-3">
            <p className="text-[13px] text-[var(--text-secondary)]">
              Copy this one-time link (only shown once — tokens are SHA-256 hashed on the server):
            </p>
            <div className="flex items-center gap-2">
              <Input readOnly className="font-mono-tabular text-[12px]" value={lastInviteUrl} />
              <Button variant="secondary" onClick={() => handleCopy(lastInviteUrl)}>
                <Copy size={14} strokeWidth={1.5} />
              </Button>
            </div>
          </div>
        ) : (
          <form id="invite-member-form" onSubmit={handleInvite} className="space-y-4">
            <Field label="Email address">
              <Input
                type="email"
                required
                placeholder="teammate@company.com"
                value={inviteEmail}
                onChange={(e) => setInviteEmail(e.target.value)}
              />
            </Field>
            <Field label="Role">
              <Select
                value={inviteRole}
                onChange={(e) => setInviteRole(e.target.value as Exclude<WorkspaceRole, 'OWNER'>)}
              >
                <option value="ADMIN">Admin</option>
                <option value="ACCOUNTANT">Accountant</option>
                <option value="VIEWER">Viewer</option>
              </Select>
            </Field>
          </form>
        )}
      </Modal>

      {/* Transfer Ownership Modal */}
      <Modal
        open={Boolean(transferTarget)}
        onClose={() => setTransferTarget(null)}
        title="Transfer ownership"
        description={
          transferTarget
            ? `Promote ${transferTarget.email} to Owner and step down to Admin.`
            : undefined
        }
        footer={
          <>
            <Button variant="secondary" onClick={() => setTransferTarget(null)}>Cancel</Button>
            <Button variant="danger" onClick={handleTransferOwnership}>Confirm transfer</Button>
          </>
        }
      >
        <p className="text-[13px] text-[var(--text-secondary)]">
          This runs atomically under a workspace row lock. Both workspace tokens rotate immediately on next refresh.
        </p>
      </Modal>
    </div>
  )
}
