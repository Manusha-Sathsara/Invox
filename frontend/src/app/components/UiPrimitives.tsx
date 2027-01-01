import type {
  ButtonHTMLAttributes,
  InputHTMLAttributes,
  ReactNode,
  SelectHTMLAttributes,
  TextareaHTMLAttributes,
} from 'react'
import { AnimatePresence, motion } from 'motion/react'
import { X, ChevronLeft, ChevronRight } from 'lucide-react'
import { twMerge } from 'tailwind-merge'
import { DURATION, EASE_DRAWER, EASE_OUT_EXPO, useAnimatedNumber } from '../lib/motion'
import { SpotlightCard } from './motion/SpotlightCard'

// ─── Buttons ─────────────────────────────────────────────────────────────────

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'primary' | 'accent' | 'secondary' | 'ghost' | 'danger'
  size?: 'sm' | 'md' | 'lg'
  children: ReactNode
}

export function Button({
  variant = 'secondary',
  size = 'md',
  className = '',
  disabled,
  children,
  ...props
}: ButtonProps) {
  const sizes = {
    sm: 'h-8 px-3 text-[13px] gap-1.5 rounded-[8px]',
    md: 'h-9 px-4 text-[13px] gap-2 rounded-[8px]',
    lg: 'h-11 px-5 text-[14px] gap-2 rounded-[10px]',
  }
  const variants = {
    primary:
      'bg-[var(--text-primary)] text-[var(--bg-canvas)] hover:opacity-90 border border-transparent',
    accent:
      'bg-[var(--accent)] text-[var(--accent-ink)] hover:bg-[var(--accent-hover)] border border-transparent',
    secondary:
      'bg-[var(--bg-surface)] text-[var(--text-primary)] border border-[var(--hairline-strong)] hover:bg-[var(--bg-raised)]',
    ghost:
      'bg-transparent text-[var(--text-secondary)] border border-transparent hover:bg-[var(--bg-raised)] hover:text-[var(--text-primary)]',
    danger:
      'bg-[var(--negative-soft)] text-[var(--negative)] border border-[var(--negative)]/25 hover:bg-[var(--negative)] hover:text-white',
  }

  return (
    <button
      disabled={disabled}
      className={twMerge(
        'invox-press inline-flex items-center justify-center font-medium whitespace-nowrap transition-[background-color,color,border-color,opacity,transform] duration-[150ms] ease-[var(--ease-out)] cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed',
        sizes[size],
        variants[variant],
        className
      )}
      {...props}
    >
      {children}
    </button>
  )
}

// ─── Form Controls ───────────────────────────────────────────────────────────

const controlBase =
  'w-full rounded-[8px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] text-[var(--text-primary)] placeholder:text-[var(--text-muted)] text-[13px] transition-[border-color,background-color] duration-150 focus:outline-none focus:border-[var(--accent)]'

export function Field({
  label,
  hint,
  error,
  children,
}: {
  label: string
  hint?: ReactNode
  error?: string
  children: ReactNode
}) {
  return (
    <label className="block space-y-1.5">
      <div className="flex items-center justify-between gap-2">
        <span className="text-[12px] font-medium text-[var(--text-secondary)]">{label}</span>
        {hint && <span className="text-[11px] text-[var(--text-muted)]">{hint}</span>}
      </div>
      {children}
      {error && <p className="text-[12px] text-[var(--negative)]">{error}</p>}
    </label>
  )
}

