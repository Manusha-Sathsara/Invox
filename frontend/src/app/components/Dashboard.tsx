import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { ArrowRight, Plus, Users, Package, FileText } from 'lucide-react'
import {
  Area,
  AreaChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { useApp } from '../context/AppContext'
import { invoiceApi } from '../services/invoxApi'
import {
  formatDate,
  formatMoney,
  formatMoneyCompact,
  formatPercentDelta,
} from '../lib/format'
import type { AnalyticsRange, AnalyticsSummary, Invoice } from '../types'
import {
  Button,
  KpiCard,
  StatusDot,
  formatStatusLabel,
  statusTone,
} from './UiPrimitives'
import { SPRING_INDICATOR, fadeRise, staggerList } from '../lib/motion'

const RANGES: Array<{ id: AnalyticsRange; label: string }> = [
  { id: '30d', label: '30D' },
  { id: '6m', label: '6M' },
  { id: '12m', label: '12M' },
]

export function Dashboard() {
  const { currentWorkspace, isDark, can } = useApp()
  const navigate = useNavigate()
  const [range, setRange] = useState<AnalyticsRange>('6m')
  const [summary, setSummary] = useState<AnalyticsSummary | null>(null)
  const [recent, setRecent] = useState<Invoice[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!currentWorkspace) return
    let active = true
    setLoading(true)
    setError(null)
    Promise.all([
      invoiceApi.analytics(range),
      invoiceApi.list({ page: 0, size: 6 }),
    ])
      .then(([analyticsRes, listRes]) => {
        if (!active) return
        setSummary(analyticsRes)
        setRecent(listRes?.content || [])
      })
      .catch((err: any) => {
        if (active) setError(err?.message || 'Could not load dashboard metrics.')
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [currentWorkspace?.id, range])

  if (!currentWorkspace) return null
  const currency = summary?.currency || currentWorkspace.currency || 'USD'
  const base = `/${currentWorkspace.slug}`

  const aging = summary?.agingBuckets || {
    current: 0,
    days1To30: 0,
    days31To60: 0,
    days60Plus: 0,
  }
  const agingRows = [
    { label: 'Current', value: aging.current },
    { label: '1–30 days', value: aging.days1To30 },
    { label: '31–60 days', value: aging.days31To60 },
    { label: '60+ days', value: aging.days60Plus },
  ]
  const agingMax = Math.max(1, ...agingRows.map((r) => Number(r.value || 0)))

  const isEmpty = !loading && !error && (summary?.invoiceCount ?? 0) === 0 && recent.length === 0

  return (
    <motion.div
      variants={staggerList}
      initial="hidden"
      animate="visible"
      className="space-y-6"
    >
      {/* Header row */}
      <motion.div
        variants={fadeRise}
        className="flex flex-col sm:flex-row sm:items-end justify-between gap-3"
      >
        <div>
          <h2 className="text-[24px] leading-tight font-medium tracking-[-0.025em] text-[var(--text-primary)]">
            {currentWorkspace.name}
          </h2>
          <p className="text-[13px] text-[var(--text-secondary)] mt-0.5">
            {new Intl.DateTimeFormat('en-US', { month: 'long', year: 'numeric' }).format(new Date())}
          </p>
        </div>
        <div className="flex items-center gap-3">
          {error && <p className="text-[12px] text-[var(--negative)]">{error}</p>}
          {can('invoices:write') && (
            <Button
              variant="accent"
              size="md"
              onClick={() => navigate(`${base}/invoices/new`)}
              className="shadow-[0_8px_24px_rgba(255,107,0,0.22)]"
            >
              <Plus size={14} strokeWidth={1.75} />
              New invoice
            </Button>
          )}
        </div>
      </motion.div>

      {/* First-run checklist when workspace has no invoices yet */}
      {isEmpty && (
        <motion.div
          variants={fadeRise}
          className="invox-card-rim rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)]/94 backdrop-blur-sm p-6"
        >
          <div className="flex items-center justify-between gap-3 mb-4">
            <div>
              <p className="text-[15px] font-medium text-[var(--text-primary)]">
                Start invoicing in three steps
              </p>
              <p className="text-[12px] text-[var(--text-muted)] mt-0.5">
                Add a client and service once, then issue branded invoices in seconds
              </p>
            </div>
            <span className="font-mono-tabular text-[11px] px-2.5 py-1 rounded-full bg-[var(--accent-soft)] text-[var(--accent)]">
              Quick setup
            </span>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            {[
              { step: '01', label: 'Add customer', path: `${base}/customers`, icon: Users },
              { step: '02', label: 'Add product', path: `${base}/products`, icon: Package },
              { step: '03', label: 'Create invoice', path: `${base}/invoices/new`, icon: FileText },
            ].map((step) => {
              const Icon = step.icon
              return (
                <button
                  key={step.path}
                  onClick={() => navigate(step.path)}
                  className="invox-press flex items-center justify-between h-12 px-4 rounded-[10px] border border-[var(--hairline)] bg-[var(--bg-canvas)]/85 hover:bg-[var(--bg-raised)] hover:border-[var(--hairline-strong)] transition-colors cursor-pointer text-[13px] text-[var(--text-primary)]"
                >
                  <span className="inline-flex items-center gap-2.5">
                    <span className="font-mono-tabular text-[11px] text-[var(--accent)]">{step.step}</span>
                    <Icon size={15} strokeWidth={1.5} className="text-[var(--text-secondary)]" />
                    <span className="font-medium">{step.label}</span>
                  </span>
                  <ArrowRight size={14} strokeWidth={1.5} className="text-[var(--text-muted)]" />
                </button>
              )
            })}
          </div>
        </motion.div>
      )}

      {/* 4 Compact Tabular KPI Cards (unslop §7: numbers only) */}
      <motion.div
        variants={fadeRise}
        className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4"
      >
        <KpiCard
          label="Collected"
          value={Number(summary?.collectedTotal ?? 0)}
          format={(n) => formatMoneyCompact(n, currency)}
          delta={formatPercentDelta(
            Number(summary?.collectedTotal ?? 0),
            Number(summary?.collectedPrevPeriod ?? 0)
          )}
          deltaTone={
            Number(summary?.collectedTotal ?? 0) >= Number(summary?.collectedPrevPeriod ?? 0)
              ? 'green'
              : 'red'
          }
        />
        <KpiCard
          label="Outstanding"
          value={Number(summary?.outstandingTotal ?? 0)}
          format={(n) => formatMoneyCompact(n, currency)}
          delta={`${summary?.invoiceCount ?? 0} issued in range`}
        />
        <KpiCard
          label="Overdue"
          value={Number(summary?.overdueTotal ?? 0)}
          format={(n) => formatMoneyCompact(n, currency)}
          delta={`${summary?.overdueCount ?? 0} overdue invoices`}
          deltaTone={(summary?.overdueCount ?? 0) > 0 ? 'red' : 'neutral'}
        />
        <KpiCard
          label="Paid rate"
          value={Number(summary?.paidRate ?? 0)}
          format={(n) => `${n.toFixed(0)}%`}
          delta={`Currency fixed: ${currency}`}
        />
      </motion.div>

      {/* Main Chart (8 cols — Comp C) + Single Rich Obsidian/Amber Card Moment (4 cols) */}
      <motion.div variants={fadeRise} className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <div className="lg:col-span-8 invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm p-5 sm:p-6">
          <div className="flex flex-wrap items-center justify-between gap-3 mb-5">
            <div>
              <h3 className="text-[15px] font-medium text-[var(--text-primary)]">
                Collection trend
              </h3>
              <p className="text-[12px] text-[var(--text-muted)] mt-0.5">
                Issued vs collected ({currency})
              </p>
            </div>
            <div className="inline-flex items-center p-0.5 rounded-[8px] border border-[var(--hairline)] bg-[var(--bg-canvas)]">
              {RANGES.map((item) => {
                const active = range === item.id
                return (
                  <button
                    key={item.id}
                    onClick={() => setRange(item.id)}
                    className={`relative h-7 px-2.5 rounded-[6px] font-mono-tabular text-[12px] cursor-pointer transition-colors ${
                      active
                        ? 'text-[var(--text-primary)] font-medium'
                        : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                    }`}
                  >
                    {active && (
                      <motion.span
                        layoutId="dashboard-range-pill"
                        transition={SPRING_INDICATOR}
                        className="absolute inset-0 rounded-[6px] bg-[var(--bg-surface)] border border-[var(--hairline-strong)]"
                      />
                    )}
                    <span className="relative z-10">{item.label}</span>
                  </button>
                )
              })}
            </div>
          </div>

          <div className="relative h-[290px] w-full">
            {(summary?.series || []).length === 0 ||
            (summary?.series || []).every((p) => Number(p.issued) === 0 && Number(p.collected) === 0) ? (
              <div className="h-full flex flex-col items-center justify-center text-center px-4 rounded-[10px] border border-dashed border-[var(--hairline-strong)] bg-[var(--bg-canvas)]/55">
                <p className="text-[14px] font-medium text-[var(--text-primary)]">
                  No billing activity in this period yet
                </p>
                <p className="mt-1 text-[12px] text-[var(--text-muted)] max-w-xs">
                  Create and issue your first invoice to see monthly issued and collected trends live.
                </p>
              </div>
            ) : (
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart
                  data={summary?.series || []}
                  margin={{ top: 8, right: 8, left: 0, bottom: 0 }}
                >
                  <defs>
                    <linearGradient id="dashAmberFill" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="0%" stopColor={isDark ? '#FF7300' : '#C84E06'} stopOpacity={0.28} />
                      <stop offset="100%" stopColor={isDark ? '#FF7300' : '#C84E06'} stopOpacity={0.01} />
                    </linearGradient>
                  </defs>
                  <CartesianGrid
                    vertical={false}
                    stroke={isDark ? 'rgba(255,255,255,0.06)' : 'rgba(18,18,16,0.06)'}
                  />
                  <XAxis
                    dataKey="label"
                    axisLine={false}
                    tickLine={false}
                    tick={{ fill: isDark ? '#827E78' : '#767168', fontSize: 12 }}
                  />
                  <YAxis
                    axisLine={false}
                    tickLine={false}
                    width={56}
                    tick={{ fill: isDark ? '#827E78' : '#767168', fontSize: 11 }}
                    tickFormatter={(v) => (v >= 1000 ? `${Math.round(v / 1000)}k` : String(v))}
                  />
                  <Tooltip
                    contentStyle={{
                      background: isDark ? '#1A1A1D' : '#FFFFFF',
                      border: isDark ? '1px solid rgba(255,255,255,0.12)' : '1px solid rgba(18,18,16,0.1)',
                      borderRadius: '8px',
                      fontSize: '12px',
                      color: isDark ? '#F4F3EF' : '#141413',
                    }}
                    formatter={(value: any, name: any) => [
                      formatMoney(Number(value), currency),
                      name === 'collected' ? 'Collected' : 'Issued',
                    ]}
                  />
                  <Area
                    type="monotone"
                    dataKey="issued"
                    stroke={isDark ? 'rgba(244,243,239,0.28)' : 'rgba(20,20,19,0.24)'}
                    strokeWidth={1.5}
                    strokeDasharray="4 4"
                    fill="none"
                  />
                  <Area
                    type="monotone"
                    dataKey="collected"
                    stroke={isDark ? '#FF6B00' : '#C84E06'}
                    strokeWidth={2.2}
                    activeDot={{
                      r: 5,
                      fill: isDark ? '#F5F4F0' : '#FFFFFF',
                      stroke: isDark ? '#FF6B00' : '#C84E06',
                      strokeWidth: 3,
                    }}
                    fill="url(#dashAmberFill)"
                  />
                </AreaChart>
              </ResponsiveContainer>
            )}
          </div>
        </div>

        {/* Single rich moment card — obsidian glow in dark mode, warm copper-ivory highlight in light mode */}
        <div className="lg:col-span-4 invox-moment-card invox-card-rim rounded-[14px] p-6 flex flex-col justify-between gap-6 transition-colors duration-300">
          <div className="flex items-center justify-between">
            <span className={`text-[13px] ${isDark ? 'text-[#E6E2DC]/80' : 'text-[#59554E]'}`}>
              Open receivables
            </span>
            <span
              className={`font-mono-tabular text-[11px] px-2 py-0.5 rounded-[5px] ${
                isDark
                  ? 'bg-white/10 text-[#FFB06B]'
                  : 'bg-[#C84E06]/10 text-[#C84E06] font-medium'
              }`}
            >
              {currency}
            </span>
          </div>

          <div>
            <p className="text-[36px] leading-none font-medium tracking-[-0.03em] tabular-nums">
              {formatMoney(summary?.outstandingTotal ?? 0, currency)}
            </p>
            <p className={`text-[12px] mt-2.5 ${isDark ? 'text-[#E6E2DC]/70' : 'text-[#59554E]'}`}>
              {formatMoney(summary?.overdueTotal ?? 0, currency)} overdue across{' '}
              <span className="font-mono-tabular">{summary?.overdueCount ?? 0}</span> invoices
            </p>
          </div>

          <div
            className={`space-y-2.5 pt-4 border-t ${
              isDark ? 'border-white/10' : 'border-[#141413]/10'
            }`}
          >
            <div className="flex items-center justify-between text-[12px]">
              <span className={isDark ? 'text-[#E6E2DC]/70' : 'text-[#59554E]'}>
                Collection progress
              </span>
              <span
                className={`font-mono-tabular font-medium ${
                  isDark ? 'text-[#FFB06B]' : 'text-[#C84E06]'
                }`}
              >
                {Math.round(summary?.paidRate ?? 0)}%
              </span>
            </div>
            <div
              className={`h-1.5 rounded-full overflow-hidden ${
                isDark ? 'bg-white/10' : 'bg-[#141413]/10'
              }`}
            >
              <div
                className={`h-full w-full origin-left rounded-full transition-transform duration-[420ms] ease-[var(--ease-out)] ${
                  isDark ? 'bg-[#FF7300]' : 'bg-[#C84E06]'
                }`}
                style={{
                  transform: `scaleX(${Math.min(1, Math.max(0, (summary?.paidRate ?? 0) / 100))})`,
                }}
              />
            </div>
            <div className="flex items-center gap-2 pt-2">
              {can('invoices:write') && (
                <button
                  onClick={() => navigate(`${base}/invoices/new`)}
                  className={`invox-press flex-1 h-9 rounded-[8px] text-[13px] font-medium inline-flex items-center justify-center gap-1.5 transition-colors cursor-pointer ${
                    isDark
                      ? 'bg-[#FF7300] hover:bg-[#FF8624] text-[#141413]'
                      : 'bg-[#C84E06] hover:bg-[#AE4304] text-white shadow-[0_6px_16px_rgba(200,78,6,0.22)]'
                  }`}
                >
                  <Plus size={14} strokeWidth={1.75} />
                  New invoice
                </button>
              )}
              <button
                onClick={() => navigate(`${base}/invoices`)}
                className={`invox-press h-9 px-3.5 rounded-[8px] text-[13px] font-medium transition-colors cursor-pointer ${
                  isDark
                    ? 'bg-white/10 hover:bg-white/15 text-[#F4F3EF]'
                    : 'bg-[#141413]/[0.06] hover:bg-[#141413]/[0.11] text-[#141413]'
                }`}
              >
                View all
              </button>
            </div>
          </div>
        </div>
      </motion.div>

      {/* Aging Breakdown (Comp C horizontal bars) + Top Customers */}
      <motion.div variants={fadeRise} className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <div className="lg:col-span-5 invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm p-5 space-y-4">
          <h3 className="text-[15px] font-medium text-[var(--text-primary)]">Aging breakdown</h3>
          <div className="space-y-3.5">
            {agingRows.map((row) => (
                <div key={row.label} className="space-y-1.5">
                  <div className="flex items-center justify-between text-[13px]">
                    <span className="text-[var(--text-secondary)]">{row.label}</span>
                    <span className="font-mono-tabular text-[var(--text-primary)]">
                      {formatMoney(row.value, currency)}
                    </span>
                  </div>
                  <div className="h-1.5 rounded-full bg-[var(--bg-raised)] overflow-hidden">
                    <div
                      className="h-full w-full origin-left rounded-full bg-[var(--accent)] transition-transform duration-[420ms] ease-[var(--ease-out)]"
                      style={{
                        transform: `scaleX(${row.value > 0 ? Math.max(0.04, Math.min(1, Number(row.value) / agingMax)) : 0})`,
                      }}
                    />
                  </div>
                </div>
            ))}
          </div>
        </div>

        <div className="lg:col-span-7 invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden">
          <div className="px-5 py-4 border-b border-[var(--hairline)] flex items-center justify-between">
            <h3 className="text-[15px] font-medium text-[var(--text-primary)]">Top customers</h3>
            <button
              onClick={() => navigate(`${base}/customers`)}
              className="text-[12px] text-[var(--text-secondary)] hover:text-[var(--text-primary)] cursor-pointer"
            >
              Manage
            </button>
          </div>
          {(summary?.topCustomers || []).length === 0 ? (
            <p className="px-5 py-8 text-[13px] text-[var(--text-muted)] text-center">
              No issued invoices in this period yet.
            </p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-[13px]">
                <thead>
                  <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                    <th className="px-5 py-2.5 font-medium">Customer</th>
                    <th className="px-5 py-2.5 font-medium text-right">Invoiced</th>
                    <th className="px-5 py-2.5 font-medium text-right">Outstanding</th>
                  </tr>
                </thead>
                <tbody>
                  {(summary?.topCustomers || []).map((c) => (
                    <tr
                      key={c.customerId}
                      className="border-b last:border-b-0 border-[var(--hairline)] hover:bg-[var(--bg-raised)]/45 transition-colors"
                    >
                      <td className="px-5 py-3 text-[var(--text-primary)] font-medium">
                        {c.customerName}
                      </td>
                      <td className="px-5 py-3 text-right font-mono-tabular text-[var(--text-primary)]">
                        {formatMoney(c.totalInvoiced, currency)}
                      </td>
                      <td className="px-5 py-3 text-right font-mono-tabular text-[var(--text-secondary)]">
                        {formatMoney(c.outstanding, currency)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </motion.div>

      {/* Recent Invoices */}
      <motion.div
        variants={fadeRise}
        className="invox-card-rim rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)]/94 backdrop-blur-sm overflow-hidden"
      >
        <div className="px-5 py-4 border-b border-[var(--hairline)] flex items-center justify-between">
          <h3 className="text-[15px] font-medium text-[var(--text-primary)]">Recent invoices</h3>
          <button
            onClick={() => navigate(`${base}/invoices`)}
            className="text-[12px] text-[var(--text-secondary)] hover:text-[var(--text-primary)] cursor-pointer"
          >
            View all
          </button>
        </div>
        {recent.length === 0 ? (
          <p className="px-5 py-8 text-[13px] text-[var(--text-muted)] text-center">
            {loading ? 'Loading invoices…' : 'No invoices created yet.'}
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-[13px]">
              <thead>
                <tr className="text-left text-[12px] text-[var(--text-muted)] border-b border-[var(--hairline)]">
                  <th className="px-5 py-2.5 font-medium">Invoice</th>
                  <th className="px-5 py-2.5 font-medium">Customer</th>
                  <th className="px-5 py-2.5 font-medium">Due</th>
                  <th className="px-5 py-2.5 font-medium">Status</th>
                  <th className="px-5 py-2.5 font-medium text-right">Amount</th>
                </tr>
              </thead>
              <tbody>
                {recent.map((inv) => (
                  <tr
                    key={inv.id}
                    onClick={() => navigate(`${base}/invoices/${inv.id}`)}
                    className="border-b last:border-b-0 border-[var(--hairline)] hover:bg-[var(--bg-raised)]/45 transition-colors cursor-pointer"
                  >
                    <td className="px-5 py-3 font-mono-tabular text-[var(--text-primary)]">
                      {inv.invoiceNumber || 'Draft'}
                    </td>
                    <td className="px-5 py-3 text-[var(--text-primary)]">{inv.customerName}</td>
                    <td className="px-5 py-3 font-mono-tabular text-[var(--text-muted)]">
                      {formatDate(inv.dueDate)}
                    </td>
                    <td className="px-5 py-3">
                      <StatusDot
                        tone={statusTone(inv.status)}
                        label={formatStatusLabel(inv.status)}
                      />
                    </td>
                    <td className="px-5 py-3 text-right font-mono-tabular text-[var(--text-primary)]">
                      {formatMoney(inv.totalAmount, inv.currency)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </motion.div>
    </motion.div>
  )
}
