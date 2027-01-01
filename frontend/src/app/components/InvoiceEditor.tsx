import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { ArrowLeft, Download, Mail, Plus, Save, Send, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import {
  customerApi,
  generateAndDownloadInvoicePdf,
  invoiceApi,
  pdfApi,
  productApi,
} from '../services/invoxApi'
import { formatDate, formatMoney, newIdempotencyKey } from '../lib/format'
import type { Customer, Invoice, InvoiceItem, Product } from '../types'
import {
  Button,
  Field,
  Input,
  Select,
  StatusDot,
  Textarea,
  formatStatusLabel,
  statusTone,
} from './UiPrimitives'

function round2(n: number): number {
  return Math.round((n + Number.EPSILON) * 100) / 100
}

export function InvoiceEditor() {
  const { id } = useParams()
  const isNew = !id || id === 'new'
  const navigate = useNavigate()
  const { currentWorkspace, can } = useApp()

  const [customers, setCustomers] = useState<Customer[]>([])
  const [products, setProducts] = useState<Product[]>([])
  const [existing, setExisting] = useState<Invoice | null>(null)
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)
  const [sendingEmail, setSendingEmail] = useState(false)
  const sendingEmailRef = useRef(false)

  const [customerId, setCustomerId] = useState('')
  const [issueDate, setIssueDate] = useState(() => new Date().toISOString().slice(0, 10))
  const [dueDate, setDueDate] = useState(() => {
    const d = new Date()
    d.setDate(d.getDate() + 30)
    return d.toISOString().slice(0, 10)
  })
  const [discountAmount, setDiscountAmount] = useState('0')
  const [notes, setNotes] = useState('')
  const [paymentInstructions, setPaymentInstructions] = useState('')
  const [items, setItems] = useState<InvoiceItem[]>([
    { description: '', quantity: 1, unitPrice: 0, taxRate: 0 },
  ])

  useEffect(() => {
    if (!currentWorkspace) return
    let active = true
    setLoading(true)
    Promise.all([
      customerApi.list({ active: true, page: 0, size: 100 }),
      productApi.list({ active: true, page: 0, size: 100 }),
      isNew ? Promise.resolve(null) : invoiceApi.get(id!),
    ])
      .then(([custRes, prodRes, invRes]) => {
        if (!active) return
        setCustomers(custRes?.content || [])
        setProducts(prodRes?.content || [])
        if (invRes) {
          setExisting(invRes)
          setCustomerId(invRes.customerId)
          setIssueDate(invRes.issueDate)
          setDueDate(invRes.dueDate)
          setDiscountAmount(String(invRes.discountAmount ?? 0))
          setNotes(invRes.notes || '')
          setPaymentInstructions(invRes.paymentInstructions || '')
          setItems(invRes.items.length > 0 ? invRes.items : [{ description: '', quantity: 1, unitPrice: 0, taxRate: 0 }])
        }
      })
      .catch((err: any) => toast.error(err?.message || 'Failed to load invoice data'))
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [currentWorkspace?.id, id, isNew])

  const selectedCustomer = useMemo(
    () => customers.find((c) => c.id === customerId) || null,
    [customers, customerId]
  )

  const currency = existing?.currency || currentWorkspace?.currency || 'USD'
  const readOnly = Boolean(existing && existing.status !== 'DRAFT') || !can('invoices:write')

  const totals = useMemo(() => {
    let subtotal = 0
    let taxTotal = 0
    const computed = items.map((item) => {
      const lineSub = round2(Number(item.quantity || 0) * Number(item.unitPrice || 0))
      const lineTax = round2(lineSub * (Number(item.taxRate || 0) / 100))
      subtotal = round2(subtotal + lineSub)
      taxTotal = round2(taxTotal + lineTax)
      return { ...item, lineSubtotal: lineSub, lineTax, lineTotal: round2(lineSub + lineTax) }
    })
    const discount = Math.max(0, round2(Number(discountAmount || 0)))
    const total = Math.max(0, round2(subtotal - discount + taxTotal))
    return { computed, subtotal, discount, taxTotal, total }
  }, [items, discountAmount])

  if (!currentWorkspace) return null
  const base = `/${currentWorkspace.slug}`

  const updateItem = (idx: number, patch: Partial<InvoiceItem>) => {
    setItems((prev) => prev.map((row, i) => (i === idx ? { ...row, ...patch } : row)))
  }

  const pickProduct = (idx: number, productId: string) => {
    const prod = products.find((p) => p.id === productId)
    if (!prod) return
    updateItem(idx, {
      productId: prod.id,
      sku: prod.sku || undefined,
      description: prod.name,
      unit: prod.unit,
      unitPrice: Number(prod.unitPrice),
      taxRate: Number(prod.taxRate),
    })
  }

  const buildAddress = (c: Customer | null) => {
    if (!c) return existing?.customerAddress || undefined
    return [c.addressLine1, c.addressLine2, c.city, c.state, c.postalCode, c.country]
      .filter(Boolean)
      .join(', ') || undefined
  }

  const saveDraft = async (): Promise<Invoice | null> => {
    if (!customerId) {
      toast.error('Select a customer')
      return null
    }
    const validItems = items.filter((i) => i.description.trim())
    if (validItems.length === 0) {
      toast.error('Add at least one line item')
      return null
    }
    setSaving(true)
    try {
      const payload = {
        customerId,
        customerName: selectedCustomer?.name || existing?.customerName || 'Customer',
        customerEmail: selectedCustomer?.email || existing?.customerEmail || undefined,
        customerAddress: buildAddress(selectedCustomer),
        currency,
        issueDate,
        dueDate,
        discountAmount: Number(discountAmount) || 0,
        notes: notes.trim() || undefined,
        paymentInstructions: paymentInstructions.trim() || undefined,
        expectedVersion: existing?.version,
        items: validItems.map((it, idx) => ({
          productId: it.productId || null,
          sku: it.sku || null,
          description: it.description.trim(),
          unit: it.unit || null,
          quantity: Number(it.quantity),
          unitPrice: Number(it.unitPrice),
          taxRate: Number(it.taxRate || 0),
          sortOrder: idx,
        })),
      }
      const saved = isNew
        ? await invoiceApi.create(payload)
        : await invoiceApi.update(existing!.id, payload)
      setExisting(saved)
      toast.success(isNew ? 'Draft saved' : 'Changes saved')
      if (isNew) {
        navigate(`${base}/invoices/${saved.id}`, { replace: true })
      }
      return saved
    } catch (err: any) {
      toast.error(err?.message || 'Could not save invoice')
      return null
    } finally {
      setSaving(false)
    }
  }

  const handleIssue = async () => {
    const draft = readOnly ? existing : await saveDraft()
    if (!draft) return
    setSaving(true)
    try {
      const issued = await invoiceApi.issue(draft.id)
      setExisting(issued)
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
    } catch (err: any) {
      toast.error(err?.message || 'Could not issue invoice')
    } finally {
      setSaving(false)
    }
  }

  const handleSendEmail = async () => {
    if (!existing || !existing.customerEmail || sendingEmailRef.current) return
    sendingEmailRef.current = true
    setSendingEmail(true)
    try {
      await pdfApi.sendInvoiceIssuedEmail(
        {
          invoiceId: existing.id,
          customerEmail: existing.customerEmail,
          workspaceName: currentWorkspace.name,
          attachPdf: true,
        },
        `invoice-resend:${existing.id}:${newIdempotencyKey()}`
      )
      toast.success(`Invoice email & PDF queued for ${existing.customerEmail}`)
    } catch (err: any) {
      toast.error(err?.message || 'Could not queue invoice email')
    } finally {
      sendingEmailRef.current = false
      setSendingEmail(false)
    }
  }

  const handlePdf = async () => {
    if (!existing) return
    const toastId = toast.loading('Preparing your PDF…')
    try {
      await generateAndDownloadInvoicePdf(
        existing.id,
        `${existing.invoiceNumber || existing.id}.pdf`,
        (s) => toast.loading(`PDF status: ${formatStatusLabel(s)}`, { id: toastId })
      )
      toast.success('PDF downloaded', { id: toastId })
    } catch (err: any) {
      toast.error(err?.message || 'Could not generate PDF', { id: toastId })
    }
  }

  if (loading) {
    return <p className="text-[13px] text-[var(--text-muted)] py-8">Loading invoice…</p>
  }

  return (
    <div className="space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <Button variant="ghost" size="sm" onClick={() => navigate(`${base}/invoices`)}>
            <ArrowLeft size={14} strokeWidth={1.5} />
            Invoices
          </Button>
          <span className="font-mono-tabular text-[15px] font-medium text-[var(--text-primary)]">
            {existing?.invoiceNumber || 'New draft'}
          </span>
          {existing && (
            <StatusDot tone={statusTone(existing.status)} label={formatStatusLabel(existing.status)} />
          )}
        </div>

        <div className="flex items-center gap-2">
          {existing && existing.status !== 'DRAFT' && existing.status !== 'VOID' && can('invoices:issue') && (
            <Button
              variant="secondary"
              size="sm"
              disabled={sendingEmail || !existing.customerEmail}
              title={!existing.customerEmail ? 'Customer has no email address' : 'Send invoice HTML email with PDF attached'}
              onClick={handleSendEmail}
            >
              <Mail size={14} strokeWidth={1.5} />
              {sendingEmail ? 'Queuing…' : 'Resend email'}
            </Button>
          )}
          {existing && can('pdf:download') && (
            <Button variant="secondary" size="sm" onClick={handlePdf}>
              <Download size={14} strokeWidth={1.5} />
              PDF
            </Button>
          )}
          {!readOnly && (
            <Button variant="secondary" size="sm" disabled={saving} onClick={saveDraft}>
              <Save size={14} strokeWidth={1.5} />
              Save draft
            </Button>
          )}
          {(!existing || existing.status === 'DRAFT') && can('invoices:issue') && (
            <Button variant="accent" size="sm" disabled={saving} onClick={handleIssue}>
              <Send size={14} strokeWidth={1.5} />
              Issue invoice
            </Button>
          )}
        </div>
      </div>

      {/* Split View: Compact Form (left) + Crisp Paper Invoice Preview (right) */}
      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6 items-start">
        <div className="xl:col-span-6 rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] p-5 space-y-5">
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div className="sm:col-span-1">
              <Field label="Customer">
                <Select
                  disabled={readOnly}
                  value={customerId}
                  onChange={(e) => setCustomerId(e.target.value)}
                >
                  <option value="">Select customer…</option>
                  {customers.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name}
                    </option>
                  ))}
                </Select>
              </Field>
            </div>
            <Field label="Issue date">
              <Input
                type="date"
                disabled={readOnly}
                className="font-mono-tabular"
                value={issueDate}
                onChange={(e) => setIssueDate(e.target.value)}
              />
            </Field>
            <Field label="Due date">
              <Input
                type="date"
                disabled={readOnly}
                className="font-mono-tabular"
                value={dueDate}
                onChange={(e) => setDueDate(e.target.value)}
              />
            </Field>
          </div>

          {/* Line items */}
          <div className="space-y-3">
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[var(--text-secondary)]">
                Line items
              </span>
              {!readOnly && (
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() =>
                    setItems((prev) => [
                      ...prev,
                      { description: '', quantity: 1, unitPrice: 0, taxRate: 0 },
                    ])
                  }
                >
                  <Plus size={14} strokeWidth={1.5} />
                  Add line
                </Button>
              )}
            </div>

            {items.map((item, idx) => (
              <div
                key={idx}
                className="rounded-[10px] border border-[var(--hairline)] bg-[var(--bg-canvas)] p-3 space-y-2.5"
              >
                <div className="flex items-center gap-2">
                  {!readOnly && products.length > 0 && (
                    <Select
                      className="w-40 flex-shrink-0"
                      value={item.productId || ''}
                      onChange={(e) => pickProduct(idx, e.target.value)}
                    >
                      <option value="">From catalog</option>
                      {products.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name}
                        </option>
                      ))}
                    </Select>
                  )}
                  <Input
                    disabled={readOnly}
                    placeholder="Description"
                    value={item.description}
                    onChange={(e) => updateItem(idx, { description: e.target.value })}
                  />
                  {!readOnly && items.length > 1 && (
                    <button
                      onClick={() => setItems((prev) => prev.filter((_, i) => i !== idx))}
                      className="w-8 h-8 rounded-[7px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] flex-shrink-0 cursor-pointer"
                      aria-label="Remove line"
                    >
                      <Trash2 size={14} strokeWidth={1.5} />
                    </button>
                  )}
                </div>
                <div className="grid grid-cols-3 gap-2.5">
                  <Field label="Qty">
                    <Input
                      type="number"
                      min="0.001"
                      step="any"
                      disabled={readOnly}
                      className="font-mono-tabular"
                      value={item.quantity}
                      onChange={(e) => updateItem(idx, { quantity: Number(e.target.value) })}
                    />
                  </Field>
                  <Field label={`Unit (${currency})`}>
                    <Input
                      type="number"
                      min="0"
                      step="0.01"
                      disabled={readOnly}
                      className="font-mono-tabular"
                      value={item.unitPrice}
                      onChange={(e) => updateItem(idx, { unitPrice: Number(e.target.value) })}
                    />
                  </Field>
                  <Field label="Tax %">
                    <Input
                      type="number"
                      min="0"
                      max="100"
                      step="0.1"
                      disabled={readOnly}
                      className="font-mono-tabular"
                      value={item.taxRate}
                      onChange={(e) => updateItem(idx, { taxRate: Number(e.target.value) })}
                    />
                  </Field>
                </div>
              </div>
            ))}
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-2 border-t border-[var(--hairline)]">
            <Field label={`Discount (${currency})`}>
              <Input
                type="number"
                min="0"
                step="0.01"
                disabled={readOnly}
                className="font-mono-tabular"
                value={discountAmount}
                onChange={(e) => setDiscountAmount(e.target.value)}
              />
            </Field>
          </div>

          <Field label="Notes">
            <Textarea
              disabled={readOnly}
              placeholder="Thank you for your business."
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
            />
          </Field>

          <Field label="Payment instructions">
            <Textarea
              disabled={readOnly}
              placeholder="Bank name, account number, SWIFT."
              value={paymentInstructions}
              onChange={(e) => setPaymentInstructions(e.target.value)}
            />
          </Field>
        </div>

        {/* Live Paper Preview */}
        <div className="xl:col-span-6 invox-paper-invoice rounded-[14px] p-7 sm:p-9 shadow-[var(--shadow-md)] space-y-8">
          <div className="flex items-start justify-between gap-4 border-b border-black/10 pb-5">
            <div>
              <p className="text-[18px] font-medium tracking-[-0.02em] text-[#141413]">
                {currentWorkspace.name}
              </p>
              <p className="font-mono-tabular text-[11px] text-[#767168] mt-1">
                {currency} Ledger
              </p>
            </div>
            <div className="text-right">
              <p className="font-mono-tabular text-[12px] tracking-[0.06em] text-[#C84E06] font-medium">
                INVOICE
              </p>
              <p className="font-mono-tabular text-[14px] text-[#141413] mt-0.5">
                {existing?.invoiceNumber || 'DRAFT'}
              </p>
            </div>
          </div>

          <div className="grid grid-cols-2 gap-6 text-[12px]">
            <div>
              <p className="text-[#767168] mb-1">Bill to</p>
              <p className="text-[14px] font-medium text-[#141413]">
                {selectedCustomer?.name || existing?.customerName || '—'}
              </p>
              <p className="text-[#59554E] mt-0.5">
                {selectedCustomer?.email || existing?.customerEmail || ''}
              </p>
              <p className="text-[#767168] mt-0.5">{buildAddress(selectedCustomer) || ''}</p>
            </div>
            <div className="text-right space-y-1 font-mono-tabular">
              <div className="flex justify-end gap-4">
                <span className="text-[#767168]">Issued</span>
                <span className="text-[#141413]">{formatDate(issueDate)}</span>
              </div>
              <div className="flex justify-end gap-4">
                <span className="text-[#767168]">Due</span>
                <span className="text-[#141413]">{formatDate(dueDate)}</span>
              </div>
            </div>
          </div>

          <table className="w-full text-[12px]">
            <thead>
              <tr className="border-b border-black/10 text-[#767168] text-left">
                <th className="py-2 font-medium">Description</th>
                <th className="py-2 font-medium text-right">Qty</th>
                <th className="py-2 font-medium text-right">Price</th>
                <th className="py-2 font-medium text-right">Tax</th>
                <th className="py-2 font-medium text-right">Total</th>
              </tr>
            </thead>
            <tbody>
              {totals.computed.map((row, idx) => (
                <tr key={idx} className="border-b border-black/5">
                  <td className="py-2.5 text-[#141413]">{row.description || 'Line item'}</td>
                  <td className="py-2.5 text-right font-mono-tabular text-[#59554E]">
                    {row.quantity}
                  </td>
                  <td className="py-2.5 text-right font-mono-tabular text-[#59554E]">
                    {formatMoney(row.unitPrice, currency)}
                  </td>
                  <td className="py-2.5 text-right font-mono-tabular text-[#59554E]">
                    {row.taxRate}%
                  </td>
                  <td className="py-2.5 text-right font-mono-tabular text-[#141413]">
                    {formatMoney(row.lineTotal, currency)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>

          <div className="flex justify-end">
            <div className="w-64 space-y-1.5 text-[12px]">
              <div className="flex justify-between text-[#59554E]">
                <span>Subtotal</span>
                <span className="font-mono-tabular">{formatMoney(totals.subtotal, currency)}</span>
              </div>
              {totals.discount > 0 && (
                <div className="flex justify-between text-[#59554E]">
                  <span>Discount</span>
                  <span className="font-mono-tabular">
                    -{formatMoney(totals.discount, currency)}
                  </span>
                </div>
              )}
              <div className="flex justify-between text-[#59554E]">
                <span>Tax</span>
                <span className="font-mono-tabular">{formatMoney(totals.taxTotal, currency)}</span>
              </div>
              <div className="flex justify-between pt-2 border-t border-black/15 text-[15px] font-medium text-[#141413]">
                <span>Total</span>
                <span className="font-mono-tabular">{formatMoney(totals.total, currency)}</span>
              </div>
              {existing && Number(existing.amountPaid) > 0 && (
                <>
                  <div className="flex justify-between text-[#15803D]">
                    <span>Paid</span>
                    <span className="font-mono-tabular">
                      -{formatMoney(existing.amountPaid, currency)}
                    </span>
                  </div>
                  <div className="flex justify-between font-medium text-[#141413]">
                    <span>Balance due</span>
                    <span className="font-mono-tabular">
                      {formatMoney(existing.balanceDue, currency)}
                    </span>
                  </div>
                </>
              )}
            </div>
          </div>

          {(notes || paymentInstructions) && (
            <div className="pt-4 border-t border-black/10 grid grid-cols-1 sm:grid-cols-2 gap-4 text-[11px] text-[#59554E]">
              {notes && (
                <div>
                  <p className="font-medium text-[#141413] mb-0.5">Notes</p>
                  <p className="whitespace-pre-line">{notes}</p>
                </div>
              )}
              {paymentInstructions && (
                <div>
                  <p className="font-medium text-[#141413] mb-0.5">Payment details</p>
                  <p className="whitespace-pre-line">{paymentInstructions}</p>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
