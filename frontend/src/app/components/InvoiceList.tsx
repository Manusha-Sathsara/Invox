import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import {
  Copy,
  Download,
  FileText,
  Mail,
  Plus,
  Search,
  Send,
  Trash2,
  Ban,
  CreditCard,
} from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import {
  generateAndDownloadInvoicePdf,
  invoiceApi,
  paymentApi,
  pdfApi,
} from '../services/invoxApi'
import { formatDate, formatMoney, newIdempotencyKey } from '../lib/format'
import type { Invoice, InvoiceStatus, PaymentMethod } from '../types'
import {
  Button,
  EmptyState,
  Field,
  Input,
  Modal,
  Pagination,
  Select,
  SkeletonRow,
  StatusDot,
  formatStatusLabel,
  statusTone,
} from './UiPrimitives'
import { SPRING_INDICATOR } from '../lib/motion'

const TABS: Array<{ id: InvoiceStatus | ''; label: string }> = [
  { id: '', label: 'All' },
  { id: 'DRAFT', label: 'Draft' },
  { id: 'SENT', label: 'Sent' },
  { id: 'PARTIAL', label: 'Partial' },
  { id: 'PAID', label: 'Paid' },
  { id: 'OVERDUE', label: 'Overdue' },
  { id: 'VOID', label: 'Void' },
]

