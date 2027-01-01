import { useEffect, useRef, useState } from 'react'
import { motion } from 'motion/react'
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

interface HubCapability {
  id: string
  side: 'left' | 'right'
  label: string
  outcome: string
  icon: typeof KeyRound
  wirePath: string
  delay: number
}

// Exact pin-to-node cubic bezier paths aligned to Invox Core (x: 488..712) and pills (x: 256 / 944)
const CAPABILITIES: HubCapability[] = [
  {
    id: 'sso',
    side: 'left',
    label: 'One-Click Sign-In',
    outcome: 'Your whole team signs in securely with a single account — zero shared passwords.',
    icon: KeyRound,
    wirePath: 'M 488 152 C 412 152, 376 72, 256 72',
    delay: 0.0,
  },
  {
    id: 'multi-company',
    side: 'left',
    label: 'Multi-Company',
    outcome: 'Switch cleanly between separate companies, branches, or client entities in one click.',
    icon: Building2,
    wirePath: 'M 488 180 C 408 180, 344 180, 256 180',
    delay: 1.05,
  },
  {
    id: 'permissions',
    side: 'left',
    label: 'Team Permissions',
    outcome: 'Decide who drafts invoices, records payments, invites teammates, or views reports.',
    icon: ShieldCheck,
    wirePath: 'M 488 208 C 412 208, 376 288, 256 288',
    delay: 2.1,
  },
  {
    id: 'numbering',
    side: 'right',
    label: 'Smart Numbering',
    outcome: 'Automatic, gap-free invoice sequences tailored to every business prefix.',
    icon: Hash,
    wirePath: 'M 712 152 C 788 152, 824 72, 944 72',
    delay: 0.5,
  },
  {
    id: 'payments',
    side: 'right',
    label: 'Payment Tracking',
    outcome: 'Log partial or full payments safely and spot overdue balances the moment they slip.',
    icon: Activity,
    wirePath: 'M 712 180 C 792 180, 856 180, 944 180',
    delay: 1.55,
  },
  {
    id: 'pdfs',
    side: 'right',
    label: 'Automated PDFs',
    outcome: 'Generate crisp branded invoice PDFs in the background without slowing your team down.',
    icon: FileText,
    wirePath: 'M 712 208 C 788 208, 824 288, 944 288',
    delay: 2.6,
  },
]

const STEPPED_CARDS = [
  {
    index: '01',
    kicker: 'Invoicing',
    title: 'Create & send in seconds',
    detail: 'Pick a saved client, drop in line items, preview the final invoice live, and send.',
  },
  {
    index: '02',
    kicker: 'Workspaces',
    title: 'Keep every business isolated',
    detail: 'Strict data separation and role-based controls keep every workspace clean and private.',
  },
  {
    index: '03',
    kicker: 'Collections',
    title: 'Get paid faster',
    detail: 'Track partial payments, aging balances, and branded PDF deliveries from one view.',
  },
]

// Calm, unhurried spring so the active highlight glides smoothly without bouncing or clunkiness
const LIQUID_SPRING = {
  type: 'spring' as const,
  stiffness: 185,
  damping: 29,
  mass: 1.05,
}