export function Input({ className = '', ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return <input className={twMerge(controlBase, 'h-9 px-3', className)} {...props} />
}

export function Select({ className = '', children, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <select className={twMerge(controlBase, 'h-9 px-2.5 pr-8 cursor-pointer', className)} {...props}>
      {children}
    </select>
  )
}

export function Textarea({ className = '', ...props }: TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea className={twMerge(controlBase, 'px-3 py-2 resize-y min-h-[76px]', className)} {...props} />
}

// ─── Status Dot & Quiet Badge ────────────────────────────────────────────────

export type Tone = 'neutral' | 'amber' | 'green' | 'red'

const TONE_COLOR: Record<Tone, string> = {
  neutral: 'var(--text-muted)',
  amber: 'var(--accent)',
  green: 'var(--positive)',
  red: 'var(--negative)',
}

export function StatusDot({ tone = 'neutral', label }: { tone?: Tone; label?: string }) {
  return (
    <span className="inline-flex items-center gap-2 text-[12px] font-medium text-[var(--text-secondary)] whitespace-nowrap">
      <span
        className="w-1.5 h-1.5 rounded-full flex-shrink-0"
        style={{ backgroundColor: TONE_COLOR[tone] }}
      />
      {label}
    </span>
  )
}

export function statusTone(status: string): Tone {
  switch (status.toUpperCase()) {
    case 'PAID':
    case 'ACTIVE':
    case 'READY':
    case 'APPLIED':
    case 'SENT_OK':
    case 'ACCEPTED':
      return 'green'
    case 'OVERDUE':
    case 'DEAD_LETTER':
    case 'FAILED':
    case 'SUSPENDED':
    case 'REVOKED':
    case 'DECLINED':
    case 'EXPIRED':
      return 'red'
    case 'SENT':
    case 'PARTIAL':
    case 'PENDING':
    case 'PENDING_SYNC':
    case 'PROCESSING':
    case 'INVITED':
      return 'amber'
    default:
      return 'neutral'
  }
}

export function formatStatusLabel(status: string): string {
  return status
    .toLowerCase()
    .replace(/_/g, ' ')
    .replace(/^\w/, (c) => c.toUpperCase())
}

export function Kbd({ children }: { children: ReactNode }) {
  return (
    <kbd className="inline-flex items-center px-1.5 h-5 rounded-[5px] border border-[var(--hairline-strong)] bg-[var(--bg-raised)] font-mono-tabular text-[11px] text-[var(--text-muted)]">
      {children}
    </kbd>
  )
}

// ─── KPI Stat Card (Numbers only — unslop §7) ────────────────────────────────

export function KpiCard({
  label,
  value,
  format,
  delta,
  deltaTone = 'neutral',
}: {
  label: string
  value: number
  format: (n: number) => string
  delta?: string
  deltaTone?: Tone
}) {
  const animated = useAnimatedNumber(value)
  const deltaColor =
    deltaTone === 'green'
      ? 'text-[var(--positive)]'
      : deltaTone === 'red'
        ? 'text-[var(--negative)]'
        : 'text-[var(--text-muted)]'

  return (
    <SpotlightCard className="rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm p-5 flex flex-col justify-between gap-3 transition-[border-color] duration-200 hover:border-[var(--hairline-strong)]">
      <span className="text-[13px] text-[var(--text-secondary)]">{label}</span>
      <span className="text-[28px] leading-none font-medium tracking-[-0.025em] tabular-nums text-[var(--text-primary)]">
        {format(animated)}
      </span>
      {delta && <span className={`text-[12px] tabular-nums ${deltaColor}`}>{delta}</span>}
    </SpotlightCard>
  )
}

// ─── Empty State & Loading Skeleton ──────────────────────────────────────────

export function EmptyState({
  title,
  description,
  action,
  icon,
}: {
  title: string
  description: string
  action?: ReactNode
  icon?: ReactNode
}) {
  return (
    <SpotlightCard className="rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/92 backdrop-blur-sm px-6 py-12 text-center flex flex-col items-center">
      {icon && (
        <div className="w-11 h-11 rounded-[12px] border border-[var(--accent)]/25 bg-[var(--accent-soft)] flex items-center justify-center text-[var(--accent)] mb-4">
          {icon}
        </div>
      )}
      <h3 className="text-[15px] font-medium text-[var(--text-primary)]">{title}</h3>
      <p className="text-[13px] text-[var(--text-secondary)] mt-1.5 max-w-sm leading-[1.55]">{description}</p>
      {action && <div className="mt-5">{action}</div>}
    </SpotlightCard>
  )
}

export function SkeletonRow({ cols = 5 }: { cols?: number }) {
  return (
    <tr className="border-b border-[var(--hairline)]">
      {Array.from({ length: cols }).map((_, idx) => (
        <td key={idx} className="px-4 py-3.5">
          <div className="h-3.5 rounded bg-[var(--bg-raised)] w-3/4 opacity-70" />
        </td>
      ))}
    </tr>
  )
}

// ─── Modal & Slide-Over Drawer ───────────────────────────────────────────────

export function Modal({
  open,
  onClose,
  title,
  description,
  children,
  footer,
  maxWidth = 'max-w-lg',
}: {
  open: boolean
  onClose: () => void
  title: string
  description?: string
  children: ReactNode
  footer?: ReactNode
  maxWidth?: string
}) {
  return (
    <AnimatePresence>
      {open && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: DURATION.fast }}
            className="absolute inset-0 bg-black/50"
            onClick={onClose}
          />
          <motion.div
            initial={{ opacity: 0, y: 10, scale: 0.97 }}
            animate={{
              opacity: 1,
              y: 0,
              scale: 1,
              transition: { duration: 0.24, ease: EASE_OUT_EXPO },
            }}
            exit={{
              opacity: 0,
              y: 6,
              scale: 0.97,
              transition: { duration: DURATION.exit, ease: EASE_OUT_EXPO },
            }}
            role="dialog"
            aria-modal="true"
            aria-label={title}
            className={`relative z-10 w-full ${maxWidth} rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] shadow-[var(--shadow-lg)] overflow-hidden`}
          >
            <div className="flex items-start justify-between gap-4 px-6 py-4 border-b border-[var(--hairline)]">
              <div>
                <h2 className="text-[16px] font-medium text-[var(--text-primary)]">{title}</h2>
                {description && (
                  <p className="text-[13px] text-[var(--text-secondary)] mt-0.5">{description}</p>
                )}
              </div>
              <button
                onClick={onClose}
                className="w-8 h-8 rounded-[8px] flex items-center justify-center text-[var(--text-muted)] hover:bg-[var(--bg-raised)] hover:text-[var(--text-primary)] transition-colors cursor-pointer"
                aria-label="Close"
              >
                <X size={16} strokeWidth={1.5} />
              </button>
            </div>
            <div className="p-6 max-h-[75vh] overflow-y-auto">{children}</div>
            {footer && (
              <div className="flex items-center justify-end gap-2 px-6 py-3.5 border-t border-[var(--hairline)] bg-[var(--bg-canvas)]">
                {footer}
              </div>
            )}
          </motion.div>
        </div>
      )}
    </AnimatePresence>
  )
}

