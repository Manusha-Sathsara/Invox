import {
  Component,
  Suspense,
  lazy,
  useCallback,
  useEffect,
  useRef,
  useState,
  type ErrorInfo,
  type PointerEvent as ReactPointerEvent,
  type ReactNode,
} from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { Moon, Sun } from 'lucide-react'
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
import { ArchitectureWalkthrough } from './landing/ArchitectureWalkthrough'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'
import { gsap, ScrollTrigger, useGSAP } from '../lib/gsap'

const HeroLedger3D = lazy(() => import('./landing/HeroLedger3D'))

const PREVIEW_SERIES = [
  { month: 'Jul', collected: 18400 },
  { month: 'Aug', collected: 22100 },
  { month: 'Sep', collected: 20800 },
  { month: 'Oct', collected: 27400 },
  { month: 'Nov', collected: 31200 },
  { month: 'Dec', collected: 34900 },
]

// Exact arithmetic sum of PREVIEW_SERIES: $154,800
const PREVIEW_TOTAL = PREVIEW_SERIES.reduce((sum, p) => sum + p.collected, 0)

const PREVIEW_INVOICES = [
  { number: 'INV-2026-0041', client: 'Northwind Systems', amount: '$12,400', status: 'PAID' as const },
  { number: 'INV-2026-0042', client: 'Ceylon Logistics', amount: '$6,850', status: 'SENT' as const },
  { number: 'INV-2026-0043', client: 'Kestrel Labs', amount: '$4,200', status: 'OVERDUE' as const },
]

class SceneErrorBoundary extends Component<
  { fallback: () => void; children: ReactNode },
  { hasError: boolean }
> {
  state = { hasError: false }
  static getDerivedStateFromError() {
    return { hasError: true }
  }
  componentDidCatch(_err: Error, _info: ErrorInfo) {
    this.props.fallback()
  }
  render() {
    return this.state.hasError ? null : this.props.children
  }
}