export function InvoiceList() {
  const { currentWorkspace, can } = useApp()
  const navigate = useNavigate()
  const [status, setStatus] = useState<InvoiceStatus | ''>('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [rows, setRows] = useState<Invoice[]>([])
  const [totalPages, setTotalPages] = useState(0)
  const [totalElements, setTotalElements] = useState(0)
  const [loading, setLoading] = useState(true)
  const [busyId, setBusyId] = useState<string | null>(null)
  const [sendingEmailId, setSendingEmailId] = useState<string | null>(null)
  const sendingEmailIdsRef = useRef<Set<string>>(new Set())

  const [payTarget, setPayTarget] = useState<Invoice | null>(null)
  const [payAmount, setPayAmount] = useState('')
  const [payMethod, setPayMethod] = useState<PaymentMethod>('BANK_TRANSFER')
  const [payRef, setPayRef] = useState('')
  const [payDate, setPayDate] = useState(() => new Date().toISOString().slice(0, 10))
  const [payKey, setPayKey] = useState(() => newIdempotencyKey())

  const load = useCallback(async () => {
    if (!currentWorkspace) return
    setLoading(true)
    try {
      const res = await invoiceApi.list({
        status,
        q: query.trim() || undefined,
        page,
        size: 15,
      })
      setRows(res?.content || [])
      setTotalPages(res?.totalPages || 0)
      setTotalElements(res?.totalElements || 0)
    } catch (err: any) {
      toast.error(err?.message || 'Failed to load invoices')
    } finally {
      setLoading(false)
    }
  }, [currentWorkspace?.id, status, query, page])

  useEffect(() => {
    const t = setTimeout(load, query ? 220 : 0)
    return () => clearTimeout(t)
  }, [load, query])

  if (!currentWorkspace) return null
  const base = `/${currentWorkspace.slug}`

  const runAction = async (id: string, fn: () => Promise<unknown>, okMsg: string) => {
    setBusyId(id)
    try {
      await fn()
      toast.success(okMsg)
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Action failed')
    } finally {
      setBusyId(null)
    }
  }

  const handleIssueInvoice = async (inv: Invoice) => {
    setBusyId(inv.id)
    try {
      const issued = await invoiceApi.issue(inv.id)
      if (issued.customerEmail) {
        try {
          await pdfApi.sendInvoiceIssuedEmail(
            {
              invoiceId: issued.id,
              customerEmail: issued.customerEmail,
              workspaceName: currentWorkspace.name,
              attachPdf: true,
            },
            `invoice-issued:${issued.id}`
          )
          toast.success(`Issued ${issued.invoiceNumber} · Email & PDF queued for ${issued.customerEmail}`)
        } catch {
          toast.warning(`Issued ${issued.invoiceNumber}, but email failed to queue — use Resend email to retry`)
        }
      } else {
        toast.success(`Issued ${issued.invoiceNumber} (no customer email on file)`)
      }
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Could not issue invoice')
    } finally {
      setBusyId(null)
    }
  }

  const handleResendEmail = async (inv: Invoice) => {
    if (!inv.customerEmail || sendingEmailIdsRef.current.has(inv.id)) return
    sendingEmailIdsRef.current.add(inv.id)
    setSendingEmailId(inv.id)
    try {
      await pdfApi.sendInvoiceIssuedEmail(
        {
          invoiceId: inv.id,
          customerEmail: inv.customerEmail,
          workspaceName: currentWorkspace.name,
          attachPdf: true,
        },
        `invoice-resend:${inv.id}:${newIdempotencyKey()}`
      )
      toast.success(`Invoice email & PDF queued for ${inv.customerEmail}`)
    } catch (err: any) {
      toast.error(err?.message || 'Could not queue invoice email')
    } finally {
      sendingEmailIdsRef.current.delete(inv.id)
      setSendingEmailId((current) => (current === inv.id ? null : current))
    }
  }

  const handleDownloadPdf = async (inv: Invoice) => {
    setBusyId(inv.id)
    const toastId = toast.loading('Preparing your PDF…')
    try {
      await generateAndDownloadInvoicePdf(
        inv.id,
        `${inv.invoiceNumber || inv.id}.pdf`,
        (jobStatus) => toast.loading(`Export status: ${formatStatusLabel(jobStatus)}`, { id: toastId })
      )
      toast.success('PDF downloaded', { id: toastId })
    } catch (err: any) {
      toast.error(err?.message || 'Could not generate PDF', { id: toastId })
    } finally {
      setBusyId(null)
    }
  }

  const openPaymentModal = (inv: Invoice) => {
    setPayTarget(inv)
    setPayAmount(String(inv.balanceDue ?? inv.totalAmount))
    setPayMethod('BANK_TRANSFER')
    setPayRef('')
    setPayDate(new Date().toISOString().slice(0, 10))
    setPayKey(newIdempotencyKey())
  }

  const submitPayment = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!payTarget) return
    setBusyId(payTarget.id)
    try {
      const payment = await paymentApi.record(
        {
          invoiceId: payTarget.id,
          amount: Number(payAmount),
          method: payMethod,
          reference: payRef.trim() || undefined,
          paymentDate: payDate,
        },
        payKey
      )
      if (payment.status === 'PENDING_SYNC') {
        toast.warning('Payment saved as pending sync with invoice ledger.')
      } else {
        toast.success('Payment recorded')
      }
      setPayTarget(null)
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Could not record payment')
    } finally {
      setBusyId(null)
    }
  }

  return (
    <div className="space-y-5">
      {/* Toolbar */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-3">
        <div className="flex items-center gap-1 overflow-x-auto pb-1">
          {TABS.map((tab) => {
            const active = status === tab.id
            return (
              <button
                key={tab.label}
                onClick={() => {
                  setStatus(tab.id)
                  setPage(0)
                }}
                className={`relative h-8 px-3 rounded-[8px] text-[13px] whitespace-nowrap cursor-pointer transition-colors ${
                  active
                    ? 'text-[var(--text-primary)] font-medium'
                    : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                }`}
              >
                {active && (
                  <motion.span
                    layoutId="invoice-status-pill"
                    transition={SPRING_INDICATOR}
                    className="absolute inset-0 rounded-[8px] bg-[var(--bg-surface)] border border-[var(--hairline-strong)]"
                  />
                )}
                <span className="relative z-10">{tab.label}</span>
              </button>
            )
          })}
        </div>

        <div className="flex items-center gap-2">
          <div className="relative w-full md:w-64">
            <Search
              size={14}
              strokeWidth={1.5}
              className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]"
            />
            <Input
              placeholder="Search invoices"
              className="pl-8"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                setPage(0)
              }}
            />
          </div>
          {can('invoices:write') && (
            <Button variant="accent" onClick={() => navigate(`${base}/invoices/new`)}>
              <Plus size={14} strokeWidth={1.75} />
              New
            </Button>
          )}
        </div>
      </div>

      {/* Table */}
      {!loading && rows.length === 0 ? (
        <EmptyState
          icon={<FileText size={18} strokeWidth={1.5} />}
          title="No invoices found"
          description={
            status || query
              ? 'Try clearing your filter or search query.'
              : 'Create your first draft invoice to get started.'
          }
          action={
            can('invoices:write') ? (
              <Button variant="accent" onClick={() => navigate(`${base}/invoices/new`)}>
                <Plus size={14} strokeWidth={1.75} />
                Create invoice
              </Button>
            ) : undefined
          }
        />
      ) : (
        <div className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-[13px]">
              <thead>
                <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                  <th className="px-4 py-3 font-medium">Number</th>
                  <th className="px-4 py-3 font-medium">Customer</th>
                  <th className="px-4 py-3 font-medium">Issue</th>
                  <th className="px-4 py-3 font-medium">Due</th>
                  <th className="px-4 py-3 font-medium">Status</th>
                  <th className="px-4 py-3 font-medium text-right">Total</th>
                  <th className="px-4 py-3 font-medium text-right">Balance</th>
                  <th className="px-4 py-3 font-medium text-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                {loading
                  ? Array.from({ length: 5 }).map((_, i) => <SkeletonRow key={i} cols={8} />)
                  : rows.map((inv) => {
                      const isDraft = inv.status === 'DRAFT'
                      const canPay =
                        can('payments:record') &&
                        (inv.status === 'SENT' || inv.status === 'PARTIAL' || inv.status === 'OVERDUE')
                      const canVoid =
                        can('invoices:void') &&
                        (inv.status === 'SENT' || inv.status === 'OVERDUE') &&
                        Number(inv.amountPaid) === 0

                      return (
                        <tr
                          key={inv.id}
                          className="border-b last:border-b-0 border-[var(--hairline)] hover:bg-[var(--bg-raised)]/40 transition-colors"
                        >
                          <td
                            onClick={() => navigate(`${base}/invoices/${inv.id}`)}
                            className="px-4 py-3 font-mono-tabular text-[var(--text-primary)] cursor-pointer hover:text-[var(--accent)]"
                          >
                            {inv.invoiceNumber || 'Draft'}
                          </td>
                          <td className="px-4 py-3 text-[var(--text-primary)]">{inv.customerName}</td>
                          <td className="px-4 py-3 font-mono-tabular text-[var(--text-muted)]">
                            {formatDate(inv.issueDate)}
                          </td>
                          <td className="px-4 py-3 font-mono-tabular text-[var(--text-muted)]">
                            {formatDate(inv.dueDate)}
                          </td>
                          <td className="px-4 py-3">
                            <StatusDot
                              tone={statusTone(inv.status)}
                              label={formatStatusLabel(inv.status)}
                            />
                          </td>
                          <td className="px-4 py-3 text-right font-mono-tabular text-[var(--text-primary)]">
                            {formatMoney(inv.totalAmount, inv.currency)}
                          </td>
                          <td className="px-4 py-3 text-right font-mono-tabular text-[var(--text-secondary)]">
                            {formatMoney(inv.balanceDue, inv.currency)}
                          </td>
                          <td className="px-4 py-3">
                            <div className="flex items-center justify-end gap-1">
                              {isDraft && can('invoices:issue') && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() => void handleIssueInvoice(inv)}
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--accent)] hover:bg-[var(--accent-soft)] transition-colors cursor-pointer disabled:opacity-40"
                                  title="Issue invoice & email customer"
                                >
                                  <Send size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {!isDraft && inv.status !== 'VOID' && can('invoices:issue') && (
                                <button
                                  disabled={sendingEmailId === inv.id || !inv.customerEmail}
                                  onClick={() => void handleResendEmail(inv)}
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--accent)] hover:bg-[var(--accent-soft)] transition-colors cursor-pointer disabled:opacity-35 disabled:cursor-not-allowed"
                                  title={!inv.customerEmail ? 'Customer has no email address' : 'Send invoice email & PDF'}
                                >
                                  <Mail size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {canPay && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() => openPaymentModal(inv)}
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--positive)] hover:bg-[var(--positive-soft)] transition-colors cursor-pointer"
                                  title="Record payment"
                                >
                                  <CreditCard size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {can('pdf:download') && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() => handleDownloadPdf(inv)}
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
                                  title="Download PDF"
                                >
                                  <Download size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {can('invoices:write') && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() =>
                                    runAction(inv.id, () => invoiceApi.duplicate(inv.id), 'Duplicated as draft')
                                  }
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
                                  title="Duplicate"
                                >
                                  <Copy size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {canVoid && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() =>
                                    runAction(inv.id, () => invoiceApi.void(inv.id), 'Invoice voided')
                                  }
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] transition-colors cursor-pointer"
                                  title="Void invoice"
                                >
                                  <Ban size={14} strokeWidth={1.5} />
                                </button>
                              )}
                              {isDraft && can('invoices:write') && (
                                <button
                                  disabled={busyId === inv.id}
                                  onClick={() =>
                                    runAction(inv.id, () => invoiceApi.remove(inv.id), 'Draft deleted')
                                  }
                                  className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] transition-colors cursor-pointer"
                                  title="Delete draft"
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
          <Pagination
            page={page}
            totalPages={totalPages}
            totalElements={totalElements}
            onPageChange={setPage}
          />
        </div>
      )}

      {/* Record Payment Modal (idempotent) */}
      <Modal
        open={Boolean(payTarget)}
        onClose={() => setPayTarget(null)}
        title="Record payment"
        description={
          payTarget
            ? `${payTarget.invoiceNumber || 'Invoice'} · Balance ${formatMoney(payTarget.balanceDue, payTarget.currency)}`
            : undefined
        }
        footer={
          <>
            <Button variant="secondary" onClick={() => setPayTarget(null)}>
              Cancel
            </Button>
            <Button
              variant="accent"
              type="submit"
              form="record-payment-form"
              disabled={busyId === payTarget?.id}
            >
              Save payment
            </Button>
          </>
        }
      >
        <form id="record-payment-form" onSubmit={submitPayment} className="space-y-4">
          <div className="grid grid-cols-2 gap-3">
            <Field label={`Amount (${payTarget?.currency || 'USD'})`}>
              <Input
                type="number"
                step="0.01"
                min="0.01"
                max={payTarget?.balanceDue}
                required
                className="font-mono-tabular"
                value={payAmount}
                onChange={(e) => setPayAmount(e.target.value)}
              />
            </Field>
            <Field label="Date">
              <Input
                type="date"
                required
                className="font-mono-tabular"
                value={payDate}
                onChange={(e) => setPayDate(e.target.value)}
              />
            </Field>
          </div>
          <Field label="Method">
            <Select
              value={payMethod}
              onChange={(e) => setPayMethod(e.target.value as PaymentMethod)}
            >
              <option value="BANK_TRANSFER">Bank transfer</option>
              <option value="CARD">Card</option>
              <option value="CASH">Cash</option>
              <option value="CHECK">Check</option>
              <option value="OTHER">Other</option>
            </Select>
          </Field>
          <Field label="Reference" hint="Optional">
            <Input
              placeholder="TRX-2026-001"
              className="font-mono-tabular"
              value={payRef}
              onChange={(e) => setPayRef(e.target.value)}
            />
          </Field>
          <p className="text-[12px] text-[var(--text-muted)]">
            Protected against duplicate payment entries.
          </p>
        </form>
      </Modal>
    </div>
  )
}
