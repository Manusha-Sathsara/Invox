import { useState } from 'react'
import { useNavigate } from 'react-router'
import { AnimatePresence, motion } from 'motion/react'
import {
  LayoutDashboard,
  FileText,
  Users,
  Package,
  Settings,
  PanelLeftClose,
  PanelLeftOpen,
  ChevronsUpDown,
  Check,
  Plus,
  Moon,
  Sun,
  LogOut,
  Search,
  ShieldCheck,
} from 'lucide-react'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Kbd } from './UiPrimitives'
import { DURATION, EASE_OUT_EXPO, SPRING_INDICATOR } from '../lib/motion'

export type NavSection = 'dashboard' | 'invoices' | 'customers' | 'products' | 'settings'

interface SidebarProps {
  active: NavSection
  collapsed: boolean
  onCollapsedChange: (next: boolean) => void
  mobileOpen: boolean
  onMobileClose: () => void
}

const MAIN_ITEMS: Array<{ id: NavSection; label: string; icon: typeof LayoutDashboard }> = [
  { id: 'dashboard', label: 'Overview', icon: LayoutDashboard },
  { id: 'invoices', label: 'Invoices', icon: FileText },
  { id: 'customers', label: 'Customers', icon: Users },
  { id: 'products', label: 'Products', icon: Package },
]

const RAIL_SPRING = { type: 'spring' as const, stiffness: 310, damping: 33, mass: 0.85 }
const DRAWER_SPRING = { type: 'spring' as const, stiffness: 340, damping: 34, mass: 0.85 }
const LABEL_TRANSITION = { duration: 0.2, ease: EASE_OUT_EXPO }

