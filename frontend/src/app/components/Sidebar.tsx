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
} from 'lucide-react'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Kbd } from './UiPrimitives'
import { DURATION, EASE_DRAWER, EASE_OUT_EXPO, SPRING_INDICATOR } from '../lib/motion'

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
    return (
      <aside
        className={`relative z-20 flex flex-col h-full bg-[var(--bg-surface)]/95 backdrop-blur-md border-r border-[var(--hairline)] ${
          isRail ? 'w-[80px] px-3' : 'w-[240px] px-4'
        } py-4`}
      >
        {/* Brand + Collapse toggle (4px/8px grid per Ref 4) */}
        <div
          className={`flex items-center h-8 mb-4 ${isRail ? 'justify-center' : 'justify-between px-1'}`}
        >
          <button
            onClick={() => goTo('dashboard')}
            className="text-[var(--text-primary)] cursor-pointer flex items-center"
            aria-label="Invox overview"
          >
            <InvoxLogo compact={isRail} />
          </button>
          {!isMobileDrawer && !isRail && (
            <button
              onClick={() => onCollapsedChange(true)}
              className="w-7 h-7 rounded-[6px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
              aria-label="Collapse sidebar"
            >
              <PanelLeftClose size={16} strokeWidth={1.5} />
            </button>
          )}
        </div>

        {!isMobileDrawer && isRail && (
          <button
            onClick={() => onCollapsedChange(false)}
            className="w-9 h-8 mx-auto mb-4 rounded-[8px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)] transition-colors cursor-pointer"
            aria-label="Expand sidebar"
            title="Expand sidebar"
          >
            <PanelLeftOpen size={16} strokeWidth={1.5} />
          </button>
        )}

        {/* Workspace Switcher */}
        <div className="relative mb-4">
          <button
            onClick={() => setWsOpen((o) => !o)}
            className={`w-full h-10 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-canvas)] hover:bg-[var(--bg-raised)] transition-colors flex items-center cursor-pointer ${
              isRail ? 'justify-center px-0' : 'justify-between px-2.5 gap-2'
            }`}
            title={isRail ? currentWorkspace?.name : undefined}
          >
            <span className="flex items-center gap-2 min-w-0">
              <span className="w-6 h-6 rounded-[6px] bg-[var(--accent-soft)] text-[var(--accent)] font-mono-tabular text-[11px] font-medium flex items-center justify-center flex-shrink-0">
                {(currentWorkspace?.name || 'W').slice(0, 2).toUpperCase()}
              </span>
              {!isRail && (
                <span className="truncate text-[13px] font-medium text-[var(--text-primary)]">
                  {currentWorkspace?.name || 'Workspace'}
                </span>
              )}
            </span>
            {!isRail && (
              <ChevronsUpDown size={14} strokeWidth={1.5} className="text-[var(--text-muted)] flex-shrink-0" />
            )}
          </button>

          <AnimatePresence>
            {wsOpen && (
              <motion.div
                initial={{ opacity: 0, y: 4, scale: 0.96 }}
                animate={{
                  opacity: 1,
                  y: 0,
                  scale: 1,
                  transition: { duration: DURATION.menu, ease: EASE_OUT_EXPO },
                }}
                exit={{
                  opacity: 0,
                  y: 2,
                  scale: 0.96,
                  transition: { duration: DURATION.exit, ease: EASE_OUT_EXPO },
                }}
                className={`origin-top-left absolute top-12 z-40 rounded-[10px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] shadow-[var(--shadow-md)] p-1.5 ${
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
                    {ws.id === currentWorkspace?.id ? (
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
          className={`h-8 mb-6 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-raised)]/60 hover:bg-[var(--bg-raised)] text-[var(--text-muted)] flex items-center transition-colors cursor-pointer ${
            isRail ? 'justify-center px-0' : 'justify-between px-2.5'
          }`}
          title="Search (⌘K)"
        >
          <span className="flex items-center gap-2 text-[13px]">
            <Search size={14} strokeWidth={1.5} />
            {!isRail && <span>Search</span>}
          </span>
          {!isRail && <Kbd>⌘K</Kbd>}
        </button>

        {/* Main Navigation (36px row height, 4px gap) */}
        <nav className="flex-1 flex flex-col">
          {!isRail && (
            <span className="px-2.5 mb-2 text-[12px] font-medium text-[var(--text-muted)]">
              Workspace
            </span>
          )}
          <div className="space-y-1">
            {MAIN_ITEMS.map((item) => {
              const isActive = active === item.id
              const Icon = item.icon
              return (
                <button
                  key={item.id}
                  onClick={() => goTo(item.id)}
                  title={isRail ? item.label : undefined}
                  className={`relative group w-full h-9 rounded-[8px] flex items-center cursor-pointer transition-colors duration-150 ${
                    isRail ? 'justify-center px-0' : 'px-2.5 gap-2.5'
                  } ${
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
                    strokeWidth={1.5}
                    className={`relative z-10 flex-shrink-0 ${
                      isActive ? 'text-[var(--accent)]' : 'text-[var(--text-muted)]'
                    }`}
                  />
                  {!isRail && <span className="relative z-10 text-[14px] truncate">{item.label}</span>}
                  {isRail && (
                    <span className="pointer-events-none opacity-0 group-hover:opacity-100 transition-opacity duration-150 absolute left-[68px] z-50 px-2.5 py-1 rounded-[6px] bg-[var(--text-primary)] text-[var(--bg-canvas)] text-[12px] whitespace-nowrap shadow-[var(--shadow-md)]">
                      {item.label}
                    </span>
                  )}
                </button>
              )
            })}
          </div>

          <div className="mt-6">
            {!isRail && (
              <span className="block px-2.5 mb-2 text-[12px] font-medium text-[var(--text-muted)]">
                System
              </span>
            )}
            <div className="space-y-1">
              <button
                onClick={() => goTo('settings')}
                title={isRail ? 'Settings' : undefined}
                className={`relative group w-full h-9 rounded-[8px] flex items-center cursor-pointer transition-colors duration-150 ${
                  isRail ? 'justify-center px-0' : 'px-2.5 gap-2.5'
                } ${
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
                  strokeWidth={1.5}
                  className={`relative z-10 flex-shrink-0 ${
                    active === 'settings' ? 'text-[var(--accent)]' : 'text-[var(--text-muted)]'
                  }`}
                />
                {!isRail && <span className="relative z-10 text-[14px]">Settings</span>}
              </button>

              <button
                onClick={toggleDark}
                title={isRail ? (isDark ? 'Ivory light' : 'Obsidian dark') : undefined}
                className={`group w-full h-9 rounded-[8px] flex items-center text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-raised)]/70 transition-colors cursor-pointer ${
                  isRail ? 'justify-center px-0' : 'px-2.5 gap-2.5'
                }`}
              >
                {isDark ? (
                  <Sun size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                ) : (
                  <Moon size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                )}
                {!isRail && (
                  <span className="text-[14px]">{isDark ? 'Light mode' : 'Dark mode'}</span>
                )}
              </button>
            </div>
          </div>
        </nav>

        {/* Bottom User Profile */}
        <div className="pt-4 mt-4 border-t border-[var(--hairline)]">
          <div className={`flex items-center ${isRail ? 'justify-center' : 'justify-between gap-2'}`}>
            <div className="flex items-center gap-2.5 min-w-0">
              <span className="w-8 h-8 rounded-full bg-[var(--bg-raised)] border border-[var(--hairline-strong)] flex items-center justify-center text-[11px] font-medium text-[var(--text-primary)] flex-shrink-0">
                {currentUser?.initials || 'U'}
              </span>
              {!isRail && (
                <div className="min-w-0">
                  <p className="text-[13px] font-medium text-[var(--text-primary)] truncate leading-tight">
                    {currentUser?.name || 'Member'}
                  </p>
                  <p className="text-[11px] font-mono-tabular text-[var(--text-muted)] truncate leading-tight mt-0.5">
                    {currentWorkspace?.role || 'USER'}
                  </p>
                </div>
              )}
            </div>
            {!isRail && (
              <button
                onClick={signOut}
                className="w-8 h-8 rounded-[8px] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--negative)] hover:bg-[var(--negative-soft)] transition-colors cursor-pointer flex-shrink-0"
                title="Sign out"
                aria-label="Sign out"
              >
                <LogOut size={15} strokeWidth={1.5} />
              </button>
            )}
          </div>
        </div>
      </aside>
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
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: DURATION.fast }}
              className="absolute inset-0 bg-black/50"
              onClick={onMobileClose}
            />
            <motion.div
              initial={{ x: '-100%' }}
              animate={{ x: 0, transition: { duration: DURATION.panel, ease: EASE_DRAWER } }}
              exit={{ x: '-100%', transition: { duration: DURATION.panelExit, ease: EASE_DRAWER } }}
              className="relative z-10 h-full"
            >
              {sidebarContent(true)}
            </motion.div>
          </div>
        )}
      </AnimatePresence>
    </>
  )
}
