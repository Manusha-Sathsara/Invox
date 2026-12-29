import { useRef, useState } from 'react'
import {
  KeyRound,
  Building2,
  ShieldCheck,
  Hash,
  Activity,
  FileText,
} from 'lucide-react'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'
import { ElectricTraceCanvas, type ElectricWireSpec } from '../motion/ElectricTrace'
import { gsap, ScrollTrigger, useGSAP } from '../../lib/gsap'

interface HubCapability {
  id: string
  side: 'left' | 'right'
  label: string
  outcome: string
  icon: typeof KeyRound
  wirePath: string
  delay: number
}

const CAPABILITIES: HubCapability[] = [
  {
    id: 'sso',
    side: 'left',
    label: 'One-Click Sign-In',
    outcome: 'Your whole team signs in securely with a single account — zero shared passwords.',
    icon: KeyRound,
    wirePath: 'M 468 154 C 410 154, 385 72, 260 72',
    delay: 0.0,
  },
  {
    id: 'multi-company',
    side: 'left',
    label: 'Multi-Company',
    outcome: 'Switch cleanly between separate companies, branches, or client entities in one click.',
    icon: Building2,
    wirePath: 'M 468 180 L 260 180',
    delay: 0.85,
  },
  {
    id: 'permissions',
    side: 'left',
    label: 'Team Permissions',
    outcome: 'Decide who drafts invoices, records payments, invites teammates, or views reports.',
    icon: ShieldCheck,
    wirePath: 'M 468 206 C 410 206, 385 288, 260 288',
    delay: 1.65,
  },
  {
    id: 'numbering',
    side: 'right',
    label: 'Smart Numbering',
    outcome: 'Automatic, gap-free invoice sequences tailored to every business prefix.',
    icon: Hash,
    wirePath: 'M 732 154 C 790 154, 815 72, 940 72',
    delay: 0.35,
  },
  {
    id: 'payments',
    side: 'right',
    label: 'Payment Tracking',
    outcome: 'Log partial or full payments safely and spot overdue balances the moment they slip.',
    icon: Activity,
    wirePath: 'M 732 180 L 940 180',
    delay: 1.2,
  },
  {
    id: 'pdfs',
    side: 'right',
    label: 'Automated PDFs',
    outcome: 'Generate crisp branded invoice PDFs in the background without slowing your team down.',
    icon: FileText,
    wirePath: 'M 732 206 C 790 206, 815 288, 940 288',
    delay: 2.0,
  },
]

const STEPPED_CARDS = [
  {
    index: '01',
    title: 'Create & send in seconds',
    detail: 'Pick a saved client, drop in line items, preview the final invoice live, and send.',
  },
  {
    index: '02',
    title: 'Keep every business isolated',
    detail: 'Strict data separation and role-based controls keep every workspace clean and private.',
  },
  {
    index: '03',
    title: 'Get paid faster',
    detail: 'Track partial payments, aging balances, and branded PDF deliveries from one view.',
  },
]

/**
 * Band 3 — Deep Obsidian (#070709) Kinetic Core Hub & Stepped Business Benefits.
 * Features breathing diagonal burnt-amber volumetric beam, machined Invox Core hub,
 * 6 live glowing electric amber current traces to interactive business capability nodes,
 * and the 3-column stepped showcase where the active card floods solid WSO2 amber.
 */