export function Sidebar({
  active,
  collapsed,
  onCollapsedChange,
  mobileOpen,
  onMobileClose,
}: SidebarProps) {
  const {
    currentUser,
    workspaces,
    currentWorkspace,
    superAdminEligible,
    selectWorkspace,
    isDark,
    toggleDark,
    signOut,
    setCommandPaletteOpen,
  } = useApp()
  const navigate = useNavigate()
  const [wsOpen, setWsOpen] = useState(false)

  const goTo = (section: NavSection) => {
    if (!currentWorkspace) return
    navigate(`/${currentWorkspace.slug}/${section}`)
    onMobileClose()
  }

  const sidebarContent = (isMobileDrawer: boolean) => {
    const isRail = !isMobileDrawer && collapsed
    const expandedWidth = isMobileDrawer ? 260 : 244

    return (
      <motion.aside
        initial={false}
        animate={{ width: isRail ? 76 : expandedWidth }}
        transition={RAIL_SPRING}
        className="relative z-20 flex flex-col h-full bg-[var(--bg-surface)]/95 backdrop-blur-xl border-r border-[var(--hairline)] px-3.5 py-4 overflow-hidden select-none"
      >
        {/* Brand + Collapse/Expand Toggle (fixed left icon anchor — zero jump) */}
        <div className="flex items-center justify-between h-9 mb-4 px-1">
          <button
            onClick={() => goTo('dashboard')}
            className="text-[var(--text-primary)] cursor-pointer flex items-center min-w-0 overflow-hidden"
            aria-label="Invox overview"
          >
            <InvoxLogo compact={isRail} />
          </button>

          {!isMobileDrawer && (
            <motion.button
              layout
              onClick={() => onCollapsedChange(!collapsed)}
              transition={RAIL_SPRING}
              className="w-7 h-7 rounded-[7px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors duration-200 cursor-pointer flex-shrink-0"
              aria-label={isRail ? 'Expand sidebar' : 'Collapse sidebar'}
              title={isRail ? 'Expand sidebar' : 'Collapse sidebar'}
            >
              {isRail ? (
                <PanelLeftOpen size={15} strokeWidth={1.6} />
              ) : (
                <PanelLeftClose size={15} strokeWidth={1.6} />
              )}
            </motion.button>
          )}
        </div>

        {/* Workspace Switcher */}
        <div className="relative mb-3.5">
          <button
            onClick={() => setWsOpen((o) => !o)}
            className="w-full h-10 rounded-[9px] border border-[var(--hairline)] bg-[var(--bg-canvas)]/90 hover:bg-[var(--bg-raised)] hover:border-[var(--hairline-strong)] transition-colors duration-200 flex items-center px-[11px] gap-2.5 cursor-pointer overflow-hidden"
            title={isRail ? currentWorkspace?.name : undefined}
          >
            <span className="w-6 h-6 rounded-[6px] bg-[var(--accent-soft)] text-[var(--accent)] font-mono-tabular text-[11px] font-medium flex items-center justify-center flex-shrink-0">
              {(currentWorkspace?.name || 'W').slice(0, 2).toUpperCase()}
            </span>
            <motion.span
              animate={{ opacity: isRail ? 0 : 1, x: isRail ? -8 : 0 }}
              transition={LABEL_TRANSITION}
              className="flex-1 min-w-0 flex items-center justify-between gap-2 whitespace-nowrap"
            >
              <span className="truncate text-[13px] font-medium text-[var(--text-primary)]">
                {currentWorkspace?.name || 'Workspace'}
              </span>
              <ChevronsUpDown
                size={14}
                strokeWidth={1.5}
                className="text-[var(--text-muted)] flex-shrink-0"
              />
            </motion.span>
          </button>

          <AnimatePresence>
            {wsOpen && (
              <motion.div
                initial={{ opacity: 0, y: 6, scale: 0.96 }}
                animate={{
                  opacity: 1,
                  y: 0,
                  scale: 1,
                  transition: { duration: DURATION.menu, ease: EASE_OUT_EXPO },
                }}
                exit={{
                  opacity: 0,
                  y: 4,
                  scale: 0.96,
                  transition: { duration: DURATION.exit, ease: EASE_OUT_EXPO },
                }}
                className={`origin-top-left absolute top-12 z-40 rounded-[11px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] shadow-[var(--shadow-md)] p-1.5 ${
                  isRail ? 'left-0 w-56' : 'left-0 right-0'
                }`}
              >
                {workspaces.map((ws) => (
                  <button
                    key={ws.id}
                    onClick={async () => {
                      setWsOpen(false)
                      await selectWorkspace(ws.slug)
                      navigate(`/${ws.slug}/dashboard`)
                    }}
                    className="w-full h-9 px-2.5 rounded-[7px] flex items-center justify-between gap-2 text-[13px] text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
                  >
                    <span className="truncate">{ws.name}</span>
                    {ws.status === 'SUSPENDED' ? (
                      <span className="font-mono-tabular text-[10px] px-1.5 py-0.5 rounded bg-[var(--negative-soft)] text-[var(--negative)] flex-shrink-0">
                        Suspended
                      </span>
                    ) : ws.id === currentWorkspace?.id ? (
                      <Check size={14} strokeWidth={1.75} className="text-[var(--accent)] flex-shrink-0" />
                    ) : (
                      <span className="font-mono-tabular text-[11px] text-[var(--text-muted)]">
                        {ws.currency}
                      </span>
                    )}
                  </button>
                ))}
                <div className="my-1 border-t border-[var(--hairline)]" />
                <button
                  onClick={() => {
                    setWsOpen(false)
                    navigate('/register')
                  }}
                  className="w-full h-8 px-2.5 rounded-[7px] flex items-center gap-2 text-[12px] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
                >
                  <Plus size={14} strokeWidth={1.5} />
                  New workspace
                </button>
              </motion.div>
            )}
          </AnimatePresence>
        </div>

        {/* Search / Command trigger */}
        <button
          onClick={() => setCommandPaletteOpen(true)}
          className="h-8 mb-5 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-raised)]/55 hover:bg-[var(--bg-raised)] hover:border-[var(--hairline-strong)] text-[var(--text-muted)] flex items-center px-[15px] gap-2.5 transition-colors duration-200 cursor-pointer overflow-hidden"
          title="Search (⌘K)"
        >
          <Search size={14} strokeWidth={1.5} className="flex-shrink-0" />
          <motion.span
            animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
            transition={LABEL_TRANSITION}
            className="flex-1 flex items-center justify-between text-[13px] whitespace-nowrap"
          >
            <span>Search</span>
            <Kbd>⌘K</Kbd>
          </motion.span>
        </button>

        {/* Main Navigation (fixed icon x-coordinate so icons glide smoothly without jumping) */}
        <nav className="flex-1 flex flex-col">
          <motion.span
            animate={{
              opacity: isRail ? 0 : 1,
              height: isRail ? 0 : 18,
              marginBottom: isRail ? 0 : 6,
            }}
            transition={LABEL_TRANSITION}
            className="px-3 text-[11px] font-medium tracking-[0.02em] text-[var(--text-muted)] overflow-hidden whitespace-nowrap"
          >
            Workspace
          </motion.span>

          <div className="space-y-1">
            {MAIN_ITEMS.map((item) => {
              const isActive = active === item.id
              const Icon = item.icon
              return (
                <button
                  key={item.id}
                  onClick={() => goTo(item.id)}
                  title={isRail ? item.label : undefined}
                  className={`relative group w-full h-9 rounded-[8px] flex items-center px-[15px] gap-3 cursor-pointer transition-colors duration-200 overflow-hidden ${
                    isActive
                      ? 'text-[var(--text-primary)] font-medium'
                      : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)]/70'
                  }`}
                >
                  {isActive && (
                    <motion.span
                      layoutId={isMobileDrawer ? 'nav-pill-mobile' : 'nav-pill-desktop'}
                      transition={SPRING_INDICATOR}
                      className="absolute inset-0 rounded-[8px] bg-[var(--bg-raised)] border border-[var(--hairline-strong)]"
                    />
                  )}
                  <Icon
                    size={16}
                    strokeWidth={1.6}
                    className={`relative z-10 flex-shrink-0 transition-colors duration-200 ${
                      isActive
                        ? 'text-[var(--accent)]'
                        : 'text-[var(--text-muted)] group-hover:text-[var(--text-primary)]'
                    }`}
                  />
                  <motion.span
                    animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
                    transition={LABEL_TRANSITION}
                    className="relative z-10 text-[13.5px] whitespace-nowrap"
                  >
                    {item.label}
                  </motion.span>
                </button>
              )
            })}
          </div>

          <div className="mt-5 pt-4 border-t border-[var(--hairline)]/70">
            <motion.span
              animate={{
                opacity: isRail ? 0 : 1,
                height: isRail ? 0 : 18,
                marginBottom: isRail ? 0 : 6,
              }}
              transition={LABEL_TRANSITION}
              className="block px-3 text-[11px] font-medium tracking-[0.02em] text-[var(--text-muted)] overflow-hidden whitespace-nowrap"
            >
              System
            </motion.span>

            <div className="space-y-1">
              {superAdminEligible && (
                <button
                  onClick={() => {
                    navigate('/admin')
                    onMobileClose()
                  }}
                  title={isRail ? 'Platform Admin' : undefined}
                  className="group w-full h-9 rounded-[8px] flex items-center px-[15px] gap-3 text-[var(--accent)] hover:bg-[var(--accent-soft)] transition-colors duration-200 cursor-pointer overflow-hidden"
                >
                  <ShieldCheck
                    size={16}
                    strokeWidth={1.6}
                    className="flex-shrink-0 text-[var(--accent)]"
                  />
                  <motion.span
                    animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
                    transition={LABEL_TRANSITION}
                    className="text-[13.5px] font-medium whitespace-nowrap"
                  >
                    Platform Admin
                  </motion.span>
                </button>
              )}

              <button
                onClick={() => goTo('settings')}
                title={isRail ? 'Settings' : undefined}
                className={`relative group w-full h-9 rounded-[8px] flex items-center px-[15px] gap-3 cursor-pointer transition-colors duration-200 overflow-hidden ${
                  active === 'settings'
                    ? 'text-[var(--text-primary)] font-medium'
                    : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)]/70'
                }`}
              >
                {active === 'settings' && (
                  <motion.span
                    layoutId={isMobileDrawer ? 'nav-pill-mobile' : 'nav-pill-desktop'}
                    transition={SPRING_INDICATOR}
                    className="absolute inset-0 rounded-[8px] bg-[var(--bg-raised)] border border-[var(--hairline-strong)]"
                  />
                )}
                <Settings
                  size={16}
                  strokeWidth={1.6}
                  className={`relative z-10 flex-shrink-0 transition-colors duration-200 ${
                    active === 'settings'
                      ? 'text-[var(--accent)]'
                      : 'text-[var(--text-muted)] group-hover:text-[var(--text-primary)]'
                  }`}
                />
                <motion.span
                  animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
                  transition={LABEL_TRANSITION}
                  className="relative z-10 text-[13.5px] whitespace-nowrap"
                >
                  Settings
                </motion.span>
              </button>

              <button
                onClick={toggleDark}
                title={isRail ? (isDark ? 'Light mode' : 'Dark mode') : undefined}
                className="group w-full h-9 rounded-[8px] flex items-center px-[15px] gap-3 text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)]/70 transition-colors duration-200 cursor-pointer overflow-hidden"
              >
                {isDark ? (
                  <Sun
                    size={16}
                    strokeWidth={1.6}
                    className="flex-shrink-0 text-[var(--text-muted)] group-hover:text-[var(--accent)] transition-colors duration-200"
                  />
                ) : (
                  <Moon
                    size={16}
                    strokeWidth={1.6}
                    className="flex-shrink-0 text-[var(--text-muted)] group-hover:text-[var(--accent)] transition-colors duration-200"
                  />
                )}
                <motion.span
                  animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
                  transition={LABEL_TRANSITION}
                  className="text-[13.5px] whitespace-nowrap"
                >
                  {isDark ? 'Light mode' : 'Dark mode'}
                </motion.span>
              </button>
            </div>
          </div>
        </nav>

        {/* Bottom User Profile */}
        <div className="pt-3.5 mt-4 border-t border-[var(--hairline)]">
          <div className="flex items-center justify-between gap-2 px-[7px] overflow-hidden">
            <div className="flex items-center gap-2.5 min-w-0">
              <span className="w-8 h-8 rounded-full bg-[var(--bg-raised)] border border-[var(--hairline-strong)] flex items-center justify-center text-[11px] font-medium text-[var(--text-primary)] flex-shrink-0">
                {currentUser?.initials || 'U'}
              </span>
              <motion.div
                animate={{ opacity: isRail ? 0 : 1, x: isRail ? -6 : 0 }}
                transition={LABEL_TRANSITION}
                className="min-w-0 whitespace-nowrap"
              >
                <p className="text-[13px] font-medium text-[var(--text-primary)] truncate max-w-[125px] leading-tight">
                  {currentUser?.name || 'Member'}
                </p>
                <p className="text-[11px] font-mono-tabular text-[var(--text-muted)] truncate leading-tight mt-0.5">
                  {currentWorkspace?.role || 'USER'}
                </p>
              </motion.div>
            </div>
            <motion.button
              animate={{
                opacity: isRail ? 0 : 1,
                scale: isRail ? 0.85 : 1,
                pointerEvents: isRail ? 'none' : 'auto',
              }}
              transition={LABEL_TRANSITION}
              onClick={signOut}
              className="w-8 h-8 rounded-[8px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] transition-colors duration-200 cursor-pointer flex-shrink-0"
              title="Sign out"
              aria-label="Sign out"
            >
              <LogOut size={15} strokeWidth={1.5} />
            </motion.button>
          </div>
        </div>
      </motion.aside>
    )
  }

  return (
    <>
      <div className="hidden lg:block h-full flex-shrink-0">{sidebarContent(false)}</div>

      <AnimatePresence>
        {mobileOpen && (
          <div className="fixed inset-0 z-40 lg:hidden flex">
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1, transition: { duration: 0.24, ease: EASE_OUT_EXPO } }}
              exit={{ opacity: 0, transition: { duration: 0.18, ease: EASE_OUT_EXPO } }}
              className="absolute inset-0 bg-black/55 backdrop-blur-[3px]"
              onClick={onMobileClose}
            />
            <motion.div
              initial={{ x: '-100%' }}
              animate={{ x: 0, transition: DRAWER_SPRING }}
              exit={{ x: '-100%', transition: { duration: 0.22, ease: EASE_OUT_EXPO } }}
              className="relative z-10 h-full shadow-[0_24px_64px_rgba(0,0,0,0.5)]"
            >
              {sidebarContent(true)}
            </motion.div>
          </div>
        )}
      </AnimatePresence>
    </>
  )
}
