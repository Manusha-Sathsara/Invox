import { useRef, useState } from 'react'
import { ArrowRight, Check, Lock, Database, FileCheck2 } from 'lucide-react'
import { gsap, ScrollTrigger, useGSAP } from '../../lib/gsap'

interface StageSpec {
  index: string
  title: string
  summary: string
  detail: string
  icon: typeof Lock
}

const STAGES: StageSpec[] = [
  {
    index: '01',
    title: 'Verify identity twice',
    summary: 'Asgardeo authenticates the user via OIDC PKCE with presentation scopes only.',
    detail:
      'WSO2 APIM 4.7 validates the JWT against Asgardeo JWKS and signs X-JWT-Assertion. Tenant-service mints a 10-minute RS256 X-Workspace-Token bound to that user.',
    icon: Lock,
  },
  {
    index: '02',
    title: 'Isolate schema and row',
    summary: 'Every service verifies both RSA tokens offline and checks sub equality.',
    detail:
      'Client-supplied tenant IDs are rejected. Six dedicated PostgreSQL schemas enforce Hibernate 6 @TenantId discriminators with nil-UUID fail-closed checks.',
    icon: Database,
  },
  {
    index: '03',
    title: 'Serialize writes, queue PDFs',
    summary: 'Financial mutations stay atomic while document rendering runs asynchronously.',
    detail:
      'Invoice numbers allocate via ON CONFLICT ... RETURNING. Payments enforce Idempotency-Key and @Version locking. PDFs drain from a SKIP LOCKED queue with DLQ recovery.',
    icon: FileCheck2,
  },
]

const SCHEMAS = ['tenant', 'customer', 'product', 'invoice', 'payment', 'notification']

