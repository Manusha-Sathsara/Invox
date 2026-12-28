import { useEffect, useState } from 'react'
import { Outlet, useLocation, useNavigate, useParams } from 'react-router'
import { AnimatePresence, motion } from 'motion/react'
import { Building2, LogOut, Mail, Plus, RefreshCw } from 'lucide-react'
import { toast } from 'sonner'
import { useApp } from '../context/AppContext'
import { tenantApi } from '../services/invoxApi'
import { Sidebar, type NavSection } from '../components/Sidebar'
import { TopBar } from '../components/TopBar'
import { CommandPalette } from '../components/CommandPalette'
import { Button, EmptyState } from '../components/UiPrimitives'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

function resolveSection(pathname: string): NavSection | 'invoice-editor' {
  const parts = pathname.split('/').filter(Boolean)
  const segment = parts[1] || 'dashboard'
  if (segment === 'invoices' && parts.length > 2) return 'invoice-editor'
  if (segment === 'invoices' || segment === 'customers' || segment === 'products' || segment === 'settings') {
    return segment
  }
  return 'dashboard'
}

export function AppLayout() {
  const {
    isAuthenticated,
    currentUser,
    workspaces,
    workspacesLoading,
    gatewayOffline,
    currentWorkspace,
    pendingInvites,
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

  useEffect(() => {
    if (!isAuthenticated) {
      navigate('/', { replace: true })
    }
  }, [isAuthenticated, navigate])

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

  if (!isAuthenticated) return null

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

  if (workspacesLoading && workspaces.length === 0) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] text-[var(--text-muted)] text-[13px]">
        Loading workspace
      </div>
    )
  }

  if (!currentWorkspace && workspaces.length === 0) {
    return (
      <div className="min-h-screen bg-[var(--bg-canvas)] flex flex-col items-center justify-center p-6">
        <div className="w-full max-w-md space-y-4">
          {pendingInvites.length > 0 && (
            <div className="rounded-[14px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] p-5 space-y-3">
              <div className="flex items-center gap-2 text-[13px] font-medium text-[var(--text-primary)]">
                <Mail size={15} strokeWidth={1.5} className="text-[var(--accent)]" />
                Pending invitations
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
                    <p className="text-[12px] font-mono-tabular text-[var(--text-muted)]">{inv.role}</p>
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
            </div>
          )}

          <EmptyState
            icon={<Building2 size={18} strokeWidth={1.5} />}
            title={gatewayOffline ? 'Gateway unreachable' : 'No workspace yet'}
            description={
              gatewayOffline
                ? 'Start PostgreSQL, the 6 microservices, and WSO2 APIM, then retry.'
                : `Signed in as ${currentUser?.email || 'your account'}. Create a workspace to start invoicing.`
            }
            action={
              <div className="flex flex-col gap-2 w-full sm:w-auto sm:flex-row">
                {gatewayOffline ? (
                  <Button variant="accent" onClick={() => refreshWorkspaces()}>
                    <RefreshCw size={14} strokeWidth={1.5} />
                    Retry connection
                  </Button>
                ) : (
                  <Button variant="accent" onClick={() => navigate('/register')}>
                    <Plus size={14} strokeWidth={1.75} />
                    Create workspace
                  </Button>
                )}
                <Button variant="ghost" onClick={signOut}>
                  <LogOut size={14} strokeWidth={1.5} />
                  Sign out
                </Button>
              </div>
            }
          />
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

      <div className="flex-1 flex flex-col min-w-0 h-screen overflow-hidden">
        <TopBar section={section} onMobileMenuOpen={() => setMobileOpen(true)} />

        {pendingInvites.length > 0 && (
          <div className="border-b border-[var(--hairline)] bg-[var(--accent-soft)] px-4 lg:px-8 py-2 flex items-center justify-between gap-3 text-[12px]">
            <span className="text-[var(--text-primary)]">
              You have <strong className="font-mono-tabular">{pendingInvites.length}</strong> pending workspace{' '}
              {pendingInvites.length === 1 ? 'invitation' : 'invitations'} ({pendingInvites[0].tenantName || pendingInvites[0].tenantSlug}).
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

        <main className="flex-1 overflow-y-auto px-4 lg:px-8 py-6">
          <div className="max-w-[1440px] mx-auto w-full">
            <AnimatePresence mode="wait">
              <motion.div
                key={location.pathname}
                initial={{ opacity: 0, y: 8 }}
                animate={{ opacity: 1, y: 0 }}
                exit={{ opacity: 0, y: -4 }}
                transition={{ duration: DURATION.panel, ease: EASE_OUT_EXPO }}
              >
                <Outlet />
              </motion.div>
            </AnimatePresence>
          </div>
        </main>
      </div>

      <CommandPalette />
    </div>
  )
}
