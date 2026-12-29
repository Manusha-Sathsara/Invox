import { useRef } from 'react'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'
import { ElectricTraceCanvas, type ElectricWireSpec } from '../motion/ElectricTrace'
import { gsap, useGSAP } from '../../lib/gsap'

const IVORY_WIRES: ElectricWireSpec[] = [
  {
    id: 'ivory-arc-main',
    d: 'M 210 290 C 310 130, 890 130, 990 290',
    duration: 4.4,
    delay: 0,
    length: 920,
    active: true,
  },
  {
    id: 'ivory-arc-left',
    d: 'M 260 175 C 365 152, 415 142, 470 140',
    duration: 2.7,
    delay: 0.4,
    length: 260,
    active: true,
  },
  {
    id: 'ivory-arc-right',
    d: 'M 730 140 C 785 142, 835 152, 940 175',
    duration: 2.7,
    delay: 1.3,
    length: 260,
    active: true,
  },
]

const ROLES = ['Owner', 'Admin', 'Accountant', 'Viewer']

/**
 * Band 2 — Archival Ivory (#F7F5F0) editorial contrast interlude.
 * Features living ambient paper grid, high-contrast Instrument Serif italic headline,
 * curved hairline connectors carrying glowing burnt-amber electric sparks,
 * and three frosted spatial cards highlighting real business outcomes.
 */