export function GatewayCoreBand() {
  const sectionRef = useRef<HTMLElement | null>(null)
  const hoverTimerRef = useRef<number | null>(null)
  const [hoveredCap, setHoveredCap] = useState<string>('multi-company')
  const [activeStep, setActiveStep] = useState<number>(1)

  useEffect(() => {
    return () => {
      if (hoverTimerRef.current) window.clearTimeout(hoverTimerRef.current)
    }
  }, [])

  // Small 85ms hover intent pause so grazing across cards feels calm, never twitchy
  const scheduleStepHover = (idx: number) => {
    if (hoverTimerRef.current) window.clearTimeout(hoverTimerRef.current)
    hoverTimerRef.current = window.setTimeout(() => {
      setActiveStep(idx)
    }, 85)
  }

  const cancelStepHover = () => {
    if (hoverTimerRef.current) {
      window.clearTimeout(hoverTimerRef.current)
      hoverTimerRef.current = null
    }
  }

  const selectStepImmediate = (idx: number) => {
    cancelStepHover()
    setActiveStep(idx)
  }

  const selectedCapability =
    CAPABILITIES.find((c) => c.id === hoveredCap) || CAPABILITIES[1]

  const wires: ElectricWireSpec[] = CAPABILITIES.map((c) => ({
    id: c.id,
    d: c.wirePath,
    duration: 3.1,
    delay: c.delay,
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
          <span aria-hidden="true" className="hidden sm:block absolute top-0 left-0 w-3.5 h-3.5 border-t border-l border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute top-0 right-0 w-3.5 h-3.5 border-t border-r border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute bottom-0 left-0 w-3.5 h-3.5 border-b border-l border-white/20" />
          <span aria-hidden="true" className="hidden sm:block absolute bottom-0 right-0 w-3.5 h-3.5 border-b border-r border-white/20" />

          {/* Desktop kinetic fiber-optic diagram */}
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
                    className={`group h-12 px-4 rounded-[11px] border flex items-center justify-between gap-3 text-left transition-[border-color,background-color,box-shadow,transform] duration-[380ms] ease-[var(--ease-out)] cursor-pointer hover:-translate-y-[1px] ${
                      active
                        ? 'border-[#FF6B00]/60 bg-[#181310]/95 shadow-[0_0_28px_rgba(255,107,0,0.18)]'
                        : 'border-white/[0.1] bg-[#101014]/90 hover:border-white/[0.22]'
                    }`}
                  >
                    <span className="inline-flex items-center gap-2.5 text-[14px] font-medium text-[#F5F4F0]">
                      <Icon
                        size={15}
                        strokeWidth={1.5}
                        className={`transition-colors duration-[380ms] ${
                          active ? 'text-[#FF6B00]' : 'text-[#8C8780] group-hover:text-[#D8D4CE]'
                        }`}
                      />
                      {cap.label}
                    </span>
                    <span
                      className={`w-2 h-2 rounded-full transition-[background-color,box-shadow] duration-[380ms] ${
                        active ? 'bg-[#FF6B00] shadow-[0_0_10px_#FF6B00]' : 'bg-white/20'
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
                    'linear-gradient(155deg, rgba(255,135,45,0.88) 0%, rgba(255,107,0,0.34) 50%, rgba(255,107,0,0.78) 100%)',
                }}
              >
                <div className="w-full h-full rounded-[19px] bg-[#101013] flex flex-col items-center justify-center text-center px-5 relative overflow-hidden">
                  <div
                    aria-hidden="true"
                    className="invox-animate-breathe-a pointer-events-none absolute inset-0"
                    style={{
                      background:
                        'radial-gradient(circle at 75% 15%, rgba(255,107,0,0.28), transparent 58%)',
                    }}
                  />
                  <span className="relative z-10 text-[20px] font-semibold tracking-[-0.02em] text-[#F5F4F0]">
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
                    className={`group h-12 px-4 rounded-[11px] border flex items-center justify-between gap-3 text-left transition-[border-color,background-color,box-shadow,transform] duration-[380ms] ease-[var(--ease-out)] cursor-pointer hover:-translate-y-[1px] ${
                      active
                        ? 'border-[#FF6B00]/60 bg-[#181310]/95 shadow-[0_0_28px_rgba(255,107,0,0.18)]'
                        : 'border-white/[0.1] bg-[#101014]/90 hover:border-white/[0.22]'
                    }`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full transition-[background-color,box-shadow] duration-[380ms] ${
                        active ? 'bg-[#FF6B00] shadow-[0_0_10px_#FF6B00]' : 'bg-white/20'
                      }`}
                    />
                    <span className="inline-flex items-center gap-2.5 text-[14px] font-medium text-[#F5F4F0] flex-1">
                      <Icon
                        size={15}
                        strokeWidth={1.5}
                        className={`transition-colors duration-[380ms] ${
                          active ? 'text-[#FF6B00]' : 'text-[#8C8780] group-hover:text-[#D8D4CE]'
                        }`}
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
              <p className="text-[18px] font-semibold text-[#F5F4F0]">Invox Core</p>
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
                    className={`px-4 py-3 rounded-[10px] border flex items-center gap-2.5 text-left text-[13px] font-medium cursor-pointer transition-colors duration-300 ${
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

          {/* Live outcome caption */}
          <div className="mt-6 text-center min-h-[44px] flex items-center justify-center">
            <p className="text-[14px] text-[#B8B3AC] max-w-[540px] transition-opacity duration-300">
              <span className="text-[#FF6B00] font-medium">{selectedCapability.label}:</span>{' '}
              {selectedCapability.outcome}
            </p>
          </div>
        </div>

        {/* Calm, liquid-smooth 3-Column Stepped Showcase Strip */}
        <div
          className="stepped-showcase-row mt-10 grid grid-cols-1 md:grid-cols-3 gap-4 items-stretch"
          onMouseLeave={cancelStepHover}
        >
          {STEPPED_CARDS.map((card, idx) => {
            const isActive = activeStep === idx
            return (
              <motion.button
                key={card.index}
                type="button"
                onClick={() => selectStepImmediate(idx)}
                onMouseEnter={() => scheduleStepHover(idx)}
                onFocus={() => selectStepImmediate(idx)}
                animate={{ y: isActive ? -4 : 0 }}
                transition={LIQUID_SPRING}
                className="group relative text-left rounded-[16px] p-7 sm:p-8 border border-white/[0.09] hover:border-white/[0.18] bg-[#101014]/92 invox-card-rim overflow-hidden cursor-pointer transition-[border-color] duration-[380ms] ease-[var(--ease-out)] focus-visible:outline-2 focus-visible:outline-[#FF6B00]"
              >
                {/* Shared liquid burnt-amber highlight surface gliding gently across cards */}
                {isActive && (
                  <motion.div
                    layoutId="stepped-active-surface"
                    transition={LIQUID_SPRING}
                    className="absolute inset-0 rounded-[15px] bg-gradient-to-br from-[#FF7B1C] via-[#FF6B00] to-[#E55600] shadow-[0_24px_64px_rgba(255,107,0,0.3)]"
                  />
                )}

                <div className="relative z-10 flex flex-col h-full">
                  <div className="flex items-center justify-between gap-2 pb-4 border-b transition-colors duration-[380ms] ease-[var(--ease-out)] border-current/12">
                    <span
                      className={`font-mono-tabular text-[12px] font-semibold tracking-[0.04em] px-2 py-0.5 rounded-[6px] transition-[color,background-color] duration-[380ms] ease-[var(--ease-out)] ${
                        isActive
                          ? 'bg-[#09090B]/14 text-[#09090B]'
                          : 'bg-white/[0.06] text-[#A19D96]'
                      }`}
                    >
                      {card.index}
                    </span>
                    <span
                      className={`text-[12px] font-medium transition-colors duration-[380ms] ease-[var(--ease-out)] ${
                        isActive ? 'text-[#09090B]/75' : 'text-[#726E68]'
                      }`}
                    >
                      {card.kicker}
                    </span>
                  </div>

                  <h3
                    className={`mt-5 text-[21px] sm:text-[22px] leading-[1.2] font-semibold tracking-[-0.025em] transition-colors duration-[380ms] ease-[var(--ease-out)] ${
                      isActive ? 'text-[#09090B]' : 'text-[#F5F4F0]'
                    }`}
                  >
                    {card.title}
                  </h3>
                  <p
                    className={`mt-3 text-[14px] leading-[1.6] transition-colors duration-[380ms] ease-[var(--ease-out)] ${
                      isActive ? 'text-[#09090B]/85' : 'text-[#A19D96]'
                    }`}
                  >
                    {card.detail}
                  </p>
                </div>
              </motion.button>
            )
          })}
        </div>
      </div>
    </section>
  )
}
