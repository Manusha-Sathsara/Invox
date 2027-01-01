import { useEffect } from 'react'
import { Command } from 'cmdk'
import { useNavigate } from 'react-router'
import {
  LayoutDashboard,
  FileText,
  Users,
  Package,
  Settings,
  Plus,
  Moon,
  Sun,
  Building2,
  Search,
} from 'lucide-react'
import { useApp } from '../context/AppContext'

export function CommandPalette() {
  const {
    commandPaletteOpen,
    setCommandPaletteOpen,
    currentWorkspace,
    workspaces,
    selectWorkspace,
    isDark,
    toggleDark,
    can,
  } = useApp()
  const navigate = useNavigate()

  const close = () => setCommandPaletteOpen(false)
  const go = (path: string) => {
    close()
    navigate(path)
  }

  useEffect(() => {
    if (!commandPaletteOpen) return
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        setCommandPaletteOpen(false)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [commandPaletteOpen, setCommandPaletteOpen])

  if (!currentWorkspace || !commandPaletteOpen) return null
  const base = `/${currentWorkspace.slug}`

  // Instant open/close — keyboard-triggered 100+/day tool (emil-design-eng Step 1)
  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center pt-[14vh] px-4">
      <div className="absolute inset-0 bg-black/50" onClick={close} aria-hidden="true" />
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Command palette"
        className="relative z-10 w-full max-w-xl rounded-[14px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] shadow-[var(--shadow-lg)] overflow-hidden"
      >
        <Command className="w-full">
              <div className="flex items-center gap-2.5 px-4 h-12 border-b border-[var(--hairline)]">
                <Search size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                <Command.Input
                  autoFocus
                  placeholder="Jump to page or run action"
                  className="flex-1 bg-transparent text-[14px] text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                />
                <kbd className="px-1.5 h-5 inline-flex items-center rounded-[5px] border border-[var(--hairline)] bg-[var(--bg-raised)] font-mono-tabular text-[11px] text-[var(--text-muted)]">
                  Esc
                </kbd>
              </div>
              <Command.List className="max-h-[340px] overflow-y-auto p-2">
                <Command.Empty className="py-8 text-center text-[13px] text-[var(--text-muted)]">
                  No matching commands
                </Command.Empty>

                <Command.Group
                  heading="Navigate"
                  className="[&_[cmdk-group-heading]]:px-2.5 [&_[cmdk-group-heading]]:py-1.5 [&_[cmdk-group-heading]]:text-[11px] [&_[cmdk-group-heading]]:font-medium [&_[cmdk-group-heading]]:text-[var(--text-muted)]"
                >
                  {[
                    { label: 'Overview', icon: LayoutDashboard, path: `${base}/dashboard` },
                    { label: 'Invoices', icon: FileText, path: `${base}/invoices` },
                    { label: 'Customers', icon: Users, path: `${base}/customers` },
                    { label: 'Products', icon: Package, path: `${base}/products` },
                    { label: 'Settings', icon: Settings, path: `${base}/settings` },
                  ].map((item) => (
                    <Command.Item
                      key={item.path}
                      onSelect={() => go(item.path)}
                      className="flex items-center gap-2.5 h-9 px-2.5 rounded-[8px] text-[13px] text-[var(--text-primary)] cursor-pointer data-[selected=true]:bg-[var(--bg-raised)]"
                    >
                      <item.icon size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                      {item.label}
                    </Command.Item>
                  ))}
                </Command.Group>

                {can('invoices:write') && (
                  <Command.Group
                    heading="Actions"
                    className="mt-2 [&_[cmdk-group-heading]]:px-2.5 [&_[cmdk-group-heading]]:py-1.5 [&_[cmdk-group-heading]]:text-[11px] [&_[cmdk-group-heading]]:font-medium [&_[cmdk-group-heading]]:text-[var(--text-muted)]"
                  >
                    <Command.Item
                      onSelect={() => go(`${base}/invoices/new`)}
                      className="flex items-center gap-2.5 h-9 px-2.5 rounded-[8px] text-[13px] text-[var(--text-primary)] cursor-pointer data-[selected=true]:bg-[var(--bg-raised)]"
                    >
                      <Plus size={16} strokeWidth={1.5} className="text-[var(--accent)]" />
                      New invoice
                    </Command.Item>
                  </Command.Group>
                )}

                {workspaces.length > 1 && (
                  <Command.Group
                    heading="Switch workspace"
                    className="mt-2 [&_[cmdk-group-heading]]:px-2.5 [&_[cmdk-group-heading]]:py-1.5 [&_[cmdk-group-heading]]:text-[11px] [&_[cmdk-group-heading]]:font-medium [&_[cmdk-group-heading]]:text-[var(--text-muted)]"
                  >
                    {workspaces.map((ws) => (
                      <Command.Item
                        key={ws.id}
                        onSelect={async () => {
                          close()
                          await selectWorkspace(ws.slug)
                          navigate(`/${ws.slug}/dashboard`)
                        }}
                        className="flex items-center justify-between h-9 px-2.5 rounded-[8px] text-[13px] text-[var(--text-primary)] cursor-pointer data-[selected=true]:bg-[var(--bg-raised)]"
                      >
                        <span className="inline-flex items-center gap-2.5">
                          <Building2 size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                          {ws.name}
                        </span>
                        <span className="font-mono-tabular text-[11px] text-[var(--text-muted)]">
                          {ws.role}
                        </span>
                      </Command.Item>
                    ))}
                  </Command.Group>
                )}

                <Command.Group
                  heading="Preferences"
                  className="mt-2 [&_[cmdk-group-heading]]:px-2.5 [&_[cmdk-group-heading]]:py-1.5 [&_[cmdk-group-heading]]:text-[11px] [&_[cmdk-group-heading]]:font-medium [&_[cmdk-group-heading]]:text-[var(--text-muted)]"
                >
                  <Command.Item
                    onSelect={() => {
                      toggleDark()
                      close()
                    }}
                    className="flex items-center gap-2.5 h-9 px-2.5 rounded-[8px] text-[13px] text-[var(--text-primary)] cursor-pointer data-[selected=true]:bg-[var(--bg-raised)]"
                  >
                    {isDark ? (
                      <Sun size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                    ) : (
                      <Moon size={16} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                    )}
                    Switch to {isDark ? 'ivory light' : 'obsidian dark'} theme
                  </Command.Item>
                </Command.Group>
              </Command.List>
        </Command>
      </div>
    </div>
  )
}