export function EditorialIvoryBand() {
  const sectionRef = useRef<HTMLElement | null>(null)

  useGSAP(
    () => {
      const mm = gsap.matchMedia()
      mm.add('(min-width: 1024px) and (prefers-reduced-motion: no-preference)', () => {
        gsap.fromTo(
          '.ivory-card-left',
          { y: 22 },
          {
            y: -10,
            ease: 'none',
            scrollTrigger: {
              trigger: sectionRef.current,
              start: 'top bottom',
              end: 'bottom top',
              scrub: 0.65,
            },
          }
        )
        gsap.fromTo(
          '.ivory-card-center',
          { y: 10 },
          {
            y: -18,
            ease: 'none',
            scrollTrigger: {
              trigger: sectionRef.current,
              start: 'top bottom',
              end: 'bottom top',
              scrub: 0.65,
            },
          }
        )
        gsap.fromTo(
          '.ivory-card-right',
          { y: 26 },
          {
            y: -8,
            ease: 'none',
            scrollTrigger: {
              trigger: sectionRef.current,
              start: 'top bottom',
              end: 'bottom top',
              scrub: 0.65,
            },
          }
        )
      })
      return () => mm.revert()
    },
    { scope: sectionRef }
  )

  return (
    <section
      id="workflow"
      ref={sectionRef}
      className="theme-light relative overflow-hidden bg-[#F7F5F0] text-[#141413] border-t border-b border-black/[0.08]"
    >
      <AmbientBackdrop polarity="light" intensity="expressive" />

      <div className="relative z-10 max-w-[1200px] mx-auto px-6 py-24 lg:py-32">
        {/* Editorial high-contrast headline */}
        <div className="text-center max-w-[740px] mx-auto">
          <h2 className="text-[36px] sm:text-[48px] lg:text-[56px] leading-[1.06] tracking-[-0.03em] font-medium text-[#141413]">
            Every business separated,
            <span className="block font-editorial-serif text-[42px] sm:text-[56px] lg:text-[64px] leading-[1.04] tracking-[-0.015em] text-[#141413] mt-1">
              every invoice accounted for.
            </span>
          </h2>
          <p className="mt-5 text-[15px] sm:text-[16px] text-[#59554E] max-w-[520px] mx-auto leading-[1.6]">
            Run one studio or five distinct branches — each company keeps its own clients, numbering, team permissions, and branded documents.
          </p>
        </div>

        {/* Spatial frosted cards linked by glowing electric amber orbital arcs */}
        <div className="relative mt-16 lg:mt-20">
          {/* Desktop orbital electric arc layer */}
          <div className="hidden lg:block absolute -inset-x-8 -top-6 -bottom-16 pointer-events-none">
            <ElectricTraceCanvas
              viewBox="0 0 1200 320"
              wires={IVORY_WIRES}
              polarity="light"
              className="w-full h-full"
            />
          </div>

          <div className="relative z-10 grid grid-cols-1 lg:grid-cols-3 gap-6 lg:gap-7 items-center">
            {/* Left spatial card: Live paid invoice */}
            <div className="ivory-card-left invox-spotlight rounded-[16px] border border-black/[0.09] hover:border-black/[0.18] bg-white/88 backdrop-blur-md p-6 shadow-[0_18px_46px_rgba(20,20,19,0.07)] hover:shadow-[0_24px_56px_rgba(20,20,19,0.11)] transition-[border-color,box-shadow,transform] duration-[380ms] ease-[var(--ease-out)] hover:-translate-y-0.5">
              <div className="flex items-center justify-between gap-2">
                <span className="font-mono-tabular text-[13px] font-medium text-[#141413]">
                  INV-2026-0041
                </span>
                <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-[#15803D]/10 text-[#15803D] text-[12px] font-medium">
                  <span className="w-1.5 h-1.5 rounded-full bg-[#15803D]" />
                  Paid
                </span>
              </div>
              <p className="mt-4 text-[30px] leading-none font-medium tracking-[-0.025em] tabular-nums text-[#141413]">
                $12,400
              </p>
              <p className="mt-2.5 text-[13px] text-[#59554E]">
                Northwind Systems · Paid 2 days early
              </p>
            </div>

            {/* Center elevated spatial card: Team Roles & Access */}
            <div className="ivory-card-center invox-spotlight rounded-[16px] border border-black/[0.11] hover:border-black/[0.2] bg-white/95 backdrop-blur-md p-6 lg:-mt-7 shadow-[0_24px_60px_rgba(20,20,19,0.1)] hover:shadow-[0_28px_68px_rgba(20,20,19,0.14)] transition-[border-color,box-shadow,transform] duration-[380ms] ease-[var(--ease-out)] hover:-translate-y-0.5">
              <p className="text-[15px] font-medium text-[#141413]">Team Roles &amp; Access</p>
              <div className="mt-4 flex flex-wrap gap-1.5">
                {ROLES.map((role, idx) => (
                  <span
                    key={role}
                    className={`px-2.5 py-1 rounded-[7px] text-[12px] font-medium border ${
                      idx === 0
                        ? 'bg-[#C84E06]/10 border-[#C84E06]/25 text-[#C84E06]'
                        : 'bg-[#F7F5F0] border-black/[0.08] text-[#59554E]'
                    }`}
                  >
                    {role}
                  </span>
                ))}
              </div>
              <p className="mt-4 text-[13px] text-[#59554E]">
                Controlled approvals for every teammate
              </p>
            </div>

            {/* Right spatial card: Instant Branded PDFs */}
            <div className="ivory-card-right invox-spotlight rounded-[16px] border border-black/[0.09] hover:border-black/[0.18] bg-white/88 backdrop-blur-md p-6 shadow-[0_18px_46px_rgba(20,20,19,0.07)] hover:shadow-[0_24px_56px_rgba(20,20,19,0.11)] transition-[border-color,box-shadow,transform] duration-[380ms] ease-[var(--ease-out)] hover:-translate-y-0.5">
              <p className="text-[15px] font-medium text-[#141413]">Instant Branded PDFs</p>
              <div className="mt-3.5 inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-[#C84E06]/10 text-[#C84E06] text-[12px] font-medium">
                <span className="w-1.5 h-1.5 rounded-full bg-[#FF6B00]" />
                Ready to send
              </div>
              <p className="mt-4 text-[13px] text-[#59554E]">
                Clean print layout · Auto-emailed to client
              </p>
            </div>
          </div>
        </div>
      </div>
    </section>
  )
}
