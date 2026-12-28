import { useCallback, useEffect, useState } from 'react'
import { Archive, Package, Plus, RotateCcw, Search } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { productApi } from '../services/invoxApi'
import { formatMoney } from '../lib/format'
import type { Product } from '../types'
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

export function ProductsView() {
  const { currentWorkspace, can } = useApp()
  const [query, setQuery] = useState('')
  const [showArchived, setShowArchived] = useState(false)
  const [page, setPage] = useState(0)
  const [rows, setRows] = useState<Product[]>([])
  const [totalPages, setTotalPages] = useState(0)
  const [totalElements, setTotalElements] = useState(0)
  const [loading, setLoading] = useState(true)

  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<Product | null>(null)
  const [form, setForm] = useState<{
    name: string
    sku: string
    description: string
    unitPrice: string
    unit: string
    taxRate: string
  }>({ name: '', sku: '', description: '', unitPrice: '0', unit: 'unit', taxRate: '0' })
  const [saving, setSaving] = useState(false)

  const load = useCallback(async () => {
    if (!currentWorkspace) return
    setLoading(true)
    try {
      const res = await productApi.list({
        q: query.trim() || undefined,
        active: !showArchived,
        page,
        size: 15,
      })
      setRows(res?.content || [])
      setTotalPages(res?.totalPages || 0)
      setTotalElements(res?.totalElements || 0)
    } catch (err: any) {
      toast.error(err?.message || 'Failed to load products')
    } finally {
      setLoading(false)
    }
  }, [currentWorkspace?.id, query, showArchived, page])

  useEffect(() => {
    const t = setTimeout(load, query ? 220 : 0)
    return () => clearTimeout(t)
  }, [load, query])

  if (!currentWorkspace) return null
  const currency = currentWorkspace.currency || 'USD'

  const openCreate = () => {
    setEditing(null)
    setForm({ name: '', sku: '', description: '', unitPrice: '0', unit: 'unit', taxRate: '0' })
    setDrawerOpen(true)
  }

  const openEdit = (p: Product) => {
    setEditing(p)
    setForm({
      name: p.name,
      sku: p.sku || '',
      description: p.description || '',
      unitPrice: String(p.unitPrice),
      unit: p.unit || 'unit',
      taxRate: String(p.taxRate ?? 0),
    })
    setDrawerOpen(true)
  }

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault()
    setSaving(true)
    try {
      const payload = {
        name: form.name.trim(),
        sku: form.sku.trim() || undefined,
        description: form.description.trim() || undefined,
        unitPrice: Number(form.unitPrice),
        unit: form.unit.trim() || 'unit',
        taxRate: Number(form.taxRate || 0),
      }
      if (editing) {
        await productApi.update(editing.id, payload)
        toast.success('Product updated')
      } else {
        await productApi.create(payload)
        toast.success('Product created')
      }
      setDrawerOpen(false)
      await load()
    } catch (err: any) {
      toast.error(err?.message || 'Could not save product')
    } finally {
      setSaving(false)
    }
  }

  const toggleArchive = async (p: Product) => {
    try {
      if (p.active) {
        await productApi.archive(p.id)
        toast.success('Product archived')
      } else {
        await productApi.restore(p.id)
        toast.success('Product restored')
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
          <span className="font-mono-tabular text-[12px] text-[var(--text-muted)] ml-2">
            Prices in {currency}
          </span>
        </div>
        <div className="flex items-center gap-2">
          <div className="relative w-full sm:w-64">
            <Search size={14} strokeWidth={1.5} className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]" />
            <Input
              placeholder="Search products"
              className="pl-8"
              value={query}
              onChange={(e) => { setQuery(e.target.value); setPage(0) }}
            />
          </div>
          {can('products:write') && (
            <Button variant="accent" onClick={openCreate}>
              <Plus size={14} strokeWidth={1.75} />
              Add product
            </Button>
          )}
        </div>
      </div>

      {!loading && rows.length === 0 ? (
        <EmptyState
          icon={<Package size={18} strokeWidth={1.5} />}
          title={showArchived ? 'No archived products' : 'Catalog is empty'}
          description={showArchived ? 'Archived catalog items appear here.' : 'Add reusable services or SKUs to speed up invoice creation.'}
          action={
            !showArchived && can('products:write') ? (
              <Button variant="accent" onClick={openCreate}>
                <Plus size={14} strokeWidth={1.75} />
                Add product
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
                  <th className="px-4 py-3 font-medium">SKU</th>
                  <th className="px-4 py-3 font-medium">Unit</th>
                  <th className="px-4 py-3 font-medium text-right">Price</th>
                  <th className="px-4 py-3 font-medium text-right">Tax</th>
                  <th className="px-4 py-3 font-medium">Status</th>
                  <th className="px-4 py-3 font-medium text-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                {loading
                  ? Array.from({ length: 5 }).map((_, i) => <SkeletonRow key={i} cols={7} />)
                  : rows.map((p) => (
                      <tr
                        key={p.id}
                        className="border-b last:border-b-0 border-[var(--hairline)] hover:bg-[var(--bg-raised)]/40 transition-colors"
                      >
                        <td
                          onClick={() => can('products:write') && openEdit(p)}
                          className={`px-4 py-3 font-medium text-[var(--text-primary)] ${can('products:write') ? 'cursor-pointer hover:text-[var(--accent)]' : ''}`}
                        >
                          {p.name}
                        </td>
                        <td className="px-4 py-3 font-mono-tabular text-[12px] text-[var(--text-muted)]">
                          {p.sku || '—'}
                        </td>
                        <td className="px-4 py-3 text-[var(--text-secondary)]">{p.unit}</td>
                        <td className="px-4 py-3 text-right font-mono-tabular text-[var(--text-primary)]">
                          {formatMoney(p.unitPrice, currency)}
                        </td>
                        <td className="px-4 py-3 text-right font-mono-tabular text-[var(--text-secondary)]">
                          {p.taxRate}%
                        </td>
                        <td className="px-4 py-3">
                          <StatusDot tone={p.active ? 'green' : 'neutral'} label={p.active ? 'Active' : 'Archived'} />
                        </td>
                        <td className="px-4 py-3 text-right">
                          {can('products:write') && (
                            <button
                              onClick={() => toggleArchive(p)}
                              className="w-7 h-7 inline-flex items-center justify-center rounded-[6px] text-[var(--text-muted)] hover:bg-[var(--bg-raised)] hover:text-[var(--text-primary)] cursor-pointer"
                              title={p.active ? 'Archive' : 'Restore'}
                            >
                              {p.active ? <Archive size={14} strokeWidth={1.5} /> : <RotateCcw size={14} strokeWidth={1.5} />}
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
        title={editing ? 'Edit product' : 'New product'}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDrawerOpen(false)}>Cancel</Button>
            <Button variant="accent" type="submit" form="product-form" disabled={saving}>
              {saving ? 'Saving…' : 'Save'}
            </Button>
          </>
        }
      >
        <form id="product-form" onSubmit={handleSave} className="space-y-4">
          <Field label="Name">
            <Input required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="SKU" hint="Unique per org">
              <Input className="font-mono-tabular" value={form.sku} onChange={(e) => setForm({ ...form, sku: e.target.value })} />
            </Field>
            <Field label="Unit">
              <Input required value={form.unit} onChange={(e) => setForm({ ...form, unit: e.target.value })} />
            </Field>
          </div>
          <div className="grid grid-cols-2 gap-3">
            <Field label={`Unit price (${currency})`}>
              <Input
                type="number"
                required
                min="0"
                step="0.01"
                className="font-mono-tabular"
                value={form.unitPrice}
                onChange={(e) => setForm({ ...form, unitPrice: e.target.value })}
              />
            </Field>
            <Field label="Tax rate %">
              <Input
                type="number"
                required
                min="0"
                max="100"
                step="0.1"
                className="font-mono-tabular"
                value={form.taxRate}
                onChange={(e) => setForm({ ...form, taxRate: e.target.value })}
              />
            </Field>
          </div>
          <Field label="Description">
            <Textarea value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} />
          </Field>
        </form>
      </Drawer>
    </div>
  )
}
