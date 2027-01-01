import { useCallback, useEffect, useState } from 'react'
import { Archive, Plus, RotateCcw, Search, Users } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { customerApi } from '../services/invoxApi'
import type { Customer } from '../types'
import {
  Button,
  Drawer,
  EmptyState,
  Field,
  Input,
  Pagination,
  SkeletonRow,
  StatusDot,
  Textarea,
} from './UiPrimitives'

export function CustomersView() {
  const { currentWorkspace, can } = useApp()
  const [query, setQuery] = useState('')
  const [showArchived, setShowArchived] = useState(false)
  const [page, setPage] = useState(0)
  const [rows, setRows] = useState<Customer[]>([])
  const [totalPages, setTotalPages] = useState(0)
  const [totalElements, setTotalElements] = useState(0)
  const [loading, setLoading] = useState(true)

  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<Customer | null>(null)
  const [form, setForm] = useState<Partial<Customer>>({})
  const [saving, setSaving] = useState(false)

  const load = useCallback(async () => {
    if (!currentWorkspace) return
    setLoading(true)
    try {
      const res = await customerApi.list({
        q: query.trim() || undefined,
        active: !showArchived,
        page,
        size: 15,
      })
      setRows(res?.content || [])
      setTotalPages(res?.totalPages || 0)
      setTotalElements(res?.totalElements || 0)
    } catch (err: any) {
      toast.error(err?.message || 'Failed to load customers')
    } finally {
      setLoading(false)
    }
  }, [currentWorkspace?.id, query, showArchived, page])

  useEffect(() => {
    const t = setTimeout(load, query ? 220 : 0)
    return () => clearTimeout(t)
  }, [load, query])

  if (!currentWorkspace) return null

  const openCreate = () => {
    setEditing(null)
    setForm({ name: '', email: '', phone: '', contactPerson: '', country: '', addressLine1: '', city: '', taxId: '', notes: '' })
    setDrawerOpen(true)
  }

  const openEdit = (c: Customer) => {
    setEditing(c)
    setForm({ ...c })
    setDrawerOpen(true)
  }

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault()
    setSaving(true)
    try {
      if (editing) {
        await customerApi.update(editing.id, form)
        toast.success('Customer updated')
      } else {
        await customerApi.create(form)
        toast.success('Customer created')
      }
      setDrawerOpen(false)
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Could not save customer')
    } finally {
      setSaving(false)
    }
  }

  const toggleArchive = async (c: Customer) => {
    try {
      if (c.active) {
        await customerApi.archive(c.id)
        toast.success('Customer archived')
      } else {
        await customerApi.restore(c.id)
        toast.success('Customer restored')
      }
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Action failed')
    }
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <Button
            variant={!showArchived ? 'secondary' : 'ghost'}
            size="sm"
            onClick={() => { setShowArchived(false); setPage(0) }}
          >
            Active
          </Button>
          <Button
            variant={showArchived ? 'secondary' : 'ghost'}
            size="sm"
            onClick={() => { setShowArchived(true); setPage(0) }}
          >
            Archived
          </Button>
        </div>
        <div className="flex items-center gap-2">
          <div className="relative w-full sm:w-64">
            <Search size={14} strokeWidth={1.5} className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]" />
            <Input
              placeholder="Search customers"
              className="pl-8"
              value={query}
              onChange={(e) => { setQuery(e.target.value); setPage(0) }}
            />
          </div>
          {can('customers:write') && (
            <Button variant="accent" onClick={openCreate}>
              <Plus size={14} strokeWidth={1.75} />
              Add customer
            </Button>
          )}
        </div>
      </div>

      {!loading && rows.length === 0 ? (
        <EmptyState
          icon={<Users size={18} strokeWidth={1.5} />}
          title={showArchived ? 'No archived customers' : 'No customers yet'}
          description={showArchived ? 'Archived accounts appear here.' : 'Add your first B2B client to start issuing invoices.'}
          action={
            !showArchived && can('customers:write') ? (
              <Button variant="accent" onClick={openCreate}>
                <Plus size={14} strokeWidth={1.75} />
                Add customer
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
                  <th className="px-4 py-3 font-medium">Name</th>
                  <th className="px-4 py-3 font-medium">Email</th>
                  <th className="px-4 py-3 font-medium">Contact</th>
                  <th className="px-4 py-3 font-medium">Country</th>
                  <th className="px-4 py-3 font-medium">Status</th>
                  <th className="px-4 py-3 font-medium text-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                {loading
                  ? Array.from({ length: 5 }).map((_, i) => <SkeletonRow key={i} cols={6} />)
                  : rows.map((c) => (
                      <tr
                        key={c.id}
                        className="border-b last:border-b-0 border-[var(--hairline)] hover:bg-[var(--bg-raised)]/40 transition-colors"
                      >
                        <td
                          onClick={() => can('customers:write') && openEdit(c)}
                          className={`px-4 py-3 font-medium text-[var(--text-primary)] ${can('customers:write') ? 'cursor-pointer hover:text-[var(--accent)]' : ''}`}
                        >
                          {c.name}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-secondary)]">
                          {c.email}
                        </td>
                        <td className="px-4 py-3 text-[var(--text-secondary)]">{c.contactPerson || '—'}</td>
                        <td className="px-4 py-3 text-[var(--text-muted)]">{c.country || '—'}</td>
                        <td className="px-4 py-3">
                          <StatusDot tone={c.active ? 'green' : 'neutral'} label={c.active ? 'Active' : 'Archived'} />
                        </td>
                        <td className="px-4 py-3 text-right">
                          {can('customers:write') && (
                            <button
                              onClick={() => toggleArchive(c)}
                              className="w-7 h-7 inline-flex items-center justify-center rounded-[6px] text-[var(--text-muted)] hover:bg-[var(--bg-raised)] hover:text-[var(--text-primary)] cursor-pointer"
                              title={c.active ? 'Archive' : 'Restore'}
                            >
                              {c.active ? <Archive size={14} strokeWidth={1.5} /> : <RotateCcw size={14} strokeWidth={1.5} />}
                            </button>
                          )}
                        </td>
                      </tr>
                    ))}
              </tbody>
            </table>
          </div>
          <Pagination page={page} totalPages={totalPages} totalElements={totalElements} onPageChange={setPage} />
        </div>
      )}

      <Drawer
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        title={editing ? 'Edit customer' : 'New customer'}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDrawerOpen(false)}>Cancel</Button>
            <Button variant="accent" type="submit" form="customer-form" disabled={saving}>
              {saving ? 'Saving…' : 'Save'}
            </Button>
          </>
        }
      >
        <form id="customer-form" onSubmit={handleSave} className="space-y-4">
          <Field label="Company name">
            <Input required value={form.name || ''} onChange={(e) => setForm({ ...form, name: e.target.value })} />
          </Field>
          <Field label="Billing email">
            <Input type="email" required value={form.email || ''} onChange={(e) => setForm({ ...form, email: e.target.value })} />
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Contact person">
              <Input value={form.contactPerson || ''} onChange={(e) => setForm({ ...form, contactPerson: e.target.value })} />
            </Field>
            <Field label="Phone">
              <Input value={form.phone || ''} onChange={(e) => setForm({ ...form, phone: e.target.value })} />
            </Field>
          </div>
          <Field label="Address">
            <Input value={form.addressLine1 || ''} onChange={(e) => setForm({ ...form, addressLine1: e.target.value })} />
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="City">
              <Input value={form.city || ''} onChange={(e) => setForm({ ...form, city: e.target.value })} />
            </Field>
            <Field label="Country">
              <Input value={form.country || ''} onChange={(e) => setForm({ ...form, country: e.target.value })} />
            </Field>
          </div>
          <Field label="Tax ID">
            <Input className="font-mono-tabular" value={form.taxId || ''} onChange={(e) => setForm({ ...form, taxId: e.target.value })} />
          </Field>
          <Field label="Notes">
            <Textarea value={form.notes || ''} onChange={(e) => setForm({ ...form, notes: e.target.value })} />
          </Field>
        </form>
      </Drawer>
    </div>
  )
}
