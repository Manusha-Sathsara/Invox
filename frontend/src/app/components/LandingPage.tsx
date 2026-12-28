import { useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import {
  ArrowRight,
  Lock,
  Layers,
  FileCheck2,
  Moon,
  Sun,
  ArrowUpRight,
} from 'lucide-react'
import {
  Area,
  AreaChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
} from 'recharts'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button, StatusDot } from './UiPrimitives'
import { DURATION, EASE_OUT_EXPO, fadeRise, staggerList } from '../lib/motion'

const PREVIEW_SERIES = [
  { month: 'Jul', collected: 18400 },
  { month: 'Aug', collected: 22100 },
  { month: 'Sep', collected: 20800 },
  { month: 'Oct', collected: 27400 },
  { month: 'Nov', collected: 31200 },
  { month: 'Dec', collected: 34900 },
]

const PREVIEW_INVOICES = [
  { number: 'INV-2026-0041', client: 'Northwind Systems', amount: '$12,400', status: 'PAID' as const },
  { number: 'INV-2026-0042', client: 'Ceylon Logistics', amount: '$6,850', status: 'SENT' as const },
  { number: 'INV-2026-0043', client: 'Kestrel Labs', amount: '$4,200', status: 'OVERDUE' as const },
]

export function LandingPage() {
  const { startSignIn, isAuthenticated, currentWorkspace } = useApp()
  const navigate = useNavigate()
  const [previewDark, setPreviewDark] = useState(true)

  const handlePrimaryCta = () => {
    if (isAuthenticated) {
      navigate(currentWorkspace ? `/${currentWorkspace.slug}/dashboard` : '/register')
      return
    }
    startSignIn()
  }

  return (
    <div className="theme-light min-h-screen bg-[#FAF8F4] text-[#141413] selection:bg-[#FF7300]/20">
      {/* Quiet Editorial Navigation (Ref 1) */}
      <header className="sticky top-0 z-30 h-16 bg-[#FAF8F4]/88 backdrop-blur-md border-b border-black/[0.06]">
        <div className="max-w-[1280px] mx-auto h-full px-6 flex items-center justify-between gap-6">
          <a href="#top" className="text-[#141413] flex items-center">
            <InvoxLogo />
          </a>

          <nav className="hidden md:flex items-center gap-7 text-[14px] text-[#59554E]">
            <a href="#preview" className="hover:text-[#141413] transition-colors">
              Product
            </a>
            <a href="#architecture" className="hover:text-[#141413] transition-colors">
              Architecture
            </a>
            <a href="#security" className="hover:text-[#141413] transition-colors">
              Security
            </a>
          </nav>

          <div className="flex items-center gap-4">
            <button
              onClick={handlePrimaryCta}
              className="hidden sm:inline text-[14px] text-[#59554E] hover:text-[#141413] transition-colors cursor-pointer"
            >
              {isAuthenticated ? 'Open app' : 'Sign in'}
            </button>
            <Button
              variant="accent"
              size="md"
              onClick={handlePrimaryCta}
              className="rounded-full px-5"
            >
              Get started
              <ArrowRight size={14} strokeWidth={1.75} />
            </Button>
          </div>
        </div>
      </header>

      {/* Scene Hero — Warm Ivory Sweep + Sculptural Obsidian/Amber Visual (Ref 1) */}
      <section id="top" className="relative overflow-hidden border-b border-black/[0.06]">
        {/* Full-bleed studio render on right half; calm ivory left for headline */}
        <div className="pointer-events-none absolute inset-0 hidden lg:block">
          <img
            src="/hero-visual.jpg"
            alt="Sculptural matte obsidian ledger slabs interlaced with a translucent burnt-amber glass ribbon"
            className="w-full h-full object-cover object-right select-none"
            style={{
              WebkitMaskImage:
                'linear-gradient(90deg, transparent 0%, transparent 32%, rgba(0,0,0,0.45) 48%, black 66%, black 100%)',
              maskImage:
                'linear-gradient(90deg, transparent 0%, transparent 32%, rgba(0,0,0,0.45) 48%, black 66%, black 100%)',
            }}
            loading="eager"
          />
          <div
            className="absolute inset-x-0 bottom-0 h-32"
            style={{
              background:
                'linear-gradient(180deg, rgba(250,248,244,0) 0%, rgba(250,248,244,0.65) 60%, #FAF8F4 100%)',
            }}
          />
        </div>

        <div className="relative z-10 max-w-[1280px] mx-auto px-6 pt-16 pb-16 lg:pt-24 lg:pb-24 min-h-[600px] lg:min-h-[680px] flex flex-col justify-center">
          <motion.div
            variants={staggerList}
            initial="hidden"
            animate="visible"
            className="max-w-[540px]"
          >
            <motion.div
              variants={fadeRise}
              className="inline-flex items-center gap-2 text-[12px] font-mono-tabular text-[#59554E] mb-6"
            >
              <span className="w-1.5 h-1.5 rounded-full bg-[#C84E06]" />
              Built on Asgardeo OIDC &amp; WSO2 APIM 4.7
            </motion.div>

            <motion.h1
              variants={fadeRise}
              className="text-[40px] sm:text-[56px] lg:text-[64px] leading-[1.03] tracking-[-0.03em] font-medium text-[#141413]"
            >
              Invoicing built for{' '}
              <span className="text-[#C84E06]">multi-tenant</span> teams
            </motion.h1>

            <motion.p
              variants={fadeRise}
              className="mt-5 text-[17px] leading-[1.55] text-[#59554E] max-w-[440px]"
            >
              Role-scoped workspaces, verified gateway assertions, atomic invoice numbering, and queued PDF rendering in one calm ledger.
            </motion.p>

            <motion.div variants={fadeRise} className="mt-8 flex flex-wrap items-center gap-4">
              <Button
                variant="accent"
                size="lg"
                onClick={handlePrimaryCta}
                className="rounded-full px-6"
              >
                {isAuthenticated ? 'Enter workspace' : 'Start with Asgardeo'}
                <ArrowRight size={15} strokeWidth={1.75} />
              </Button>
              <a
                href="#preview"
                className="inline-flex items-center gap-1.5 text-[14px] font-medium text-[#141413] hover:text-[#C84E06] transition-colors"
              >
                View workspace preview
                <ArrowUpRight size={15} strokeWidth={1.5} />
              </a>
            </motion.div>

            {/* Grounded architectural facts — zero fabricated customer metrics */}
            <motion.dl
              variants={fadeRise}
              className="mt-12 pt-8 border-t border-black/[0.08] grid grid-cols-2 sm:flex sm:flex-nowrap sm:items-start sm:gap-9 gap-6"
            >
              {[
                { value: '6', label: 'Spring services' },
                { value: '18', label: 'RBAC permissions' },
                { value: 'RS256', label: 'Dual-token auth' },
                { value: 'SKIP LOCKED', label: 'PDF job queue' },
              ].map((stat) => (
                <div key={stat.label} className="shrink-0">
                  <dt className="font-mono-tabular text-[17px] font-medium text-[#141413] leading-tight whitespace-nowrap">
                    {stat.value}
                  </dt>
                  <dd className="text-[12px] text-[#767168] mt-1 whitespace-nowrap">{stat.label}</dd>
                </div>
              ))}
            </motion.dl>
          </motion.div>

          {/* Mobile hero sculpture */}
          <div className="lg:hidden mt-10 rounded-[16px] overflow-hidden border border-black/[0.08]">
            <img
              src="/hero-visual.jpg"
              alt="Obsidian ledger slabs interlaced with a translucent amber glass ribbon"
              className="w-full h-56 object-cover object-[78%_50%]"
            />
          </div>
        </div>
      </section>

      {/* Interactive Product Preview (Ref 2 & Ref 3 live light/dark switch) */}
      <section id="preview" className="max-w-[1280px] mx-auto px-6 py-20 lg:py-24">
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 mb-8">
          <div>
            <p className="font-mono-tabular text-[12px] text-[#767168]">Workspace preview</p>
            <h2 className="text-[28px] sm:text-[34px] leading-[1.15] tracking-[-0.02em] font-medium text-[#141413] mt-1">
              Quiet surfaces, sharp figures
            </h2>
          </div>

          <div className="inline-flex items-center p-1 rounded-[10px] border border-black/[0.08] bg-[#F2EFE9] self-start">
            {[
              { dark: false, label: 'Ivory', icon: Sun },
              { dark: true, label: 'Obsidian', icon: Moon },
            ].map((mode) => {
              const Icon = mode.icon
              const active = previewDark === mode.dark
              return (
                <button
                  key={mode.label}
                  onClick={() => setPreviewDark(mode.dark)}
                  className={`relative h-8 px-3.5 rounded-[7px] text-[13px] font-medium inline-flex items-center gap-1.5 cursor-pointer transition-colors ${
                    active ? 'text-[#141413]' : 'text-[#767168] hover:text-[#141413]'
                  }`}
                >
                  {active && (
                    <motion.span
                      layoutId="landing-preview-theme"
                      transition={{ duration: DURATION.menu, ease: EASE_OUT_EXPO }}
                      className="absolute inset-0 rounded-[7px] bg-white shadow-[0_1px_2px_rgba(0,0,0,0.06)]"
                    />
                  )}
                  <Icon size={14} strokeWidth={1.5} className="relative z-10" />
                  <span className="relative z-10">{mode.label}</span>
                </button>
              )
            })}
          </div>
        </div>

        <motion.div
          initial={{ opacity: 0, y: 18 }}
          whileInView={{ opacity: 1, y: 0 }}
          viewport={{ once: true, amount: 0.2 }}
          transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
          className={previewDark ? 'dark' : 'theme-light'}
        >
          <div className="rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-canvas)] text-[var(--text-primary)] p-5 sm:p-7 shadow-[0_24px_64px_rgba(20,20,19,0.12)] transition-colors duration-200">
            <div className="flex items-center justify-between gap-4 pb-5 border-b border-[var(--hairline)]">
              <div className="flex items-center gap-3">
                <InvoxLogo />
                <span className="hidden sm:inline font-mono-tabular text-[12px] text-[var(--text-muted)]">
                  / acme-studio / overview
                </span>
              </div>
              <StatusDot tone="green" label="Sample preview data" />
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 mt-5">
              {/* Primary amber trend chart (Ref 3) */}
              <div className="lg:col-span-8 rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] p-5">
                <div className="flex items-baseline justify-between gap-4 mb-4">
                  <div>
                    <p className="text-[12px] text-[var(--text-muted)]">Collected revenue</p>
                    <p className="text-[28px] font-medium tracking-[-0.02em] tabular-nums mt-0.5">
                      $154,700
                    </p>
                  </div>
                  <span className="text-[12px] font-mono-tabular text-[var(--positive)]">
                    +11.9% vs prior
                  </span>
                </div>
                <div className="h-[210px] w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <AreaChart data={PREVIEW_SERIES} margin={{ top: 8, right: 8, left: 8, bottom: 0 }}>
                      <defs>
                        <linearGradient id="previewAmber" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="0%" stopColor="#FF7300" stopOpacity={0.28} />
                          <stop offset="100%" stopColor="#FF7300" stopOpacity={0.01} />
                        </linearGradient>
                      </defs>
                      <XAxis
                        dataKey="month"
                        axisLine={false}
                        tickLine={false}
                        tick={{ fill: previewDark ? '#827E78' : '#767168', fontSize: 12 }}
                      />
                      <Tooltip
                        contentStyle={{
                          background: previewDark ? '#1A1A1D' : '#FFFFFF',
                          border: previewDark ? '1px solid rgba(255,255,255,0.12)' : '1px solid rgba(0,0,0,0.08)',
                          borderRadius: '8px',
                          fontSize: '12px',
                          color: previewDark ? '#F4F3EF' : '#141413',
                        }}
                        formatter={(val: any) => [`$${Number(val).toLocaleString()}`, 'Collected']}
                      />
                      <Area
                        type="monotone"
                        dataKey="collected"
                        stroke="#FF7300"
                        strokeWidth={2}
                        fill="url(#previewAmber)"
                      />
                    </AreaChart>
                  </ResponsiveContainer>
                </div>
              </div>

              {/* Single signature moment card (Ref 2) */}
              <div className="lg:col-span-4 invox-moment-card rounded-[14px] p-5 flex flex-col justify-between gap-6">
                <div className="flex items-center justify-between">
                  <span className="text-[12px] text-[#E6E2DC]/80">Receivables</span>
                  <span className="font-mono-tabular text-[11px] text-[#FFB06B]">USD</span>
                </div>
                <div>
                  <p className="text-[32px] leading-none font-medium tracking-[-0.02em] tabular-nums">
                    $11,050
                  </p>
                  <p className="text-[12px] text-[#E6E2DC]/70 mt-2">
                    $6,850 awaiting · $4,200 overdue
                  </p>
                </div>
                <div className="pt-4 border-t border-white/10 space-y-2.5">
                  {PREVIEW_INVOICES.map((inv) => (
                    <div key={inv.number} className="flex items-center justify-between text-[12px]">
                      <span className="font-mono-tabular text-[#E6E2DC]/90">{inv.number}</span>
                      <span className="tabular-nums font-medium">{inv.amount}</span>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          </div>
        </motion.div>
      </section>

      {/* Architecture & Security Trio — tight, zero fluff */}
      <section id="architecture" className="border-t border-black/[0.06] bg-white">
        <div id="security" className="max-w-[1280px] mx-auto px-6 py-20 grid grid-cols-1 md:grid-cols-3 gap-10">
          {[
            {
              icon: Lock,
              title: 'Dual-token zero-trust',
              body: 'WSO2 APIM verifies Asgardeo JWTs and signs X-JWT-Assertion. Tenant-service mints 10-minute RS256 workspace tokens verified offline by every service.',
            },
            {
              icon: Layers,
              title: 'Isolated by schema and row',
              body: 'Six dedicated PostgreSQL schemas run Flyway migrations with Hibernate 6 @TenantId discriminators and fail-closed nil-UUID checks.',
            },
            {
              icon: FileCheck2,
              title: 'Built for concurrency',
              body: 'Gap-free atomic invoice sequences, @Version locking, idempotent payments, and a PostgreSQL SKIP LOCKED queue with DLQ recovery for PDF rendering.',
            },
          ].map((item) => {
            const Icon = item.icon
            return (
              <div key={item.title} className="space-y-3">
                <div className="w-9 h-9 rounded-[8px] border border-black/[0.08] bg-[#FAF8F4] flex items-center justify-center text-[#C84E06]">
                  <Icon size={17} strokeWidth={1.5} />
                </div>
                <h3 className="text-[16px] font-medium text-[#141413]">{item.title}</h3>
                <p className="text-[14px] leading-[1.6] text-[#59554E]">{item.body}</p>
              </div>
            )
          })}
        </div>
      </section>

      <footer className="border-t border-black/[0.06] bg-[#FAF8F4]">
        <div className="max-w-[1280px] mx-auto px-6 py-8 flex flex-col sm:flex-row items-center justify-between gap-4 text-[13px] text-[#767168]">
          <InvoxLogo />
          <span className="font-mono-tabular text-[12px]">
            Asgardeo Free · WSO2 APIM 4.7 · Spring Boot 3.4 · React 18
          </span>
        </div>
      </footer>
    </div>
  )
}