function StageDiagram({ stage }: { stage: number }) {
  return (
    <div className="relative h-[340px] sm:h-[380px] rounded-[16px] border border-white/[0.1] bg-[#111113] p-6 sm:p-8 overflow-hidden">
      {/* Stage 01 — Dual-Token Flow */}
      <div
        className={`arch-stage-panel absolute inset-6 sm:inset-8 flex flex-col justify-center gap-5 transition-[opacity,transform] duration-[320ms] ease-[var(--ease-out)] ${
          stage === 0 ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-3 pointer-events-none'
        }`}
        aria-hidden={stage !== 0}
      >
        <div className="grid grid-cols-1 sm:grid-cols-3 items-center gap-3">
          <div className="rounded-[10px] border border-white/[0.12] bg-[#17171A] p-4">
            <p className="text-[11px] font-mono-tabular text-[#A6A29B]">SPA · PKCE</p>
            <p className="text-[14px] font-medium text-[#F4F3EF] mt-1">React frontend</p>
            <p className="text-[11px] font-mono-tabular text-[#827E78] mt-1.5">openid profile email</p>
          </div>
          <div className="flex flex-col items-center gap-1.5 text-[#FF7300]">
            <ArrowRight size={18} strokeWidth={1.5} className="hidden sm:block" />
            <span className="font-mono-tabular text-[11px] text-[#FFB06B]">Asgardeo JWT</span>
          </div>
          <div className="rounded-[10px] border border-[#FF7300]/45 bg-[#1C1612] p-4">
            <p className="text-[11px] font-mono-tabular text-[#FFB06B]">Gateway</p>
            <p className="text-[14px] font-medium text-[#F4F3EF] mt-1">WSO2 APIM 4.7</p>
            <p className="text-[11px] font-mono-tabular text-[#E6E2DC]/75 mt-1.5">X-JWT-Assertion</p>
          </div>
        </div>

        <div className="border-t border-white/[0.08] pt-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="rounded-[10px] border border-white/[0.12] bg-[#17171A] px-4 py-3 flex-1">
            <p className="text-[11px] font-mono-tabular text-[#A6A29B]">tenant-service · 8081</p>
            <p className="text-[13px] font-medium text-[#F4F3EF] mt-0.5">
              X-Workspace-Token (RS256 · 10m)
            </p>
          </div>
          <div className="inline-flex items-center gap-2 text-[12px] font-mono-tabular text-[#3CC481] shrink-0">
            <Check size={14} strokeWidth={2} />
            sub equality asserted
          </div>
        </div>
      </div>

      {/* Stage 02 — Schema & Row Isolation */}
      <div
        className={`arch-stage-panel absolute inset-6 sm:inset-8 flex flex-col justify-center gap-5 transition-[opacity,transform] duration-[320ms] ease-[var(--ease-out)] ${
          stage === 1 ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-3 pointer-events-none'
        }`}
        aria-hidden={stage !== 1}
      >
        <div className="flex items-center justify-between text-[12px] font-mono-tabular">
          <span className="text-[#A6A29B]">PostgreSQL · 6 isolated schemas</span>
          <span className="text-[#FFB06B]">@TenantId UUID</span>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5">
          {SCHEMAS.map((schema) => (
            <div
              key={schema}
              className="rounded-[10px] border border-white/[0.1] bg-[#17171A] px-3.5 py-3 flex flex-col justify-between gap-2"
            >
              <span className="font-mono-tabular text-[13px] font-medium text-[#F4F3EF]">
                {schema}
              </span>
              <span className="h-[2px] w-8 rounded-full bg-[#FF7300]" />
            </div>
          ))}
        </div>

        <div className="grid grid-cols-2 gap-3 pt-2 text-[12px] font-mono-tabular">
          <div className="rounded-[8px] border border-white/[0.08] bg-[#141416] px-3.5 py-2.5 text-[#A6A29B]">
            Missing / nil UUID <span className="text-[#E55858] ml-1.5">401</span>
          </div>
          <div className="rounded-[8px] border border-white/[0.08] bg-[#141416] px-3.5 py-2.5 text-[#A6A29B]">
            sub mismatch <span className="text-[#E55858] ml-1.5">403</span>
          </div>
        </div>
      </div>

      {/* Stage 03 — Concurrency & Async PDF Queue */}
      <div
        className={`arch-stage-panel absolute inset-6 sm:inset-8 flex flex-col justify-center gap-3.5 transition-[opacity,transform] duration-[320ms] ease-[var(--ease-out)] ${
          stage === 2 ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-3 pointer-events-none'
        }`}
        aria-hidden={stage !== 2}
      >
        {[
          {
            label: 'Atomic numbering',
            code: 'ON CONFLICT DO NOTHING · UPDATE ... RETURNING',
            meta: 'Gap-free per tenant',
          },
          {
            label: 'Idempotent payments',
            code: 'Idempotency-Key (SHA-256) + @Version',
            meta: 'Safe retries',
          },
          {
            label: 'Async PDF worker',
            code: 'FOR UPDATE SKIP LOCKED · locked_by fence',
            meta: 'maxPerTenant = 2 · DLQ',
          },
        ].map((row, idx) => (
          <div
            key={row.label}
            className={`rounded-[10px] border px-4 py-3.5 ${
              idx === 2
                ? 'border-[#FF7300]/45 bg-[#1C1612]'
                : 'border-white/[0.1] bg-[#17171A]'
            }`}
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-[13px] font-medium text-[#F4F3EF]">{row.label}</span>
              <span className="font-mono-tabular text-[11px] text-[#FFB06B]">{row.meta}</span>
            </div>
            <p className="font-mono-tabular text-[11px] text-[#A6A29B] mt-1.5">{row.code}</p>
          </div>
        ))}
      </div>
    </div>
  )
}

/**
 * Band 3 — Pinned 3-stage GSAP ScrollTrigger architecture walkthrough.
 * Desktop (>=1024px, reduced-motion off): pinned scrub with continuous progress rail.
 * Mobile / reduced motion: clean unpinned vertical flow.
 */
export function ArchitectureWalkthrough() {
  const sectionRef = useRef<HTMLElement | null>(null)
  const railFillRef = useRef<HTMLDivElement | null>(null)
  const triggerRef = useRef<ScrollTrigger | null>(null)
  const [activeStage, setActiveStage] = useState(0)

  useGSAP(
    () => {
      const section = sectionRef.current
      if (!section) return

      const mm = gsap.matchMedia()
      mm.add(
        '(min-width: 1024px) and (prefers-reduced-motion: no-preference)',
        () => {
          const st = ScrollTrigger.create({
            id: 'invox-arch-walkthrough',
            trigger: section,
            start: 'top top',
            end: '+=180%',
            pin: true,
            scrub: 0.45,
            onUpdate: (self) => {
              if (railFillRef.current) {
                // ease: none direct 1:1 scroll progress on GPU scaleY
                gsap.set(railFillRef.current, { scaleY: self.progress })
              }
              const next = self.progress < 0.34 ? 0 : self.progress < 0.68 ? 1 : 2
              setActiveStage((prev) => (prev === next ? prev : next))
            },
          })
          triggerRef.current = st

          return () => {
            triggerRef.current = null
            st.kill()
          }
        }
      )

      return () => mm.revert()
    },
    { scope: sectionRef }
  )

  const handleSelectStage = (idx: number) => {
    setActiveStage(idx)
    const st = triggerRef.current
    if (st) {
      const targets = [0.05, 0.5, 0.94]
      const scrollY = st.start + (st.end - st.start) * targets[idx]
      window.scrollTo({ top: scrollY, behavior: 'smooth' })
    }
  }

  return (
    <section
      id="architecture"
      ref={sectionRef}
      className="bg-[#0B0B0C] text-[#F4F3EF] border-t border-b border-white/[0.08]"
    >
      <div
        id="security"
        className="max-w-[1280px] mx-auto px-6 py-20 lg:py-0 lg:min-h-screen flex flex-col justify-center"
      >
        <div className="mb-10 lg:mb-12 flex flex-col sm:flex-row sm:items-end justify-between gap-4">
          <h2 className="text-[28px] sm:text-[36px] leading-[1.12] tracking-[-0.025em] font-medium text-[#F4F3EF]">
            Request lifecycle
          </h2>
          <p className="text-[14px] text-[#A6A29B] max-w-[380px]">
            How a single invoice request moves from browser sign-in to a rendered PDF.
          </p>
        </div>

        {/* Desktop pinned interactive layout */}
        <div className="hidden lg:grid lg:grid-cols-12 gap-12 items-center">
          <div className="lg:col-span-5 relative pl-6">
            {/* Continuous hairline scroll rail */}
            <div
              className="absolute left-0 top-2 bottom-2 w-[2px] rounded-full bg-white/[0.1] overflow-hidden"
              aria-hidden="true"
            >
              <div
                ref={railFillRef}
                className="w-full h-full bg-[#FF7300] origin-top"
                style={{ transform: 'scaleY(0)' }}
              />
            </div>

            <div className="space-y-6">
              {STAGES.map((stage, idx) => {
                const isActive = idx === activeStage
                return (
                  <button
                    key={stage.index}
                    type="button"
                    onClick={() => handleSelectStage(idx)}
                    className={`w-full text-left transition-opacity duration-200 cursor-pointer ${
                      isActive ? 'opacity-100' : 'opacity-45 hover:opacity-75'
                    }`}
                  >
                    <div className="flex items-baseline gap-3">
                      <span
                        className={`font-mono-tabular text-[12px] ${
                          isActive ? 'text-[#FF7300]' : 'text-[#827E78]'
                        }`}
                      >
                        {stage.index}
                      </span>
                      <span className="text-[18px] font-medium text-[#F4F3EF]">{stage.title}</span>
                    </div>
                    <p className="text-[14px] leading-[1.55] text-[#A6A29B] mt-1.5 pl-7">
                      {stage.summary}
                    </p>
                    {isActive && (
                      <p className="text-[13px] leading-[1.55] text-[#E6E2DC]/80 mt-2 pl-7">
                        {stage.detail}
                      </p>
                    )}
                  </button>
                )
              })}
            </div>
          </div>

          <div className="lg:col-span-7">
            <StageDiagram stage={activeStage} />
          </div>
        </div>

        {/* Mobile / tablet unpinned vertical stack */}
        <div className="lg:hidden space-y-6">
          {STAGES.map((stage) => {
            const Icon = stage.icon
            return (
              <div
                key={stage.index}
                className="rounded-[14px] border border-white/[0.1] bg-[#121214] p-5 space-y-2.5"
              >
                <div className="flex items-center justify-between">
                  <span className="font-mono-tabular text-[12px] text-[#FF7300]">{stage.index}</span>
                  <Icon size={15} strokeWidth={1.5} className="text-[#A6A29B]" />
                </div>
                <h3 className="text-[17px] font-medium text-[#F4F3EF]">{stage.title}</h3>
                <p className="text-[14px] leading-[1.55] text-[#A6A29B]">{stage.summary}</p>
                <p className="text-[13px] leading-[1.55] text-[#827E78]">{stage.detail}</p>
              </div>
            )
          })}
        </div>
      </div>
    </section>
  )
}
