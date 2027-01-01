import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { AlertTriangle, ArrowLeft, ArrowRight, Building2, Check, Mail, RefreshCw, ShieldCheck, X } from 'lucide-react'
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
  const {
    isAuthenticated,
    authLoading,
    identityChecked,
    identityError,
    superAdminEligible,
    workspaces,
    pendingInvites,
    startSignIn,
    signOut,
    refreshIdentity,
    refreshWorkspaces,
    refreshPendingInvites,
    selectWorkspace,
    currentUser,
  } = useApp()

  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [slugTouched, setSlugTouched] = useState(false)
  const [currency, setCurrency] = useState('USD')
  const [defaultTaxRate, setDefaultTaxRate] = useState('8.5')
  const [invoicePrefix, setInvoicePrefix] = useState('INV')
  const [slugAvailable, setSlugAvailable] = useState<boolean | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [acceptingInviteId, setAcceptingInviteId] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  // Strict operator isolation: Platform Super Admins never configure customer workspaces
  useEffect(() => {
    if (isAuthenticated && identityChecked && superAdminEligible) {
      navigate('/admin', { replace: true })
    }
  }, [isAuthenticated, identityChecked, superAdminEligible, navigate])

  useEffect(() => {
    if (!slugTouched) {
      setSlug(slugify(name))
    }
  }, [name, slugTouched])

  useEffect(() => {
    if (!isAuthenticated || !identityChecked || superAdminEligible || slug.length < 3) {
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
  }, [slug, isAuthenticated, identityChecked, superAdminEligible])

  if (isAuthenticated && (!identityChecked || superAdminEligible)) {
    return null
  }

  if (isAuthenticated && identityError) {
    return (
      <div className="dark relative min-h-screen flex items-center justify-center bg-[#070709] text-[#F5F4F0] px-4 overflow-hidden">
        <AmbientBackdrop polarity="dark" intensity="subtle" />
        <div className="relative z-10 w-full max-w-md invox-card-rim rounded-[20px] border border-white/[0.12] bg-[#101014]/92 backdrop-blur-xl p-8 text-center space-y-5 shadow-[0_24px_60px_rgba(0,0,0,0.45)]">
          <div className="w-11 h-11 rounded-[12px] bg-[#FF6B00]/15 border border-[#FF6B00]/30 text-[#FF6B00] flex items-center justify-center mx-auto">
            <AlertTriangle size={19} strokeWidth={1.6} />
          </div>
          <div className="space-y-1.5">
            <h1 className="text-[20px] font-medium text-[#F5F4F0] tracking-[-0.02em]">
              Could not verify account status
            </h1>
            <p className="text-[13px] text-[#A19D96] leading-[1.55]">
              The workspace identity service is starting up or temporarily unreachable. Retry verification before setting up a workspace.
            </p>
          </div>
          <div className="flex flex-col sm:flex-row items-center justify-center gap-2.5 pt-1">
            <Button
              variant="accent"
              className="w-full sm:w-auto rounded-full"
              onClick={() => void refreshIdentity()}
            >
              <RefreshCw size={14} strokeWidth={1.6} />
              Retry verification
            </Button>
            <Button variant="ghost" className="w-full sm:w-auto rounded-full" onClick={signOut}>
              Sign out
            </Button>
          </div>
        </div>
      </div>
    )
  }

  const handleAcceptInvite = async (invitationId: string) => {
    setAcceptingInviteId(invitationId)
    try {
      const ws = await tenantApi.acceptInvitation({ invitationId })
      toast.success(`Joined ${ws.name}`)
      await Promise.all([refreshWorkspaces(), refreshPendingInvites()])
      await selectWorkspace(ws.slug)
      navigate(`/${ws.slug}/dashboard`, { replace: true })
    } catch (err: any) {
      toast.error(err?.message || 'Could not accept invitation.')
    } finally {
      setAcceptingInviteId(null)
    }
  }

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)
    if (!isAuthenticated) {
      await startSignIn()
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

  const isAddingExtraWorkspace = isAuthenticated && workspaces.length > 0
  const previewName = name.trim() || 'Acme Studio'
  const previewSlug = slug.trim() || 'acme-studio'
  const previewPrefix = (invoicePrefix.trim() || 'INV').toUpperCase()
  const previewTax = Math.max(0, Math.min(100, Number(defaultTaxRate) || 0))

  return (
    <div className="dark relative min-h-screen bg-[#070709] text-[#F5F4F0] grid grid-cols-1 lg:grid-cols-12 overflow-hidden">
      {/* Left Onboarding Panel */}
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
          className="relative z-10 w-full max-w-[460px] mx-auto my-auto py-10 space-y-5"
        >
          {/* 2-Step Onboarding Progress Strip */}
          {!isAddingExtraWorkspace && (
            <div className="flex items-center gap-3 text-[12px] font-mono-tabular">
              <span
                className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border ${
                  isAuthenticated
                    ? 'border-[#3CC481]/35 bg-[#3CC481]/12 text-[#3CC481]'
                    : 'border-[#FF6B00]/45 bg-[#FF6B00]/14 text-[#FFB06B]'
                }`}
              >
                {isAuthenticated ? <Check size={12} strokeWidth={2.2} /> : <span>01</span>}
                <span>Verify account</span>
              </span>
              <span className="h-px w-6 bg-white/15" />
              <span
                className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border ${
                  isAuthenticated
                    ? 'border-[#FF6B00]/45 bg-[#FF6B00]/14 text-[#FFB06B]'
                    : 'border-white/10 bg-white/[0.03] text-[#726E68]'
                }`}
              >
                <span>02</span>
                <span>Configure workspace</span>
              </span>
            </div>
          )}

          {/* STEP 1: Unauthenticated Account Verification Gate (Industry Standard — no lost form inputs) */}
          {!isAuthenticated ? (
            <div className="invox-card-rim rounded-[18px] border border-white/[0.1] bg-[#101014]/92 backdrop-blur-xl p-7 sm:p-8 space-y-6 shadow-[0_24px_60px_rgba(0,0,0,0.45)]">
              <div className="w-11 h-11 rounded-[12px] bg-[#FF6B00]/15 border border-[#FF6B00]/30 text-[#FF6B00] flex items-center justify-center">
                <ShieldCheck size={20} strokeWidth={1.6} />
              </div>

              <div className="space-y-2">
                <p className="font-mono-tabular text-[11px] text-[#FF6B00]">Step 1 of 2 · Account required</p>
                <h1 className="text-[26px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  Sign in or create your account first
                </h1>
                <p className="text-[14px] leading-[1.6] text-[#A19D96]">
                  To protect your billing ledger and verify email ownership, create or sign in to your Invox account first. Right after verification, you&apos;ll configure your company workspace here.
                </p>
              </div>

              <ul className="space-y-2 text-[13px] text-[#C9C5BE]">
                <li className="flex items-center gap-2.5">
                  <span className="w-1.5 h-1.5 rounded-full bg-[#FF6B00]" />
                  Email OTP verification secures your workspace ownership
                </li>
                <li className="flex items-center gap-2.5">
                  <span className="w-1.5 h-1.5 rounded-full bg-[#FF6B00]" />
                  Pending team invitations are detected automatically
                </li>
                <li className="flex items-center gap-2.5">
                  <span className="w-1.5 h-1.5 rounded-full bg-[#FF6B00]" />
                  Set currency, invoice numbering, and tax defaults in Step 2
                </li>
              </ul>

              <Button
                type="button"
                variant="accent"
                size="lg"
                className="w-full rounded-full shadow-[0_10px_28px_rgba(255,107,0,0.28)]"
                disabled={authLoading}
                onClick={startSignIn}
              >
                {authLoading ? 'Opening sign-in…' : 'Continue to Sign In / Create Account'}
                {!authLoading && <ArrowRight size={15} strokeWidth={1.75} />}
              </Button>
            </div>
          ) : (
            <>
              <div>
                <p className="font-mono-tabular text-[11px] text-[#FF6B00]">
                  {isAddingExtraWorkspace ? 'New workspace' : 'Step 2 of 2 · Workspace setup'}
                </p>
                <h1 className="mt-1.5 text-[28px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  Set up your business
                </h1>
                <p className="mt-1.5 text-[14px] text-[#A19D96]">
                  Signed in as <span className="text-[#F5F4F0]">{currentUser?.email}</span>
                  {' · '}
                  <button
                    type="button"
                    onClick={signOut}
                    className="text-[#FF6B00] hover:underline cursor-pointer"
                  >
                    Sign out
                  </button>
                </p>
              </div>

              {/* Surface pending invitations so invited teammates don't create duplicate workspaces */}
              {pendingInvites.length > 0 && (
                <div className="rounded-[14px] border border-[#FF6B00]/35 bg-[#FF6B00]/10 p-4 space-y-3">
                  <div className="flex items-center gap-2 text-[13px] font-medium text-[#F5F4F0]">
                    <Mail size={15} strokeWidth={1.6} className="text-[#FF6B00]" />
                    <span>
                      You have {pendingInvites.length} pending team{' '}
                      {pendingInvites.length === 1 ? 'invitation' : 'invitations'}
                    </span>
                  </div>
                  <div className="space-y-2">
                    {pendingInvites.map((inv) => (
                      <div
                        key={inv.id}
                        className="flex items-center justify-between gap-3 rounded-[10px] border border-white/[0.08] bg-[#101014]/85 px-3.5 py-2.5"
                      >
                        <div className="flex items-center gap-2.5 min-w-0">
                          <Building2 size={14} strokeWidth={1.6} className="text-[#FF6B00] shrink-0" />
                          <div className="min-w-0">
                            <p className="text-[13px] font-medium text-[#F5F4F0] truncate">
                              {inv.tenantName || inv.tenantSlug || 'Workspace'}
                            </p>
                            <p className="text-[11px] font-mono-tabular text-[#A19D96]">{inv.role}</p>
                          </div>
                        </div>
                        <Button
                          type="button"
                          variant="accent"
                          size="sm"
                          className="rounded-full shrink-0"
                          disabled={acceptingInviteId === inv.id}
                          onClick={() => void handleAcceptInvite(inv.id)}
                        >
                          {acceptingInviteId === inv.id ? 'Joining…' : 'Accept & join'}
                        </Button>
                      </div>
                    ))}
                  </div>
                </div>
              )}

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
                  {submitting ? 'Creating workspace…' : 'Launch workspace'}
                </Button>
              </form>
            </>
          )}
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

      {/* Right Live Interactive Workspace & Invoice Preview Panel */}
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
            {isAuthenticated ? 'Live workspace preview' : 'Step 2 preview · Unlocks after account verification'}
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
