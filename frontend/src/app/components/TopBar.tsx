import { useNavigate } from 'react-router'
import { Menu, Plus, Search } from 'lucide-react'
import { useApp } from '../context/AppContext'
import { Button, Kbd, StatusDot } from './UiPrimitives'
import type { NavSection } from './Sidebar'

const TITLES: Record<NavSection | 'invoice-editor', string> = {
  dashboard: 'Overview',
  invoices: 'Invoices',
  'invoice-editor': 'Invoice editor',
  customers: 'Customers',
  products: 'Products',
  settings: 'Settings',
}

export function TopBar({
  section,
  onMobileMenuOpen,
}: {
  section: NavSection | 'invoice-editor'
  onMobileMenuOpen: () => void
}) {
  const { currentWorkspace, gatewayOffline, setCommandPaletteOpen, can } = useApp()
  const navigate = useNavigate()

  return (
    <header className="relative z-20 h-14 flex-shrink-0 border-b border-[var(--hairline)] bg-[var(--bg-canvas)]/82 backdrop-blur-md px-4 lg:px-8 flex items-center justify-between gap-4">
      <div className="flex items-center gap-3 min-w-0">
        <button
          onClick={onMobileMenuOpen}
          className="lg:hidden w-8 h-8 rounded-[8px] flex items-center justify-center text-[var(--text-secondary)] hover:bg-[var(--bg-raised)] cursor-pointer"
          aria-label="Open menu"
        >
          <Menu size={18} strokeWidth={1.5} />
        </button>
        <h1 className="text-[15px] font-medium text-[var(--text-primary)] truncate">
          {TITLES[section]}
        </h1>
        {currentWorkspace && (
          <span className="hidden sm:inline font-mono-tabular text-[12px] text-[var(--text-muted)]">
            {currentWorkspace.currency}
          </span>
        )}
      </div>

      <div className="flex items-center gap-2.5">
        <StatusDot
          tone={gatewayOffline ? 'amber' : 'green'}
          label={gatewayOffline ? 'Reconnecting' : 'Connected'}
        />
        <button
          onClick={() => setCommandPaletteOpen(true)}
          className="hidden md:inline-flex items-center gap-2 h-8 px-2.5 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-surface)] hover:bg-[var(--bg-raised)] text-[12px] text-[var(--text-muted)] transition-colors cursor-pointer"
        >
          <Search size={13} strokeWidth={1.5} />
          <span>Commands</span>
          <Kbd>⌘K</Kbd>
        </button>
        {can('invoices:write') && currentWorkspace && section !== 'invoice-editor' && (
          <Button
            variant="accent"
            size="sm"
            onClick={() => navigate(`/${currentWorkspace.slug}/invoices/new`)}
          >
            <Plus size={14} strokeWidth={1.75} />
            New invoice
          </Button>
        )}
      </div>
    </header>
  )
}
