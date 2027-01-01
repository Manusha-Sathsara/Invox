import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { motion } from 'motion/react'
import { Building2, Check, Mail, ArrowRight, ShieldCheck, LogOut } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { tenantApi } from '../services/invoxApi'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { HeroEclipseShader } from './motion/HeroEclipseShader'
import { SpotlightCard } from './motion/SpotlightCard'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

const ROLE_EXPLAINER: Record<string, string> = {
  OWNER: 'Full access to billing settings, team roles, and business profile.',
  ADMIN: 'Manage clients, products, invoices, and invite teammates.',
  ACCOUNTANT: 'Create and send invoices, record payments, and export PDFs.',
  VIEWER: 'Read-only access to reports, invoices, and ready PDFs.',
}

/**
 * Dedicated Team Invitation Welcome screen (/invite).
 * Handles both email invite links (?token=...) and signed-in pending invitations cleanly.
 */
export function InvitePage() {
  const [searchParams] = useSearchParams()
  const navigate = useNavigate()
  const {
    isAuthenticated,
    identityChecked,
    superAdminEligible,
    startSignIn,
    signOut,
    pendingInvites,
    refreshWorkspaces,
    refreshPendingInvites,
    selectWorkspace,
  } = useApp()

  const token = searchParams.get('token') || ''
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (token && !isAuthenticated) {
      sessionStorage.setItem('invox_pending_invite_token', token)
    }
  }, [token, isAuthenticated])

  useEffect(() => {
    if (isAuthenticated && identityChecked && superAdminEligible) {
      sessionStorage.removeItem('invox_pending_invite_token')
    }
  }, [isAuthenticated, identityChecked, superAdminEligible])

  const handleAcceptToken = async () => {
    if (!token) return
    setBusy(true)
    setError(null)
    try {
      const ws = await tenantApi.acceptInvitation({ token })
      sessionStorage.removeItem('invox_pending_invite_token')
      toast.success(`Joined ${ws.name}`)
      await Promise.all([refreshWorkspaces(), refreshPendingInvites()])
      await selectWorkspace(ws.slug)
      navigate(`/${ws.slug}/dashboard`, { replace: true })
    } catch (err: any) {
      setError(err?.message || 'This invitation link is invalid or has expired.')
    } finally {
      setBusy(false)
    }
  }

  const handleAcceptInviteId = async (invitationId: string) => {
    setBusy(true)
    setError(null)
    try {
      const ws = await tenantApi.acceptInvitation({ invitationId })
      toast.success(`Joined ${ws.name}`)
      await Promise.all([refreshWorkspaces(), refreshPendingInvites()])
      await selectWorkspace(ws.slug)
      navigate(`/${ws.slug}/dashboard`, { replace: true })
    } catch (err: any) {
      setError(err?.message || 'Could not accept invitation.')
    } finally {
      setBusy(false)
    }
  }

  const handleDeclineInviteId = async (invitationId: string) => {
    setBusy(true)
    try {
      await tenantApi.declineInvitation(invitationId)
      toast.success('Invitation declined')
      await refreshPendingInvites()
    } catch (err: any) {
      toast.error(err?.message || 'Could not decline invitation')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="dark relative min-h-screen flex flex-col justify-between bg-[#070709] text-[#F5F4F0] p-6 sm:p-10 overflow-hidden">
      <AmbientBackdrop polarity="dark" intensity="expressive" />
      <HeroEclipseShader variant="center" className="opacity-45" />

      <header className="relative z-10 flex items-center justify-between max-w-[1200px] w-full mx-auto">
        <Link to="/" className="text-[#F5F4F0]">
          <InvoxLogo />
        </Link>
        <Link to="/" className="text-[13px] text-[#A19D96] hover:text-[#F5F4F0] transition-colors">
          Home
        </Link>
      </header>

      <motion.main
        initial={{ opacity: 0, y: 12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
        className="relative z-10 w-full max-w-[460px] mx-auto my-auto py-12"
      >
        <SpotlightCard className="rounded-[20px] border border-white/[0.12] bg-[#101014]/92 backdrop-blur-xl p-8 space-y-6 shadow-[0_28px_72px_rgba(0,0,0,0.6)]">
          <div className="w-11 h-11 rounded-[12px] bg-[#FF6B00]/15 border border-[#FF6B00]/30 text-[#FF6B00] flex items-center justify-center">
            <Mail size={19} strokeWidth={1.5} />
          </div>

          {!isAuthenticated ? (
            <>
              <div className="space-y-1.5">
                <h1 className="text-[24px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  You&apos;ve been invited to Invox
                </h1>
                <p className="text-[14px] text-[#A19D96] leading-[1.55]">
                  Sign in with your invited email address to join the workspace and start collaborating.
                </p>
              </div>
              <Button
                variant="accent"
                size="lg"
                className="w-full rounded-full"
                onClick={startSignIn}
              >
                Sign in to accept invitation
                <ArrowRight size={15} strokeWidth={1.75} />
              </Button>
            </>
          ) : identityChecked && superAdminEligible ? (
            <>
              <div className="space-y-1.5">
                <h1 className="text-[22px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  Platform operator account
                </h1>
                <p className="text-[14px] text-[#A19D96] leading-[1.55]">
                  Platform Super Admin accounts are isolated from customer workspaces and cannot accept team invitations. Sign out and sign in with a customer account to join a workspace.
                </p>
              </div>
              <div className="flex flex-col sm:flex-row gap-2.5">
                <Button
                  variant="accent"
                  size="lg"
                  className="flex-1 rounded-full"
                  onClick={() => navigate('/admin', { replace: true })}
                >
                  <ShieldCheck size={15} strokeWidth={1.75} />
                  Open Platform Admin
                </Button>
                <Button
                  variant="secondary"
                  size="lg"
                  className="rounded-full"
                  onClick={signOut}
                >
                  <LogOut size={15} strokeWidth={1.6} />
                  Sign out
                </Button>
              </div>
            </>
          ) : token ? (
            <>
              <div className="space-y-1.5">
                <h1 className="text-[24px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  Accept workspace invitation
                </h1>
                <p className="text-[14px] text-[#A19D96] leading-[1.55]">
                  Join this business workspace with your assigned team permissions.
                </p>
              </div>
              {error && <p className="text-[13px] text-[#E55858]">{error}</p>}
              <div className="flex flex-col sm:flex-row gap-2.5">
                <Button
                  variant="accent"
                  size="lg"
                  className="flex-1 rounded-full"
                  disabled={busy}
                  onClick={handleAcceptToken}
                >
                  <Check size={15} strokeWidth={2} />
                  {busy ? 'Joining…' : 'Accept & join'}
                </Button>
                <Button
                  variant="secondary"
                  size="lg"
                  className="rounded-full"
                  onClick={() => navigate('/')}
                >
                  Cancel
                </Button>
              </div>
            </>
          ) : pendingInvites.length > 0 ? (
            <>
              <div className="space-y-1.5">
                <h1 className="text-[22px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  Pending invitations
                </h1>
                <p className="text-[14px] text-[#A19D96]">
                  Choose a workspace below to join your team.
                </p>
              </div>
              {error && <p className="text-[13px] text-[#E55858]">{error}</p>}
              <div className="space-y-3">
                {pendingInvites.map((inv) => (
                  <div
                    key={inv.id}
                    className="rounded-[12px] border border-white/[0.1] bg-[#16161B] p-4 space-y-3"
                  >
                    <div className="flex items-start justify-between gap-3">
                      <div className="flex items-center gap-2.5">
                        <Building2 size={16} strokeWidth={1.5} className="text-[#FF6B00]" />
                        <div>
                          <p className="text-[14px] font-medium text-[#F5F4F0]">
                            {inv.tenantName || inv.tenantSlug || 'Business workspace'}
                          </p>
                          <p className="text-[12px] text-[#A19D96] mt-0.5">
                            {ROLE_EXPLAINER[inv.role] || inv.role}
                          </p>
                        </div>
                      </div>
                      <span className="font-mono-tabular text-[11px] px-2 py-0.5 rounded-[5px] bg-[#FF6B00]/15 text-[#FFB06B]">
                        {inv.role}
                      </span>
                    </div>
                    <div className="flex items-center gap-2">
                      <Button
                        variant="accent"
                        size="sm"
                        className="flex-1 rounded-full"
                        disabled={busy}
                        onClick={() => handleAcceptInviteId(inv.id)}
                      >
                        Accept &amp; join
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        className="rounded-full"
                        disabled={busy}
                        onClick={() => handleDeclineInviteId(inv.id)}
                      >
                        Decline
                      </Button>
                    </div>
                  </div>
                ))}
              </div>
            </>
          ) : (
            <>
              <div className="space-y-1.5">
                <h1 className="text-[22px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                  No pending invitations
                </h1>
                <p className="text-[14px] text-[#A19D96]">
                  Ask a workspace owner to send a fresh invite link, or create your own business workspace.
                </p>
              </div>
              <Button
                variant="accent"
                size="lg"
                className="w-full rounded-full"
                onClick={() => navigate('/register')}
              >
                Create a workspace
              </Button>
            </>
          )}
        </SpotlightCard>
      </motion.main>

      <footer className="relative z-10 text-center text-[12px] text-[#726E68]">
        Invox · Powered by WSO2
      </footer>
    </div>
  )
}