export function GatewayCoreBand() {
  const sectionRef = useRef<HTMLElement | null>(null)
  const [hoveredCap, setHoveredCap] = useState<string>('multi-company')
  const [activeStep, setActiveStep] = useState<number>(1)

  const selectedCapability =
    CAPABILITIES.find((c) => c.id === hoveredCap) || CAPABILITIES[1]

  useGSAP(
    () => {
      const mm = gsap.matchMedia()
      mm.add('(min-width: 1024px) and (prefers-reduced-motion: no-preference)', () => {
        ScrollTrigger.create({
          trigger: '.stepped-showcase-row',
          start: 'top 78%',
          end: 'bottom 28%',
          onUpdate: (self) => {
            if (!self.isActive) return
            const p = self.progress
            const next = p < 0.25 ? 0 : p < 0.72 ? 1 : 2
            setActiveStep((prev) => (prev === next ? prev : next))
          },
        })
      })
      return () => mm.revert()
    },
    { scope: sectionRef }
  )

  const wires: ElectricWireSpec[] = CAPABILITIES.map((c) => ({
    id: c.id,
    d: c.wirePath,
    duration: 2.5,
    delay: c.delay,
    length: 340,
    active: c.id === hoveredCap,
  }))

  const leftCaps = CAPABILITIES.filter((c) => c.side === 'left')
  const rightCaps = CAPABILITIES.filter((c) => c.side === 'right')

  return (
    <section
      id="how-it-works"
      ref={sectionRef}
      className="relative overflow-hidden bg-[#070709] text-[#F5F4F0]"
    >
      <AmbientBackdrop polarity="dark" intensity="expressive" />

      {/* Breathing diagonal volumetric burnt-amber studio light shaft */}
      <div
        aria-hidden="true"
        className="invox-animate-beam pointer-events-none absolute -top-28 left-1/2 -ml-10 w-[260px] h-[520px] blur-[46px]"
        style={{
          background:
            'linear-gradient(180deg, rgba(255,107,0,0.48) 0%, rgba(255,107,0,0.18) 55%, transparent 100%)',
        }}
      />

      <div className="relative z-10 max-w-[1200px] mx-auto px-6 py-24 lg:py-28">
        {/* Framed architectural hub area with subtle corner [ ] registration brackets */}
        <div className="relative px-2 sm:px-8 py-10">
          {/* Corner registration brackets */}
          <span aria-hidden="true" className="hidden sm:block absolute top-0 left-0 w-3.5 h-3.5 border-t border-l border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute top-0 right-0 w-3.5 h-3.5 border-t border-r border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute bottom-0 left-0 w-3.5 h-3.5 border-b border-l border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute bottom-0 right-0 w-3.5 h-3.5 border-b border-r border-white/20" />

          {/* Desktop kinetic circuit diagram */}
          <div className="hidden lg:block relative h-[360px]">
            <ElectricTraceCanvas
              viewBox="0 0 1200 360"
              wires={wires}
              polarity="dark"
              className="absolute inset-0 w-full h-full"
            />

            {/* Left 3 interactive nodes */}
            <div className="absolute left-0 top-0 bottom-0 w-[256px] flex flex-col justify-between py-12">
              {leftCaps.map((cap) => {
                const Icon = cap.icon
                const active = hoveredCap === cap.id
                return (
                  <button
                    key={cap.id}
                    type="button"
                    onMouseEnter={() => setHoveredCap(cap.id)}
                    onFocus={() => setHoveredCap(cap.id)}
                    onClick={() => setHoveredCap(cap.id)}
                    className={`group h-12 px-4 rounded-[11px] border flex items-center justify-between gap-3 text-left transition-[border-color,background-color,box-shadow] duration-200 cursor-pointer ${
                      active
                        ? 'border-[#FF6B00]/65 bg-[#181310] shadow-[0_0_28px_rgba(255,107,0,0.18)]'
                        : 'border-white/[0.1] bg-[#101014]/90 hover:border-white/[0.22]'
                    }`}
                  >
                    <span className="inline-flex items-center gap-2.5 text-[14px] font-medium text-[#F5F4F0]">
                      <Icon
                        size={15}
                        strokeWidth={1.5}
                        className={active ? 'text-[#FF6B00]' : 'text-[#8C8780]'}
                      />
                      {cap.label}
                    </span>
                    <span
                      className={`w-1.5 h-1.5 rounded-full transition-colors ${
                        active ? 'bg-[#FF6B00] shadow-[0_0_8px_#FF6B00]' : 'bg-white/20'
                      }`}
                    />
                  </button>
                )
              })}
            </div>

            {/* Central machined obsidian Invox Core chip */}
            <div className="absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2">
              <div
                className="relative w-[224px] h-[168px] rounded-[20px] p-[1.5px] shadow-[0_0_54px_rgba(255,107,0,0.28)]"
                style={{
                  background:
                    'linear-gradient(155deg, rgba(255,135,45,0.85) 0%, rgba(255,107,0,0.35) 50%, rgba(255,107,0,0.75) 100%)',
                }}
              >
                <div className="w-full h-full rounded-[19px] bg-[#101013] flex flex-col items-center justify-center text-center px-5 relative overflow-hidden">
                  <div
                    aria-hidden="true"
                    className="pointer-events-none absolute inset-0"
                    style={{
                      background:
                        'radial-gradient(circle at 75% 15%, rgba(255,107,0,0.22), transparent 58%)',
                    }}
                  />
                  <span className="relative z-10 text-[20px] font-medium tracking-[-0.02em] text-[#F5F4F0]">
                    Invox Core
                  </span>
                  <span className="relative z-10 mt-1.5 font-mono-tabular text-[11px] text-[#A19D96]">
                    Powered by WSO2
                  </span>
                </div>
              </div>
            </div>

            {/* Right 3 interactive nodes */}
            <div className="absolute right-0 top-0 bottom-0 w-[256px] flex flex-col justify-between py-12">
              {rightCaps.map((cap) => {
                const Icon = cap.icon
                const active = hoveredCap === cap.id
                return (
                  <button
                    key={cap.id}
                    type="button"
                    onMouseEnter={() => setHoveredCap(cap.id)}
                    onFocus={() => setHoveredCap(cap.id)}
                    onClick={() => setHoveredCap(cap.id)}
                    className={`group h-12 px-4 rounded-[11px] border flex items-center justify-between gap-3 text-left transition-[border-color,background-color,box-shadow] duration-200 cursor-pointer ${
                      active
                        ? 'border-[#FF6B00]/65 bg-[#181310] shadow-[0_0_28px_rgba(255,107,0,0.18)]'
                        : 'border-white/[0.1] bg-[#101014]/90 hover:border-white/[0.22]'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full transition-colors ${
                        active ? 'bg-[#FF6B00] shadow-[0_0_8px_#FF6B00]' : 'bg-white/20'
                      }`}
                    />
                    <span className="inline-flex items-center gap-2.5 text-[14px] font-medium text-[#F5F4F0] flex-1">
                      <Icon
                        size={15}
                        strokeWidth={1.5}
                        className={active ? 'text-[#FF6B00]' : 'text-[#8C8780]'}
                      />
                      {cap.label}
                    </span>
                  </button>
                )
              })}
            </div>
          </div>

          {/* Mobile / tablet clean stacked core + capability pills */}
          <div className="lg:hidden space-y-5">
            <div className="mx-auto max-w-[240px] rounded-[16px] border border-[#FF6B00]/55 bg-[#111114] px-6 py-5 text-center shadow-[0_0_36px_rgba(255,107,0,0.2)]">
              <p className="text-[18px] font-medium text-[#F5F4F0]">Invox Core</p>
              <p className="font-mono-tabular text-[11px] text-[#A19D96] mt-1">Powered by WSO2</p>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              {CAPABILITIES.map((cap) => {
                const Icon = cap.icon
                const active = hoveredCap === cap.id
                return (
                  <button
                    key={cap.id}
                    type="button"
                    onClick={() => setHoveredCap(cap.id)}
                    className={`px-4 py-3 rounded-[10px] border flex items-center gap-2.5 text-left text-[13px] font-medium cursor-pointer transition-colors ${
                      active
                        ? 'border-[#FF6B00]/65 bg-[#181310] text-[#F5F4F0]'
                        : 'border-white/[0.1] bg-[#101014] text-[#D2CEC8]'
                    }`}
                  >
                    <Icon size={15} strokeWidth={1.5} className="text-[#FF6B00]" />
                    {cap.label}
                  </button>
                )
              })}
            </div>
          </div>

          {/* Live outcome caption updating smoothly as you hover/click any circuit node */}
          <div className="mt-6 text-center min-h-[44px] flex items-center justify-center">
            <p className="text-[14px] text-[#B8B3AC] max-w-[540px] transition-opacity duration-200">
              <span className="text-[#FF6B00] font-medium">{selectedCapability.label}:</span>{' '}
              {selectedCapability.outcome}
            </p>
          </div>
        </div>

        {/* Stepped 3-Column Showcase Strip (active centerpiece floods solid burnt-amber #FF6B00) */}
        <div className="stepped-showcase-row mt-10 grid grid-cols-1 md:grid-cols-3 gap-4 items-stretch">
          {STEPPED_CARDS.map((card, idx) => {
            const isActive = activeStep === idx
            return (
              <button
                key={card.index}
                type="button"
                onClick={() => setActiveStep(idx)}
                onMouseEnter={() => setActiveStep(idx)}
                className={`text-left rounded-[16px] p-6 sm:p-7 border transition-[transform,background-color,border-color,box-shadow] duration-[280ms] ease-[var(--ease-out)] cursor-pointer ${
                  isActive
                    ? 'md:-translate-y-2 bg-[#FF6B00] border-[#FF852E] text-[#09090B] shadow-[0_24px_60px_rgba(255,107,0,0.28)]'
                    : 'invox-card-rim bg-[#101014]/95 border-white/[0.09] text-[#F5F4F0] hover:border-white/[0.2]'
                }`}
              >
                <span
                  className={`font-mono-tabular text-[13px] font-medium ${
                    isActive ? 'text-[#09090B]/70' : 'text-[#8C8780]'
                  }`}
                >
                  {card.index}
                </span>
                <h3
                  className={`mt-3 text-[19px] font-medium tracking-[-0.02em] ${
                    isActive ? 'text-[#09090B]' : 'text-[#F5F4F0]'
                  }`}
                >
                  {card.title}
                </h3>
                <p
                  className={`mt-2.5 text-[14px] leading-[1.55] ${
                    isActive ? 'text-[#09090B]/80' : 'text-[#A19D96]'
                  }`}
                >
                  {card.detail}
                </p>
              </button>
            )
          })}
        </div>
      </div>
    </section>
  )
}
