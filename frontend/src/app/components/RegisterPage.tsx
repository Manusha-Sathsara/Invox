import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { ArrowLeft, Check, X } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { tenantApi } from '../services/invoxApi'
import { slugify } from '../lib/format'
import { SUPPORTED_CURRENCIES } from '../types'
import { InvoxLogo } from './InvoxLogo'
import { Button, Field, Input, Select } from './UiPrimitives'

export function RegisterPage() {
  const navigate = useNavigate()
  const { isAuthenticated, startSignIn, refreshWorkspaces, selectWorkspace, currentUser } = useApp()
  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [slugTouched, setSlugTouched] = useState(false)
  const [currency, setCurrency] = useState('USD')
  const [defaultTaxRate, setDefaultTaxRate] = useState('0')
  const [invoicePrefix, setInvoicePrefix] = useState('INV')
  const [slugAvailable, setSlugAvailable] = useState<boolean | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!slugTouched) {
      setSlug(slugify(name))
    }
  }, [name, slugTouched])

  useEffect(() => {
    if (!isAuthenticated || slug.length < 3) {
      setSlugAvailable(null)
      return
    }
    const timer = setTimeout(async () => {
      try {
        const res = await tenantApi.checkSlug(slug)
        setSlugAvailable(res.available)
      } catch {
        setSlugAvailable(null)
      }
    }, 300)
    return () => clearTimeout(timer)
  }, [slug, isAuthenticated])

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)
    if (!isAuthenticated) {
      startSignIn()
      return
    }
    setSubmitting(true)
    try {
      const ws = await tenantApi.createWorkspace({
        name: name.trim(),
        slug: slug.trim().toLowerCase(),
        currency,
        defaultTaxRate: Number(defaultTaxRate) || 0,
        invoicePrefix: invoicePrefix.trim().toUpperCase() || 'INV',
      })
      toast.success(`Workspace ${ws.name} created`)
      await refreshWorkspaces()
      await selectWorkspace(ws.slug)
      navigate(`/${ws.slug}/dashboard`, { replace: true })
    } catch (err: any) {
      setError(err?.message || 'Could not create workspace.')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="min-h-screen bg-[var(--bg-canvas)] flex items-center justify-center p-6">
      <div className="w-full max-w-md space-y-6">
        <div className="flex items-center justify-between">
          <InvoxLogo />
          <button
            onClick={() => navigate(-1)}
            className="inline-flex items-center gap-1.5 text-[13px] text-[var(--text-secondary)] hover:text-[var(--text-primary)] cursor-pointer"
          >
            <ArrowLeft size={14} strokeWidth={1.5} />
            Back
          </button>
        </div>

        <form
          onSubmit={handleSubmit}
          className="rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] p-6 space-y-4"
        >
          <div>
            <h1 className="text-[19px] font-medium text-[var(--text-primary)]">Create workspace</h1>
            <p className="text-[13px] text-[var(--text-secondary)] mt-0.5">
              {currentUser?.email ? `Owner: ${currentUser.email}` : 'Sign in with Asgardeo to finish setup.'}
            </p>
          </div>

          <Field label="Company name">
            <Input
              required
              placeholder="Acme Studio"
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </Field>

          <Field
            label="Workspace URL slug"
            hint={
              slugAvailable === true ? (
                <span className="inline-flex items-center gap-1 text-[var(--positive)]">
                  <Check size={12} /> Available
                </span>
              ) : slugAvailable === false ? (
                <span className="inline-flex items-center gap-1 text-[var(--negative)]">
                  <X size={12} /> Taken
                </span>
              ) : undefined
            }
          >
            <Input
              required
              pattern="[a-z0-9-]{3,64}"
              placeholder="acme-studio"
              className="font-mono-tabular"
              value={slug}
              onChange={(e) => {
                setSlugTouched(true)
                setSlug(slugify(e.target.value))
              }}
            />
          </Field>

          <div className="grid grid-cols-3 gap-3">
            <Field label="Currency" hint="Locked after 1st invoice">
              <Select value={currency} onChange={(e) => setCurrency(e.target.value)}>
                {SUPPORTED_CURRENCIES.map((code) => (
                  <option key={code} value={code}>
                    {code}
                  </option>
                ))}
              </Select>
            </Field>
            <Field label="Default tax %">
              <Input
                type="number"
                min={0}
                max={100}
                step="0.5"
                className="font-mono-tabular"
                value={defaultTaxRate}
                onChange={(e) => setDefaultTaxRate(e.target.value)}
              />
            </Field>
            <Field label="Prefix">
              <Input
                maxLength={12}
                className="font-mono-tabular uppercase"
                value={invoicePrefix}
                onChange={(e) => setInvoicePrefix(e.target.value.toUpperCase())}
              />
            </Field>
          </div>

          {error && <p className="text-[12px] text-[var(--negative)]">{error}</p>}

          <Button
            type="submit"
            variant="accent"
            size="lg"
            className="w-full"
            disabled={submitting || slugAvailable === false}
          >
            {submitting
              ? 'Creating…'
              : isAuthenticated
                ? 'Create workspace'
                : 'Sign in with Asgardeo'}
          </Button>
        </form>
      </div>
    </div>
  )
}
