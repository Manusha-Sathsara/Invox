import { useState } from 'react'
import { Check, Shield, Layers, FileCheck2 } from 'lucide-react'
import { motion } from 'motion/react'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'
import { SpotlightCard } from '../motion/SpotlightCard'
import { SPRING_INDICATOR } from '../../lib/motion'

type RolePreviewKey = 'Owner' | 'Admin' | 'Accountant' | 'Viewer'

const ROLE_CAPABILITIES: Record<RolePreviewKey, string[]> = {
  Owner: [
    'Full billing, tax & company profile control',
    'Invite teammates & assign every role',
    'Transfer business ownership anytime',
    'Complete activity & export history',
  ],
  Admin: [
    'Manage clients, products & invoices',
    'Invite accountants and read-only viewers',
    'Record payments & retry PDF exports',
    'Review workspace activity logs',
  ],
  Accountant: [
    'Draft, edit, and send client invoices',
    'Log partial or full incoming payments',
    'Download branded PDFs for clients',
    'Keep customer & service catalog current',
  ],
  Viewer: [
    'Inspect revenue trends & aging reports',
    'Search invoices & client payment status',
    'Download ready-made invoice PDFs',
    'Safe read-only visibility for advisors',
  ],
}

const MINI_BARS = [
  { label: 'Jul', height: 46 },
  { label: 'Aug', height: 58 },
  { label: 'Sep', height: 52 },
  { label: 'Oct', height: 74 },
  { label: 'Nov', height: 86 },
  { label: 'Dec', height: 100 },
]

/**
 * Band 4 — Obsidian Spotlight Bento highlighting real business workflows
 * with interactive role preview, live cash-flow bars, and zero developer jargon.
 */
