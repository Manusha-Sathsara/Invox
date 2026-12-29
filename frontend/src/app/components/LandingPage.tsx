import { useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import {
  Moon,
  Sun,
  LayoutDashboard,
  FileText,
  Users,
  Package,
  Settings,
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
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { HeroEclipseShader } from './motion/HeroEclipseShader'
import { EditorialIvoryBand } from './landing/EditorialIvoryBand'
import { GatewayCoreBand } from './landing/GatewayCoreBand'
import { BusinessBentoBand } from './landing/BusinessBentoBand'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'
import { gsap, ScrollTrigger, useGSAP } from '../lib/gsap'

const PREVIEW_SERIES = [
  { month: 'Jul', collected: 18400 },
  { month: 'Aug', collected: 22100 },
  { month: 'Sep', collected: 20800 },
  { month: 'Oct', collected: 27400 },
  { month: 'Nov', collected: 31200 },
  { month: 'Dec', collected: 34900 },
]

// Exact sum: $154,800
const PREVIEW_TOTAL = PREVIEW_SERIES.reduce((sum, p) => sum + p.collected, 0)

const PREVIEW_INVOICES = [
  { number: 'INV-2026-0041', client: 'Northwind Systems', amount: '$12,400' },
  { number: 'INV-2026-0042', client: 'Ceylon Logistics', amount: '$6,850' },
  { number: 'INV-2026-0043', client: 'Kestrel Labs', amount: '$4,200' },
]

const MINI_RAIL_ICONS = [LayoutDashboard, FileText, Users, Package, Settings]

export function LandingPage() {
  const { startSignIn, isAuthenticated, currentWorkspace } = useApp()
  const navigate = useNavigate()
  const rootRef = useRef<HTMLDivElement | null>(null)
  const heroDeckRef = useRef<HTMLDivElement | null>(null)
  const heroScrollRef = useRef(0)

  const [previewDark, setPreviewDark] = useState(true)

  useGSAP(
    () => {
      const mm = gsap.matchMedia()

      // Single crisp entrance for hero copy on first load
      mm.add('(prefers-reduced-motion: no-preference)', () => {
        gsap.from('.hero-stagger', {
          opacity: 0,
          y: 14,
          duration: 0.48,
          stagger: 0.06,
          ease: 'power3.out',
          clearProps: 'transform,opacity',
        })
      })

      // Desktop scroll choreography: eclipse swells & live dashboard rises/flattens
      mm.add('(min-width: 1024px) and (prefers-reduced-motion: no-preference)', () => {
        ScrollTrigger.create({
          id: 'invox-eclipse-scrub',
          trigger: '#top',
          start: 'top top',
          end: 'bottom top',
          scrub: 0.55,
          onUpdate: (self) => {
            heroScrollRef.current = self.progress
          },
        })

        if (heroDeckRef.current) {
          gsap.fromTo(
            heroDeckRef.current,
            { rotateX: 9, scale: 0.96, y: 18 },
            {
              rotateX: 0,
              scale: 1,
              y: -10,
              ease: 'none',
              scrollTrigger: {
                id: 'invox-hero-deck-rise',
                trigger: '#top',
                start: 'top top',
                end: 'bottom 45%',
                scrub: 0.55,
              },
            }
          )
        }
      })

      if (document.fonts?.ready) {
        document.fonts.ready.then(() => ScrollTrigger.refresh())
      }

      return () => mm.revert()
    },
    { scope: rootRef }
  )

  const handlePrimaryCta = () => {
    if (isAuthenticated) {
      navigate(currentWorkspace ? `/${currentWorkspace.slug}/dashboard` : '/register')
      return
    }
    navigate('/login')
  }

  return (
    <div
      ref={rootRef}
      className="dark min-h-screen bg-[#070709] text-[#F5F4F0] selection:bg-[#FF6B00]/30"
    >
      {/* Floating Translucent Pill Header (Comp A) */}
      <header className="sticky top-0 z-40 h-[72px] bg-[#070709]/72 backdrop-blur-xl border-b border-white/[0.06]">
        <div className="max-w-[1280px] mx-auto h-full px-6 flex items-center justify-between gap-4">
          <a href="#top" className="text-[#F5F4F0] flex items-center">
            <InvoxLogo />
          </a>

          <nav className="hidden md:flex items-center gap-1 px-2 py-1.5 rounded-full border border-white/[0.1] bg-[#111114]/85 backdrop-blur-md text-[13px] text-[#A19D96]">
            {[
              { href: '#preview', label: 'Preview' },
              { href: '#workflow', label: 'Workspaces' },
              { href: '#how-it-works', label: 'How it works' },
              { href: '#security', label: 'Security' },
            ].map((item) => (
              <a
                key={item.href}
                href={item.href}
                className="px-3.5 py-1 rounded-full hover:text-[#F5F4F0] hover:bg-white/[0.06] transition-colors"
              >
                {item.label}
              </a>
            ))}
          </nav>

          <div className="flex items-center gap-3.5 sm:gap-4">
            <button
              onClick={handlePrimaryCta}
              className="text-[13px] text-[#A19D96] hover:text-[#F5F4F0] transition-colors cursor-pointer"
            >
              {isAuthenticated ? 'Open app' : 'Sign in'}
            </button>
            <button
              onClick={handlePrimaryCta}
              className="invox-press h-9 px-4 rounded-full bg-[#F5F4F0] hover:bg-white text-[#09090B] text-[13px] font-medium transition-[background-color,transform] duration-150 cursor-pointer"
            >
              {isAuthenticated ? 'Dashboard' : 'Get started'}
            </button>
          </div>
        </div>
      </header>

      {/* Band 1 — Obsidian Hero & Breathing Volumetric Amber Eclipse Stage (Comp A) */}
      <section
        id="top"
        className="relative overflow-hidden bg-[#070709] pt-14 sm:pt-16 lg:pt-20 pb-16 lg:pb-24"
      >
        <AmbientBackdrop polarity="dark" intensity="expressive" />

        {/* Corner '+' framing ticks matching Comp A */}
        <span aria-hidden="true" className="hidden lg:block pointer-events-none absolute top-10 left-10 text-[15px] font-mono-tabular text-white/20">+</span>
        <span aria-hidden="true" className="hidden lg:block pointer-events-none absolute top-10 right-10 text-[15px] font-mono-tabular text-white/20">+</span>
        <span aria-hidden="true" className="hidden lg:block pointer-events-none absolute bottom-10 left-10 text-[15px] font-mono-tabular text-white/20">+</span>
        <span aria-hidden="true" className="hidden lg:block pointer-events-none absolute bottom-10 right-10 text-[15px] font-mono-tabular text-white/20">+</span>

        <div className="relative z-10 max-w-[1160px] mx-auto px-6">
          {/* Centered Editorial Hero Copy */}
          <div className="relative z-20 text-center max-w-[740px] mx-auto">
            <h1 className="hero-stagger text-[42px] sm:text-[58px] lg:text-[66px] leading-[1.03] tracking-[-0.035em] font-medium text-[#F5F4F0]">
              Invoicing built for
              <span className="block font-editorial-serif text-[50px] sm:text-[66px] lg:text-[76px] leading-[1.02] tracking-[-0.015em] text-[#A8A39B] mt-1">
                modern teams.
              </span>
            </h1>

            <p className="hero-stagger mt-5 text-[15px] sm:text-[17px] leading-[1.6] text-[#A19D96] max-w-[560px] mx-auto">
              Create branded invoices, track payments in real time, and manage every business workspace from one calm platform.
            </p>

            <div className="hero-stagger mt-7 flex flex-wrap items-center justify-center gap-3.5">
              <Button
                variant="accent"
                size="lg"
                onClick={() => (isAuthenticated ? handlePrimaryCta() : startSignIn())}
                className="rounded-full px-6 shadow-[0_12px_32px_rgba(255,107,0,0.3)]"
              >
                {isAuthenticated ? 'Enter workspace' : 'Get started'}
              </Button>
              <a
                href="#how-it-works"
                className="invox-press h-11 px-6 rounded-full border border-white/[0.14] bg-[#141418]/75 hover:bg-[#1D1D23] backdrop-blur-md text-[14px] font-medium text-[#F5F4F0] inline-flex items-center justify-center transition-[background-color,border-color,transform] duration-150"
              >
                See how it works
              </a>
            </div>
          </div>

          {/* Floating Backlit Live Dashboard Preview rising directly out of the breathing amber eclipse */}
          <div id="preview" className="relative mt-16 sm:mt-20 lg:mt-24" style={{ perspective: '1500px' }}>
            {/* Anchored directly behind the top rim of the dashboard so the eclipse crowns it above the fold (Comp A) */}
            <div className="pointer-events-none absolute -top-[185px] sm:-top-[225px] lg:-top-[255px] -inset-x-10 sm:-inset-x-24 h-[380px] sm:h-[450px] lg:h-[520px] z-0">
              <HeroEclipseShader scrollProgressRef={heroScrollRef} variant="hero" />
            </div>

            <div
              ref={heroDeckRef}
              className={`relative z-10 ${previewDark ? 'dark' : 'theme-light'}`}
              style={{ transformOrigin: 'center top', willChange: 'transform' }}
            >
              <div className="invox-card-rim rounded-[20px] border border-[#FF6B00]/22 bg-[var(--bg-canvas)]/96 backdrop-blur-xl text-[var(--text-primary)] shadow-[0_32px_90px_rgba(0,0,0,0.72),0_-1px_28px_rgba(255,107,0,0.16)] overflow-hidden transition-colors duration-200">
                <div className="flex">
                  {/* Sleek mini sidebar rail matching Comp A */}
                  <div className="hidden sm:flex w-14 flex-col items-center py-4 gap-3 border-r border-[var(--hairline)] bg-[var(--bg-surface)]/80">
                    <span className="w-7 h-7 rounded-[8px] bg-[var(--accent-soft)] flex items-center justify-center">
                      <span className="w-2 h-2 rounded-full bg-[var(--accent)]" />
                    </span>
                    <div className="mt-2 flex flex-col items-center gap-2">
                      {MINI_RAIL_ICONS.map((Icon, i) => (
                        <span
                          key={i}
                          className={`w-8 h-8 rounded-[8px] flex items-center justify-center ${
                            i === 0
                              ? 'bg-[var(--bg-raised)] text-[var(--accent)]'
                              : 'text-[var(--text-muted)]'
                          }`}
                        >
                          <Icon size={15} strokeWidth={1.5} />
                        </span>
                      ))}
                    </div>
                  </div>

                  {/* Preview workspace body */}
                  <div className="flex-1 p-5 sm:p-6 lg:p-7">
                    <div className="flex flex-wrap items-center justify-between gap-3 pb-4 border-b border-[var(--hairline)]">
                      <div className="flex items-center gap-3">
                        <span className="font-mono-tabular text-[12px] text-[var(--text-muted)]">
                          / acme-studio / overview
                        </span>
                        <StatusDot tone="green" label="Live preview" />
                      </div>

                      {/* Interactive Obsidian <-> Ivory switcher */}
                      <div className="inline-flex items-center p-0.5 rounded-[9px] border border-[var(--hairline-strong)] bg-[var(--bg-raised)]">
                        {[
                          { dark: true, label: 'Obsidian', icon: Moon },
                          { dark: false, label: 'Ivory', icon: Sun },
                        ].map((mode) => {
                          const Icon = mode.icon
                          const active = previewDark === mode.dark
                          return (
                            <button
                              key={mode.label}
                              type="button"
                              onClick={() => setPreviewDark(mode.dark)}
                              className={`relative h-7 px-2.5 rounded-[7px] text-[12px] font-medium inline-flex items-center gap-1.5 cursor-pointer transition-colors ${
                                active
                                  ? 'text-[var(--text-primary)]'
                                  : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                              }`}
                            >
                              {active && (
                                <motion.span
                                  layoutId="hero-preview-theme-pill"
                                  transition={{ duration: DURATION.menu, ease: EASE_OUT_EXPO }}
                                  className="absolute inset-0 rounded-[7px] bg-[var(--bg-surface)] border border-[var(--hairline)]"
                                />
                              )}
                              <Icon size={12} strokeWidth={1.6} className="relative z-10" />
                              <span className="relative z-10">{mode.label}</span>
                            </button>
                          )
                        })}
                      </div>
                    </div>

                    <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 mt-5">
                      {/* Wide luminous burnt-amber area chart */}
                      <div className="lg:col-span-8 rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] p-5">
                        <div className="flex items-baseline justify-between gap-4 mb-4">
                          <div>
                            <p className="text-[28px] sm:text-[32px] font-medium tracking-[-0.028em] tabular-nums leading-none">
                              ${PREVIEW_TOTAL.toLocaleString()}
                            </p>
                            <div className="flex items-center gap-2.5 mt-2 text-[12px]">
                              <span className="text-[var(--text-muted)]">Collected revenue</span>
                              <span className="font-mono-tabular text-[var(--accent)]">
                                +11.9%
                              </span>
                            </div>
                          </div>
                          <span className="font-mono-tabular text-[11px] text-[var(--text-muted)]">
                            6 months
                          </span>
                        </div>
                        <div className="h-[205px] w-full">
                          <ResponsiveContainer width="100%" height="100%">
                            <AreaChart
                              data={PREVIEW_SERIES}
                              margin={{ top: 8, right: 8, left: 8, bottom: 0 }}
                            >
                              <defs>
                                <linearGradient id="heroAmberFill" x1="0" y1="0" x2="0" y2="1">
                                  <stop offset="0%" stopColor="#FF6B00" stopOpacity={0.34} />
                                  <stop offset="100%" stopColor="#FF6B00" stopOpacity={0.01} />
                                </linearGradient>
                              </defs>
                              <XAxis
                                dataKey="month"
                                axisLine={false}
                                tickLine={false}
                                tick={{ fill: previewDark ? '#726E68' : '#78736A', fontSize: 12 }}
                              />
                              <Tooltip
                                contentStyle={{
                                  background: previewDark ? '#19191F' : '#FFFFFF',
                                  border: previewDark
                                    ? '1px solid rgba(255,255,255,0.12)'
                                    : '1px solid rgba(20,20,19,0.1)',
                                  borderRadius: '8px',
                                  fontSize: '12px',
                                  color: previewDark ? '#F5F4F0' : '#141413',
                                }}
                                formatter={(val: any) => [
                                  `$${Number(val).toLocaleString()}`,
                                  'Collected',
                                ]}
                              />
                              <Area
                                type="monotone"
                                dataKey="collected"
                                stroke="#FF6B00"
                                strokeWidth={2.2}
                                fill="url(#heroAmberFill)"
                              />
                            </AreaChart>
                          </ResponsiveContainer>
                        </div>
                      </div>

                      {/* Signature backlit copper-amber Receivables card */}
                      <div className="lg:col-span-4 invox-moment-card rounded-[14px] p-5 flex flex-col justify-between gap-5">
                        <div className="flex items-center justify-between">
                          <span className="text-[12px] text-[#E6E2DC]/80">Receivables</span>
                          <span className="font-mono-tabular text-[11px] px-2 py-0.5 rounded-[5px] bg-white/10 text-[#FFB06B]">
                            USD
                          </span>
                        </div>
                        <div>
                          <p className="text-[32px] leading-none font-medium tracking-[-0.025em] tabular-nums">
                            $11,050
                          </p>
                          <p className="text-[12px] text-[#E6E2DC]/70 mt-2">
                            $6,850 awaiting · $4,200 overdue
                          </p>
                        </div>
                        <div className="pt-4 border-t border-white/10 space-y-2.5">
                          {PREVIEW_INVOICES.map((inv) => (
                            <div
                              key={inv.number}
                              className="flex items-center justify-between text-[12px]"
                            >
                              <span className="font-mono-tabular text-[#E6E2DC]/85">
                                {inv.number}
                              </span>
                              <span className="tabular-nums font-medium text-[#F5F4F0]">
                                {inv.amount}
                              </span>
                            </div>
                          ))}
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* Band 2 — Archival Ivory Editorial Interlude & Electric Arcs */}
      <EditorialIvoryBand />

      {/* Band 3 — Deep Obsidian Invox Core Electric Hub & Stepped Benefits */}
      <GatewayCoreBand />

      {/* Band 4 — Obsidian Spotlight Business Bento */}
      <BusinessBentoBand />

      {/* Band 5 — Breathing Solar-Amber Horizon Closing Band & Quiet Footer */}
      <section className="relative overflow-hidden bg-[#070709] border-t border-white/[0.06]">
        <AmbientBackdrop polarity="dark" intensity="expressive" />

        {/* Luminous breathing burnt-amber solar horizon rising from bottom edge */}
        <div
          aria-hidden="true"
          className="invox-animate-eclipse pointer-events-none absolute inset-x-0 bottom-0 h-[260px]"
          style={{
            background:
              'radial-gradient(ellipse 80% 78% at 50% 112%, rgba(255,148,66,0.92) 0%, rgba(255,107,0,0.52) 32%, rgba(160,46,0,0.16) 58%, transparent 78%)',
          }}
        />

        <div className="relative z-10 max-w-[960px] mx-auto px-6 pt-24 pb-28 text-center">
          <h2 className="text-[34px] sm:text-[46px] leading-[1.08] tracking-[-0.03em] font-medium text-[#F5F4F0]">
            Ready to simplify your billing?
          </h2>
          <p className="mt-4 text-[15px] sm:text-[16px] text-[#A19D96] max-w-[440px] mx-auto">
            Set up your first business workspace in under a minute.
          </p>
          <div className="mt-8 flex items-center justify-center gap-3.5">
            <Button
              variant="accent"
              size="lg"
              onClick={handlePrimaryCta}
              className="rounded-full px-7 shadow-[0_12px_36px_rgba(255,107,0,0.34)]"
            >
              {isAuthenticated ? 'Open workspace' : 'Get started'}
            </Button>
          </div>
        </div>

        <footer className="relative z-10 border-t border-white/[0.1] bg-[#070709]/80 backdrop-blur-md">
          <div className="max-w-[1280px] mx-auto px-6 py-7 flex flex-col sm:flex-row items-center justify-between gap-4 text-[13px] text-[#A19D96]">
            <InvoxLogo />
            <div className="flex items-center gap-6 text-[12px]">
              <span className="font-mono-tabular text-[#8C8780]">Powered by WSO2</span>
              <button
                onClick={handlePrimaryCta}
                className="text-[#F5F4F0] hover:text-[#FF6B00] transition-colors cursor-pointer"
              >
                {isAuthenticated ? 'Workspace' : 'Sign in'}
              </button>
            </div>
          </div>
        </footer>
      </section>
    </div>
  )
}