export function Drawer({
  open,
  onClose,
  title,
  children,
  footer,
}: {
  open: boolean
  onClose: () => void
  title: string
  children: ReactNode
  footer?: ReactNode
}) {
  return (
    <AnimatePresence>
      {open && (
        <div className="fixed inset-0 z-50 flex justify-end">
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: DURATION.fast }}
            className="absolute inset-0 bg-black/45"
            onClick={onClose}
          />
          <motion.aside
            initial={{ x: '100%' }}
            animate={{ x: 0, transition: { duration: DURATION.panel, ease: EASE_DRAWER } }}
            exit={{ x: '100%', transition: { duration: DURATION.panelExit, ease: EASE_DRAWER } }}
            role="dialog"
            aria-modal="true"
            aria-label={title}
            className="relative z-10 w-full max-w-md h-full bg-[var(--bg-surface)] border-l border-[var(--hairline-strong)] shadow-[var(--shadow-lg)] flex flex-col"
          >
            <div className="flex items-center justify-between px-6 h-14 border-b border-[var(--hairline)] flex-shrink-0">
              <h2 className="text-[15px] font-medium text-[var(--text-primary)]">{title}</h2>
              <button
                onClick={onClose}
                className="w-8 h-8 rounded-[8px] flex items-center justify-center text-[var(--text-muted)] hover:bg-[var(--bg-raised)] hover:text-[var(--text-primary)] transition-colors cursor-pointer"
                aria-label="Close"
              >
                <X size={16} strokeWidth={1.5} />
              </button>
            </div>
            <div className="flex-1 overflow-y-auto p-6">{children}</div>
            {footer && (
              <div className="flex items-center justify-end gap-2 px-6 py-3.5 border-t border-[var(--hairline)] bg-[var(--bg-canvas)] flex-shrink-0">
                {footer}
              </div>
            )}
          </motion.aside>
        </div>
      )}
    </AnimatePresence>
  )
}

// ─── Pagination ──────────────────────────────────────────────────────────────

export function Pagination({
  page,
  totalPages,
  totalElements,
  onPageChange,
}: {
  page: number
  totalPages: number
  totalElements: number
  onPageChange: (next: number) => void
}) {
  if (totalPages <= 1) return null
  return (
    <div className="flex items-center justify-between gap-4 px-4 py-3 border-t border-[var(--hairline)] text-[12px] text-[var(--text-muted)]">
      <span className="font-mono-tabular">
        Page {page + 1} of {totalPages} · {totalElements} total
      </span>
      <div className="flex items-center gap-1.5">
        <Button
          variant="secondary"
          size="sm"
          disabled={page <= 0}
          onClick={() => onPageChange(page - 1)}
          aria-label="Previous page"
        >
          <ChevronLeft size={14} strokeWidth={1.5} />
        </Button>
        <Button
          variant="secondary"
          size="sm"
          disabled={page + 1 >= totalPages}
          onClick={() => onPageChange(page + 1)}
          aria-label="Next page"
        >
          <ChevronRight size={14} strokeWidth={1.5} />
        </Button>
      </div>
    </div>
  )
}