export function BusinessBentoBand() {
  const [role, setRole] = useState<RolePreviewKey>('Accountant')

  return (
    <section
      id="security"
      className="relative overflow-hidden bg-[#09090B] text-[#F5F4F0] border-t border-white/[0.06]"
    >
      <AmbientBackdrop polarity="dark" intensity="subtle" />

      <div className="relative z-10 max-w-[1200px] mx-auto px-6 py-24">
        <div className="max-w-[560px] mb-12">
          <h2 className="text-[30px] sm:text-[38px] leading-[1.1] tracking-[-0.028em] font-medium text-[#F5F4F0]">
            Built for daily finance work,{' '}
            <span className="text-[#8E8981]">not configuration screens.</span>
          </h2>
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
          {/* Wide card (7 cols): Live cash-flow clarity */}
          <SpotlightCard className="lg:col-span-7 rounded-[18px] border border-white/[0.09] bg-[#111114]/92 p-6 sm:p-8 flex flex-col justify-between gap-8">
            <div className="flex flex-wrap items-start justify-between gap-4">
              <div>
                <h3 className="text-[19px] font-medium text-[#F5F4F0]">Live cash-flow clarity</h3>
                <p className="mt-1.5 text-[14px] text-[#A19D96] max-w-[380px]">
                  See collected revenue, aging balances, and top clients update the instant a payment is logged.
                </p>
              </div>
              <div className="text-right">
                <p className="font-mono-tabular text-[26px] font-medium text-[#F5F4F0] leading-none">
                  91%
                </p>
                <p className="text-[12px] text-[#3CC481] mt-1">Collected on time</p>
              </div>
            </div>

            <div className="grid grid-cols-6 gap-3 items-end h-[132px] pt-4 border-t border-white/[0.07]">
              {MINI_BARS.map((bar, idx) => {
                const isPeak = idx === MINI_BARS.length - 1
                return (
                  <div key={bar.label} className="flex flex-col items-center gap-2 h-full justify-end">
                    <div className="w-full h-[96px] flex items-end">
                      <div
                        className={`w-full rounded-t-[6px] transition-transform duration-300 origin-bottom ${
                          isPeak
                            ? 'bg-gradient-to-t from-[#C84E06] to-[#FF7B1A] shadow-[0_0_24px_rgba(255,107,0,0.35)]'
                            : 'bg-white/[0.1] hover:bg-white/[0.18]'
                        }`}
                        style={{ height: `${bar.height}%` }}
                      />
                    </div>
                    <span className="font-mono-tabular text-[11px] text-[#726E68]">
                      {bar.label}
                    </span>
                  </div>
                )
              })}
            </div>
          </SpotlightCard>

          {/* Right card (5 cols): Interactive role switcher */}
          <SpotlightCard className="lg:col-span-5 rounded-[18px] border border-white/[0.09] bg-[#111114]/92 p-6 sm:p-8 flex flex-col justify-between gap-6">
            <div>
              <h3 className="text-[19px] font-medium text-[#F5F4F0]">Right access for every role</h3>
              <p className="mt-1.5 text-[14px] text-[#A19D96]">
                Invite teammates with clear boundaries from day one.
              </p>

              <div className="mt-5 inline-flex flex-wrap items-center p-1 rounded-[10px] border border-white/[0.08] bg-[#0B0B0D] gap-0.5">
                {(['Owner', 'Admin', 'Accountant', 'Viewer'] as RolePreviewKey[]).map((r) => {
                  const active = role === r
                  return (
                    <button
                      key={r}
                      type="button"
                      onClick={() => setRole(r)}
                      className={`relative h-8 px-2.5 rounded-[7px] text-[12px] font-medium cursor-pointer transition-colors ${
                        active ? 'text-[#09090B]' : 'text-[#A19D96] hover:text-[#F5F4F0]'
                      }`}
                    >
                      {active && (
                        <motion.span
                          layoutId="bento-role-pill"
                          transition={SPRING_INDICATOR}
                          className="absolute inset-0 rounded-[7px] bg-[#FF6B00]"
                        />
                      )}
                      <span className="relative z-10">{r}</span>
                    </button>
                  )
                })}
              </div>
            </div>

            <ul className="space-y-2.5 pt-2 border-t border-white/[0.07]">
              {ROLE_CAPABILITIES[role].map((line) => (
                <li key={line} className="flex items-start gap-2.5 text-[13px] text-[#D8D4CE]">
                  <Check size={14} strokeWidth={2} className="text-[#FF6B00] mt-0.5 shrink-0" />
                  <span>{line}</span>
                </li>
              ))}
            </ul>
          </SpotlightCard>

          {/* Bottom calm trust strip (12 cols) */}
          <SpotlightCard className="lg:col-span-12 rounded-[18px] border border-white/[0.09] bg-[#111114]/92 p-6 sm:p-8">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-7">
              {[
                {
                  icon: Shield,
                  title: 'Enterprise sign-in included',
                  body: 'Protected authentication powered by WSO2 — no separate security gateway to configure.',
                },
                {
                  icon: Layers,
                  title: 'Private by workspace',
                  body: 'Every business keeps strictly separated records, currency settings, and activity logs.',
                },
                {
                  icon: FileCheck2,
                  title: 'Reliable document delivery',
                  body: 'Branded PDF invoices generate cleanly in the background with automatic retry protection.',
                },
              ].map((item) => {
                const Icon = item.icon
                return (
                  <div key={item.title} className="flex items-start gap-3.5">
                    <div className="w-9 h-9 rounded-[9px] border border-white/[0.1] bg-[#19191F] flex items-center justify-center text-[#FF6B00] shrink-0">
                      <Icon size={16} strokeWidth={1.5} />
                    </div>
                    <div>
                      <h4 className="text-[15px] font-medium text-[#F5F4F0]">{item.title}</h4>
                      <p className="mt-1 text-[13px] leading-[1.55] text-[#A19D96]">{item.body}</p>
                    </div>
                  </div>
                )
              })}
            </div>
          </SpotlightCard>
        </div>
      </div>
    </section>
  )
}
