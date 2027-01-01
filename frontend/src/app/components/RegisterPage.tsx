import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { ArrowLeft, Check, X } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { tenantApi } from '../services/invoxApi'
import { slugify } from '../lib/format'
import { SUPPORTED_CURRENCIES } from '../types'
import { InvoxLogo } from './InvoxLogo'
import { Button, Field, Input, Select } from './UiPrimitives'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { IMacMockup3D } from './motion/IMacMockup3D'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

export function RegisterPage() {
  const navigate = useNavigate()
  const { isAuthenticated, startSignIn, signOut, refreshWorkspaces, selectWorkspace, currentUser } = useApp()
  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [slugTouched, setSlugTouched] = useState(false)
  const [currency, setCurrency] = useState('USD')
  const [defaultTaxRate, setDefaultTaxRate] = useState('8.5')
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
      toast.success(`Workspace ${ws.name} is ready`)
      await refreshWorkspaces()
      await selectWorkspace(ws.slug)
      navigate(`/${ws.slug}/dashboard`, { replace: true })
    } catch (err: any) {
      setError(err?.message || 'Could not create workspace.')
    } finally {
      setSubmitting(false)
    }
  }

  // Live preview props updating smoothly on every keystroke inside the 3D iMac display
  const previewName = name.trim() || 'Acme Studio'
  const previewSlug = slug.trim() || 'acme-studio'
  const previewPrefix = (invoicePrefix.trim() || 'INV').toUpperCase()
  const previewTax = Math.max(0, Math.min(100, Number(defaultTaxRate) || 0))

  return (
    <div className="dark relative min-h-screen bg-[#070709] text-[#F5F4F0] grid grid-cols-1 lg:grid-cols-12 overflow-hidden">
      {/* Left Onboarding Form Panel (Comp D Center) */}
      <div className="relative lg:col-span-6 flex flex-col justify-between p-6 sm:p-10 xl:p-14 border-b lg:border-b-0 lg:border-r border-white/[0.08]">
        <AmbientBackdrop polarity="dark" intensity="subtle" />

        <div className="relative z-10 flex items-center justify-between">
          <Link to="/" className="text-[#F5F4F0]">
            <InvoxLogo />
          </Link>
          <button
            type="button"
            onClick={() => navigate(-1)}
            className="inline-flex items-center gap-1.5 text-[13px] text-[#A19D96] hover:text-[#F5F4F0] transition-colors cursor-pointer"
          >
            <ArrowLeft size={14} strokeWidth={1.5} />
            Back
          </button>
        </div>

        <motion.div
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
          className="relative z-10 w-full max-w-[460px] mx-auto my-auto py-10"
        >
          <div className="mb-6">
            <p className="font-mono-tabular text-[11px] text-[#FF6B00]">Workspace setup</p>
            <h1 className="mt-1.5 text-[28px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
              Set up your business
            </h1>
            <p className="mt-1.5 text-[14px] text-[#A19D96]">
              {isAuthenticated && currentUser?.email ? (
                <>
                  Signed in as <span className="text-[#F5F4F0]">{currentUser.email}</span>
                  {' · '}
                  <button
                    type="button"
                    onClick={signOut}
                    className="text-[#FF6B00] hover:underline cursor-pointer"
                  >
                    Sign out
                  </button>
                </>
              ) : (
                'Configure your billing profile, then sign in to launch.'
              )}
            </p>
          </div>

          <form
            onSubmit={handleSubmit}
            className="invox-card-rim rounded-[18px] border border-white/[0.1] bg-[#101014]/92 backdrop-blur-xl p-6 sm:p-7 space-y-4 shadow-[0_24px_60px_rgba(0,0,0,0.45)]"
          >
            <Field label="Company name">
              <Input
                required
                placeholder="Acme Studio"
                value={name}
                onChange={(e) => setName(e.target.value)}
              />
            </Field>

            <Field
              label="Workspace URL"
              hint={
                slugAvailable === true ? (
                  <span className="inline-flex items-center gap-1 text-[#3CC481]">
                    <Check size={12} /> Available
                  </span>
                ) : slugAvailable === false ? (
                  <span className="inline-flex items-center gap-1 text-[#E55858]">
                    <X size={12} /> Taken
                  </span>
                ) : undefined
              }
            >
              <div className="flex items-center rounded-[8px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] focus-within:border-[var(--accent)] transition-colors overflow-hidden">
                <span className="pl-3 pr-0 text-[13px] font-mono-tabular text-[var(--text-muted)] select-none shrink-0">
                  invox.app/
                </span>
                <input
                  required
                  pattern="[a-z0-9-]{3,64}"
                  placeholder="acme-studio"
                  className="flex-1 min-w-0 h-9 pl-0 pr-3 bg-transparent font-mono-tabular text-[13px] text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                  value={slug}
                  onChange={(e) => {
                    setSlugTouched(true)
                    setSlug(slugify(e.target.value))
                  }}
                />
              </div>
            </Field>

            <div className="space-y-1.5">
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 items-end">
                <Field label="Currency">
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
                <Field label="Invoice prefix">
                  <Input
                    maxLength={12}
                    className="font-mono-tabular uppercase"
                    value={invoicePrefix}
                    onChange={(e) => setInvoicePrefix(e.target.value.toUpperCase())}
                  />
                </Field>
              </div>
              <p className="text-[11px] text-[#726E68]">
                Billing currency locks once your first invoice is issued.
              </p>
            </div>

            {error && <p className="text-[12px] text-[#E55858]">{error}</p>}

            <Button
              type="submit"
              variant="accent"
              size="lg"
              className="w-full rounded-full mt-2 shadow-[0_10px_28px_rgba(255,107,0,0.28)]"
              disabled={submitting || slugAvailable === false}
            >
              {submitting
                ? 'Creating workspace…'
                : isAuthenticated
                  ? 'Launch workspace'
                  : 'Continue to Sign In'}
            </Button>
          </form>
        </motion.div>

        <div className="relative z-10 text-[12px] text-[#726E68]">
          {isAuthenticated ? (
            <>
              Want to switch accounts?{' '}
              <button
                type="button"
                onClick={signOut}
                className="text-[#F5F4F0] hover:text-[#FF6B00] transition-colors cursor-pointer"
              >
                Sign out
              </button>
            </>
          ) : (
            <>
              Already have a workspace?{' '}
              <Link to="/login" className="text-[#F5F4F0] hover:text-[#FF6B00] transition-colors">
                Sign in
              </Link>
            </>
          )}
        </div>
      </div>

      {/* Right Live Interactive Workspace & Invoice Preview Panel (Comp D Center) */}
      <div className="relative lg:col-span-6 flex items-center justify-center p-8 sm:p-12 xl:p-16 overflow-hidden">
        <AmbientBackdrop polarity="dark" intensity="expressive" />

        {/* Warm breathing copper-amber backlighting behind preview card */}
        <div
          aria-hidden="true"
          className="invox-animate-breathe-a pointer-events-none absolute w-[480px] h-[480px] rounded-full blur-[70px]"
          style={{
            background:
              'radial-gradient(circle, rgba(255,107,0,0.3) 0%, rgba(200,78,6,0.12) 45%, transparent 72%)',
          }}
        />

        <motion.div
          initial={{ opacity: 0, y: 16 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.45, ease: EASE_OUT_EXPO }}
          className="relative z-10 w-full"
        >
          <p className="font-mono-tabular text-[11px] text-[#A19D96] mb-5 text-center">
            Live workspace preview
          </p>
          <IMacMockup3D
            companyName={previewName}
            slug={previewSlug}
            currency={currency}
            invoicePrefix={previewPrefix}
            taxRate={previewTax}
          />
        </motion.div>
      </div>
    </div>
  )
}
