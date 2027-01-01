import { useEffect, useState } from 'react'
import { Outlet, useLocation, useNavigate, useParams } from 'react-router'
import { AnimatePresence, motion } from 'motion/react'
import { AlertTriangle, Building2, LogOut, Mail, Plus, RefreshCw } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { tenantApi } from '../services/invoxApi'
import { Sidebar, type NavSection } from '../components/Sidebar'
import { TopBar } from '../components/TopBar'
import { CommandPalette } from '../components/CommandPalette'
import { InvoxLogo } from '../components/InvoxLogo'
import { NotFoundPage } from '../components/NotFoundPage'
import { Button } from '../components/UiPrimitives'
import { AmbientBackdrop } from '../components/motion/AmbientBackdrop'
import { SpotlightCard } from '../components/motion/SpotlightCard'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

function resolveSection(pathname: string): NavSection | 'invoice-editor' {
  const parts = pathname.split('/').filter(Boolean)
  const segment = parts[1] || 'dashboard'
  if (segment === 'invoices' && parts.length > 2) return 'invoice-editor'
  if (
    segment === 'invoices' ||
    segment === 'customers' ||
    segment === 'products' ||
    segment === 'settings'
  ) {
    return segment
  }
  return 'dashboard'
}

export function AppLayout() {
  const {
    isDark,
    isAuthenticated,
    identityChecked,
    superAdminEligible,
    currentUser,
    workspaces,
    workspacesLoading,
    gatewayOffline,
    currentWorkspace,
    pendingInvites,
    isCurrentWorkspaceSuspended,
    suspendedWorkspaceNotice,
    selectWorkspace,
    refreshWorkspaces,
    refreshPendingInvites,
    signOut,
  } = useApp()
  const navigate = useNavigate()
  const location = useLocation()
  const { tenant: tenantSlug } = useParams()
  const [collapsed, setCollapsed] = useState(false)
  const [mobileOpen, setMobileOpen] = useState(false)
  const [inviteBusyId, setInviteBusyId] = useState<string | null>(null)
  const [mainEl, setMainEl] = useState<HTMLElement | null>(null)

  const pathParts = location.pathname.split('/').filter(Boolean)
  const knownSections = new Set(['dashboard', 'invoices', 'customers', 'products', 'settings'])
  const isUnknownUnauthRoute =
    !isAuthenticated && (pathParts.length <= 1 || !knownSections.has(pathParts[1]))

  useEffect(() => {
    if (!isAuthenticated && !isUnknownUnauthRoute) {
      navigate('/login', { replace: true })
    }
  }, [isAuthenticated, isUnknownUnauthRoute, navigate])

  // Strict operator isolation: Platform Super Admins live exclusively in /admin
  useEffect(() => {
    if (isAuthenticated && identityChecked && superAdminEligible) {
      navigate('/admin', { replace: true })
    }
  }, [isAuthenticated, identityChecked, superAdminEligible, navigate])

  useEffect(() => {
    if (!isAuthenticated || workspaces.length === 0 || !tenantSlug) return
    const match = workspaces.find((w) => w.slug.toLowerCase() === tenantSlug.toLowerCase())
    if (match) {
      if (!currentWorkspace || currentWorkspace.id !== match.id) {
        selectWorkspace(match.slug)
      }
    } else {
      navigate(`/${workspaces[0].slug}/dashboard`, { replace: true })
    }
  }, [isAuthenticated, tenantSlug, workspaces, currentWorkspace, selectWorkspace, navigate])

  useEffect(() => {
    setMobileOpen(false)
  }, [location.pathname])

  // Unauthenticated visits to unknown paths (e.g. /non-existent-route) render 404 directly
  if (isUnknownUnauthRoute) {
    return <NotFoundPage />
  }

  if (!isAuthenticated) return null
  if (!identityChecked || superAdminEligible) return null

  const handleAcceptInvite = async (invitationId: string) => {
    setInviteBusyId(invitationId)
    try {
      const ws = await tenantApi.acceptInvitation({ invitationId })
      toast.success(`Joined ${ws.name}`)
      await Promise.all([refreshWorkspaces(), refreshPendingInvites()])
      navigate(`/${ws.slug}/dashboard`)
    } catch (err: any) {
      toast.error(err?.message || 'Could not accept invitation')
    } finally {
      setInviteBusyId(null)
    }
  }

  const handleDeclineInvite = async (invitationId: string) => {
    setInviteBusyId(invitationId)
    try {
      await tenantApi.declineInvitation(invitationId)
      toast.success('Invitation declined')
      await refreshPendingInvites()
    } catch (err: any) {
      toast.error(err?.message || 'Could not decline invitation')
    } finally {
      setInviteBusyId(null)
    }
  }

  // Polished waking-up screen (never bare text)
  if (workspacesLoading && workspaces.length === 0) {
    return (
      <div className="relative min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="expressive" />
        <div className="relative z-10 w-full max-w-sm invox-card-rim rounded-[18px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/92 backdrop-blur-xl p-8 text-center space-y-5">
          <div className="flex justify-center">
            <InvoxLogo />
          </div>
          <div className="space-y-1">
            <p className="text-[15px] font-medium text-[var(--text-primary)]">
              Loading your workspace
            </p>
            <p className="text-[13px] text-[var(--text-muted)]">
              Preparing your business records and preferences
            </p>
          </div>
          <div className="h-1 w-full rounded-full bg-[var(--bg-raised)] overflow-hidden">
            <div className="invox-shimmer-bar h-full w-2/5 rounded-full bg-[var(--accent)]" />
          </div>
        </div>
      </div>
    )
  }

  // Polished cold-start / onboarding gate
  if (!currentWorkspace && workspaces.length === 0) {
    return (
      <div className="relative min-h-screen bg-[var(--bg-canvas)] flex flex-col items-center justify-center p-6 overflow-hidden">
        <AmbientBackdrop polarity={isDark ? 'dark' : 'light'} intensity="expressive" />
        <div className="relative z-10 w-full max-w-md space-y-4">
          <div className="flex justify-center mb-2">
            <InvoxLogo />
          </div>

          {pendingInvites.length > 0 && (
            <SpotlightCard className="rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/95 p-5 space-y-3">
              <div className="flex items-center gap-2 text-[13px] font-medium text-[var(--text-primary)]">
                <Mail size={15} strokeWidth={1.5} className="text-[var(--accent)]" />
                Pending team invitations
              </div>
              {pendingInvites.map((inv) => (
                <div
                  key={inv.id}
                  className="flex items-center justify-between gap-3 pt-2.5 border-t border-[var(--hairline)]"
                >
                  <div className="min-w-0">
                    <p className="text-[13px] font-medium text-[var(--text-primary)] truncate">
                      {inv.tenantName || inv.tenantSlug || 'Workspace'}
                    </p>
                    <p className="text-[12px] font-mono-tabular text-[var(--text-muted)]">
                      {inv.role}
                    </p>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <Button
                      variant="ghost"
                      size="sm"
                      disabled={inviteBusyId === inv.id}
                      onClick={() => handleDeclineInvite(inv.id)}
                    >
                      Decline
                    </Button>
                    <Button
                      variant="accent"
                      size="sm"
                      disabled={inviteBusyId === inv.id}
                      onClick={() => handleAcceptInvite(inv.id)}
                    >
                      Accept
                    </Button>
                  </div>
                </div>
              ))}
            </SpotlightCard>
          )}

          <SpotlightCard className="rounded-[18px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/95 p-7 text-center space-y-4">
            <div className="w-11 h-11 rounded-[12px] bg-[var(--accent-soft)] text-[var(--accent)] flex items-center justify-center mx-auto">
              <Building2 size={19} strokeWidth={1.5} />
            </div>
            <div className="space-y-1.5">
              <h1 className="text-[18px] font-medium text-[var(--text-primary)]">
                {gatewayOffline ? 'Waking up your workspace' : 'Create your first workspace'}
              </h1>
              <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
                {gatewayOffline
                  ? 'The workspace service is starting up or temporarily unreachable. Give it a moment and retry.'
                  : `Signed in as ${currentUser?.email || 'your account'}. Set up your business profile to begin invoicing.`}
              </p>
            </div>
            {gatewayOffline && (
              <div className="h-1 w-full rounded-full bg-[var(--bg-raised)] overflow-hidden">
                <div className="invox-shimmer-bar h-full w-2/5 rounded-full bg-[var(--accent)]" />
              </div>
            )}
            <div className="flex flex-col sm:flex-row items-center justify-center gap-2.5 pt-1">
              {gatewayOffline ? (
                <Button variant="accent" className="w-full sm:w-auto rounded-full" onClick={() => refreshWorkspaces()}>
                  <RefreshCw size={14} strokeWidth={1.5} />
                  Retry now
                </Button>
              ) : (
                <Button variant="accent" className="w-full sm:w-auto rounded-full" onClick={() => navigate('/register')}>
                  <Plus size={14} strokeWidth={1.75} />
                  Create workspace
                </Button>
              )}
              <Button variant="ghost" className="w-full sm:w-auto rounded-full" onClick={signOut}>
                <LogOut size={14} strokeWidth={1.5} />
                Sign out
              </Button>
            </div>
          </SpotlightCard>
        </div>
      </div>
    )
  }

  const section = resolveSection(location.pathname)
  const navSection: NavSection = section === 'invoice-editor' ? 'invoices' : section

  return (
    <div className="flex h-screen overflow-hidden bg-[var(--bg-canvas)]">
      <Sidebar
        active={navSection}
        collapsed={collapsed}
        onCollapsedChange={setCollapsed}
        mobileOpen={mobileOpen}
        onMobileClose={() => setMobileOpen(false)}
      />

      <div className="relative flex-1 flex flex-col min-w-0 h-screen overflow-hidden">
        {/* Site-wide living ambient backdrop behind all authenticated workspace views */}
        <AmbientBackdrop
          polarity={isDark ? 'dark' : 'light'}
          intensity="subtle"
          scrollContainer={mainEl}
        />

        <TopBar section={section} onMobileMenuOpen={() => setMobileOpen(true)} />

        {pendingInvites.length > 0 && (
          <div className="relative z-10 border-b border-[var(--hairline)] bg-[var(--accent-soft)] backdrop-blur-md px-4 lg:px-8 py-2 flex items-center justify-between gap-3 text-[12px]">
            <span className="text-[var(--text-primary)]">
              You have <strong className="font-mono-tabular">{pendingInvites.length}</strong> pending team{' '}
              {pendingInvites.length === 1 ? 'invitation' : 'invitations'} (
              {pendingInvites[0].tenantName || pendingInvites[0].tenantSlug}).
            </span>
            <div className="flex items-center gap-2">
              <Button
                size="sm"
                variant="accent"
                disabled={inviteBusyId === pendingInvites[0].id}
                onClick={() => handleAcceptInvite(pendingInvites[0].id)}
              >
                Accept
              </Button>
              <Button
                size="sm"
                variant="ghost"
                disabled={inviteBusyId === pendingInvites[0].id}
                onClick={() => handleDeclineInvite(pendingInvites[0].id)}
              >
                Decline
              </Button>
            </div>
          </div>
        )}

        <main ref={setMainEl} className="relative z-10 flex-1 overflow-y-auto px-4 lg:px-8 py-6">
          <div className="max-w-[1440px] mx-auto w-full">
            {isCurrentWorkspaceSuspended ? (
              <div className="min-h-[60vh] flex items-center justify-center">
                <SpotlightCard className="w-full max-w-md rounded-[20px] border border-[var(--negative)]/30 bg-[var(--bg-surface)]/95 p-8 text-center space-y-5">
                  <div className="w-11 h-11 rounded-[12px] bg-[var(--negative-soft)] text-[var(--negative)] flex items-center justify-center mx-auto">
                    <AlertTriangle size={20} strokeWidth={1.6} />
                  </div>
                  <div className="space-y-1.5">
                    <h1 className="text-[20px] font-medium text-[var(--text-primary)] tracking-[-0.02em]">
                      Workspace suspended
                    </h1>
                    <p className="text-[13px] text-[var(--text-secondary)] leading-[1.55]">
                      {suspendedWorkspaceNotice ||
                        `This workspace (${currentWorkspace?.name}) has been suspended by a platform administrator. Contact Invox support for assistance.`}
                    </p>
                  </div>
                  {workspaces.some((w) => w.status === 'ACTIVE' && w.id !== currentWorkspace?.id) && (
                    <div className="space-y-2 pt-1">
                      <p className="text-[11.5px] text-[var(--text-muted)]">Switch to an active workspace</p>
                      <div className="flex flex-wrap items-center justify-center gap-2">
                        {workspaces
                          .filter((w) => w.status === 'ACTIVE' && w.id !== currentWorkspace?.id)
                          .map((activeWs) => (
                            <Button
                              key={activeWs.id}
                              variant="accent"
                              size="sm"
                              className="rounded-full"
                              onClick={async () => {
                                await selectWorkspace(activeWs.slug)
                                navigate(`/${activeWs.slug}/dashboard`)
                              }}
                            >
                              Open {activeWs.name}
                            </Button>
                          ))}
                      </div>
                    </div>
                  )}
                  <div className="flex items-center justify-center gap-2.5 pt-1">
                    <Button variant="secondary" size="sm" className="rounded-full" onClick={() => navigate('/register')}>
                      <Plus size={14} strokeWidth={1.7} />
                      Create workspace
                    </Button>
                    <Button variant="ghost" size="sm" className="rounded-full" onClick={signOut}>
                      <LogOut size={14} strokeWidth={1.6} />
                      Sign out
                    </Button>
                  </div>
                </SpotlightCard>
              </div>
            ) : (
              <AnimatePresence mode="wait">
                <motion.div
                  key={location.pathname}
                  initial={{ opacity: 0, y: 6 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -4 }}
                  transition={{ duration: 0.2, ease: EASE_OUT_EXPO }}
                >
                  <Outlet />
                </motion.div>
              </AnimatePresence>
            )}
          </div>
        </main>
      </div>

      <CommandPalette />
    </div>
  )
}