export function LandingPage() {
  const { startSignIn, isAuthenticated, currentWorkspace } = useApp()
  const navigate = useNavigate()
  const rootRef = useRef<HTMLDivElement | null>(null)
  const heroVisualWrapRef = useRef<HTMLDivElement | null>(null)
  const previewPanelRef = useRef<HTMLDivElement | null>(null)
  const tiltCardRef = useRef<HTMLDivElement | null>(null)
  const scrollProgressRef = useRef(0)

  const [previewDark, setPreviewDark] = useState(true)
  const [enable3D, setEnable3D] = useState(false)
  const [sceneReady, setSceneReady] = useState(false)

  useEffect(() => {
    const mqDesktop = window.matchMedia('(min-width: 1024px)')
    const mqReduce = window.matchMedia('(prefers-reduced-motion: reduce)')
    const sync = () => {
      setEnable3D(mqDesktop.matches && !mqReduce.matches)
    }
    sync()
    mqDesktop.addEventListener('change', sync)
    mqReduce.addEventListener('change', sync)
    return () => {
      mqDesktop.removeEventListener('change', sync)
      mqReduce.removeEventListener('change', sync)
    }
  }, [])

  const handleSceneReady = useCallback(() => setSceneReady(true), [])
  const handleSceneFallback = useCallback(() => {
    setEnable3D(false)
    setSceneReady(false)
  }, [])

  // Orchestrated landing choreography via scoped useGSAP + ScrollTrigger (top-to-bottom order)
  useGSAP(
    () => {
      const mm = gsap.matchMedia()

      // Single hero entrance on load (opacity + subtle rise; skipped for reduced motion)
      mm.add('(prefers-reduced-motion: no-preference)', () => {
        gsap.from('.hero-enter', {
          opacity: 0,
          y: 12,
          duration: 0.44,
          stagger: 0.055,
          ease: 'power3.out',
          clearProps: 'transform,opacity',
        })
      })

      // Desktop scroll choreography: Band 1 hero plate separation + Band 2 perspective flatten
      mm.add('(min-width: 1024px) and (prefers-reduced-motion: no-preference)', () => {
        ScrollTrigger.create({
          id: 'invox-hero-scrub',
          trigger: '#top',
          start: 'top top',
          end: 'bottom top',
          scrub: 0.6,
          onUpdate: (self) => {
            scrollProgressRef.current = self.progress
          },
        })

        if (heroVisualWrapRef.current) {
          gsap.to(heroVisualWrapRef.current, {
            yPercent: 10,
            ease: 'none',
            scrollTrigger: {
              id: 'invox-hero-parallax',
              trigger: '#top',
              start: 'top top',
              end: 'bottom top',
              scrub: 0.6,
            },
          })
        }

        if (previewPanelRef.current) {
          gsap.fromTo(
            previewPanelRef.current,
            { rotateX: 10, scale: 0.96, opacity: 0.88 },
            {
              rotateX: 0,
              scale: 1,
              opacity: 1,
              ease: 'none',
              scrollTrigger: {
                id: 'invox-preview-flatten',
                trigger: '#preview',
                start: 'top 86%',
                end: 'top 30%',
                scrub: 0.5,
              },
            }
          )
        }
      })

      // Refresh trigger measurements after custom webfonts finish loading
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
    startSignIn()
  }

  // Landing-only spring-feel pointer tilt on the Receivables card (pointer: fine only)
  const handleTiltMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const card = tiltCardRef.current
    if (!card) return
    if (
      !window.matchMedia('(hover: hover) and (pointer: fine)').matches ||
      window.matchMedia('(prefers-reduced-motion: reduce)').matches
    ) {
      return
    }
    const rect = card.getBoundingClientRect()
    const px = (e.clientX - rect.left) / rect.width
    const py = (e.clientY - rect.top) / rect.height
    const rx = (0.5 - py) * 9
    const ry = (px - 0.5) * 9
    card.style.setProperty('--mx', `${Math.round(px * 100)}%`)
    card.style.setProperty('--my', `${Math.round(py * 100)}%`)
    gsap.to(card, {
      rotateX: rx,
      rotateY: ry,
      transformPerspective: 900,
      duration: 0.28,
      ease: 'power2.out',
      overwrite: 'auto',
    })
  }

  const handleTiltLeave = () => {
    const card = tiltCardRef.current
    if (!card) return
    gsap.to(card, {
      rotateX: 0,
      rotateY: 0,
      duration: 0.45,
      ease: 'power3.out',
      overwrite: 'auto',
    })
  }

  return (
    <div
      ref={rootRef}
      className="theme-light min-h-screen bg-[#FAF8F4] text-[#141413] selection:bg-[#FF7300]/20"
    >
      {/* Quiet Editorial Header */}
      <header className="sticky top-0 z-30 h-16 bg-[#FAF8F4]/90 backdrop-blur-md border-b border-black/[0.06]">
        <div className="max-w-[1280px] mx-auto h-full px-6 flex items-center justify-between gap-6">
          <a href="#top" className="text-[#141413] flex items-center">
            <InvoxLogo />
          </a>

          <nav className="hidden md:flex items-center gap-7 text-[14px] text-[#59554E]">
            <a href="#preview" className="hover:text-[#141413] transition-colors">
              Preview
            </a>
            <a href="#architecture" className="hover:text-[#141413] transition-colors">
              Architecture
            </a>
          </nav>

          <div className="flex items-center gap-5">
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
            </Button>
          </div>
        </div>
      </header>

      {/* Band 1 — Editorial Ivory Hero + Sculptural 3D Ledger Stack */}
      <section
        id="top"
        className="relative overflow-hidden border-b border-black/[0.06]"
      >
        <div className="max-w-[1280px] mx-auto px-6 py-16 lg:py-0 lg:min-h-[min(88svh,760px)] grid grid-cols-1 lg:grid-cols-12 items-center gap-10 lg:gap-6">
          {/* Calm left column — single ink headline, no eyebrow, no hero stat strip */}
          <div className="lg:col-span-5 relative z-10 max-w-[500px]">
            <h1 className="hero-enter text-[40px] sm:text-[52px] lg:text-[60px] leading-[1.03] tracking-[-0.032em] font-medium text-[#141413]">
              Multi-tenant invoicing on WSO2 infrastructure
            </h1>

            <p className="hero-enter mt-5 text-[17px] leading-[1.55] text-[#59554E] max-w-[42ch]">
              Issue invoices, isolate tenant data, and queue PDFs behind verified gateway tokens.
            </p>

            <div className="hero-enter mt-8 flex flex-wrap items-center gap-5">
              <Button
                variant="accent"
                size="lg"
                onClick={handlePrimaryCta}
                className="rounded-full px-6"
              >
                {isAuthenticated ? 'Enter workspace' : 'Start with Asgardeo'}
              </Button>
              <a
                href="#architecture"
                className="text-[14px] font-medium text-[#141413] underline underline-offset-4 decoration-black/20 hover:decoration-[#C84E06] hover:text-[#C84E06] transition-colors"
              >
                See how it works
              </a>
            </div>
          </div>

          {/* Right column — Lazy Three.js ledger sculpture with instant /hero-visual.jpg fallback */}
          <div
            ref={heroVisualWrapRef}
            className="lg:col-span-7 relative h-[240px] sm:h-[320px] lg:h-[580px] w-full overflow-hidden rounded-[16px] lg:rounded-none border border-black/[0.06] lg:border-0"
          >
            {/* Static studio fallback — unmounted from paint once WebGL canvas is ready */}
            <img
              src="/hero-visual.jpg"
              alt="Matte obsidian tenant ledger slabs interlaced with a translucent burnt-amber glass ribbon"
              className={`hero-fallback-img absolute inset-0 w-full h-full object-cover select-none ${
                sceneReady ? 'hidden' : 'opacity-100'
              }`}
              loading="eager"
              onLoad={() => ScrollTrigger.refresh()}
            />

            {/* Soft grounded floor shadow for the floating 3D sculpture on desktop */}
            {enable3D && sceneReady && (
              <div
                aria-hidden="true"
                className="hidden lg:block pointer-events-none absolute left-1/2 bottom-[13%] -translate-x-1/2 w-[56%] h-12 rounded-full opacity-55"
                style={{
                  background:
                    'radial-gradient(ellipse at center, rgba(20, 18, 16, 0.22) 0%, rgba(20, 18, 16, 0.06) 52%, transparent 75%)',
                }}
              />
            )}

            {enable3D && (
              <div
                className={`hero-3d-mask hidden lg:block absolute inset-0 transition-opacity duration-[420ms] ease-[var(--ease-out)] ${
                  sceneReady ? 'opacity-100' : 'opacity-0'
                }`}
              >
                <SceneErrorBoundary fallback={handleSceneFallback}>
                  <Suspense fallback={null}>
                    <HeroLedger3D
                      scrollProgressRef={scrollProgressRef}
                      onReady={handleSceneReady}
                      onFallback={handleSceneFallback}
                    />
                  </Suspense>
                </SceneErrorBoundary>
              </div>
            )}
          </div>
        </div>
      </section>

      {/* Band 2 — Workspace Preview Stage (CSS 3D perspective scrub + spring-tilt card) */}
      <section id="preview" className="max-w-[1280px] mx-auto px-6 py-20 lg:py-24">
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 mb-8">
          <h2 className="text-[28px] sm:text-[34px] leading-[1.14] tracking-[-0.022em] font-medium text-[#141413]">
            Workspace preview
          </h2>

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

        <div style={{ perspective: '1400px' }}>
          <div
            ref={previewPanelRef}
            className={previewDark ? 'dark' : 'theme-light'}
            style={{ transformOrigin: 'center top', willChange: 'transform' }}
          >
            <div className="rounded-[20px] border border-[var(--hairline-strong)] bg-[var(--bg-canvas)] text-[var(--text-primary)] p-5 sm:p-8 shadow-[0_24px_64px_rgba(20,20,19,0.12)] transition-colors duration-200">
              <div className="flex items-center justify-between gap-4 pb-5 border-b border-[var(--hairline)]">
                <div className="flex items-center gap-3">
                  <InvoxLogo />
                  <span className="hidden sm:inline font-mono-tabular text-[12px] text-[var(--text-muted)]">
                    / acme-studio / overview
                  </span>
                </div>
                <StatusDot tone="green" label="Sample data" />
              </div>

              <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 mt-6">
                {/* Primary amber trend chart — exact sum $154,800 */}
                <div className="lg:col-span-8 rounded-[14px] border border-[var(--hairline)] bg-[var(--bg-surface)] p-5 sm:p-6">
                  <div className="flex items-baseline justify-between gap-4 mb-5">
                    <div>
                      <p className="text-[12px] text-[var(--text-muted)]">Collected revenue</p>
                      <p className="text-[30px] font-medium tracking-[-0.025em] tabular-nums mt-0.5">
                        ${PREVIEW_TOTAL.toLocaleString()}
                      </p>
                    </div>
                    <span className="text-[12px] font-mono-tabular text-[var(--positive)]">
                      +11.9% vs prior
                    </span>
                  </div>
                  <div className="h-[224px] w-full">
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
                            border: previewDark
                              ? '1px solid rgba(255,255,255,0.12)'
                              : '1px solid rgba(0,0,0,0.08)',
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

                {/* Single rich obsidian/amber card with landing-only pointer tilt */}
                <div
                  ref={tiltCardRef}
                  onPointerMove={handleTiltMove}
                  onPointerLeave={handleTiltLeave}
                  className="lg:col-span-4 invox-moment-card invox-tilt-card rounded-[14px] p-6 flex flex-col justify-between gap-6"
                >
                  <div className="flex items-center justify-between">
                    <span className="text-[12px] text-[#E6E2DC]/80">Receivables</span>
                    <span className="font-mono-tabular text-[11px] text-[#FFB06B]">USD</span>
                  </div>
                  <div>
                    <p className="text-[34px] leading-none font-medium tracking-[-0.025em] tabular-nums">
                      $11,050
                    </p>
                    <p className="text-[12px] text-[#E6E2DC]/70 mt-2.5">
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
          </div>
        </div>
      </section>

      {/* Band 3 — Pinned GSAP ScrollTrigger Architecture Walkthrough */}
      <ArchitectureWalkthrough />

      {/* Band 4 — Closing CTA & Quiet Footer */}
      <section className="bg-[#FAF8F4]">
        <div className="max-w-[1280px] mx-auto px-6 py-20 lg:py-24 flex flex-col sm:flex-row sm:items-center justify-between gap-6">
          <div>
            <h2 className="text-[26px] sm:text-[32px] tracking-[-0.022em] font-medium text-[#141413]">
              Run Invox on your own Asgardeo org
            </h2>
            <p className="text-[14px] text-[#59554E] mt-1.5">
              Zero paid sub-organization licenses or M2M client secrets required.
            </p>
          </div>
          <Button
            variant="accent"
            size="lg"
            onClick={handlePrimaryCta}
            className="rounded-full px-6 self-start sm:self-auto"
          >
            {isAuthenticated ? 'Open workspace' : 'Sign in with Asgardeo'}
          </Button>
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
