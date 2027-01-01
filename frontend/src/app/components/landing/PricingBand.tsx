import { useState } from 'react'
import { useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { Check, ArrowRight } from 'lucide-react'
import { useApp } from '../../context/AppContext'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'
import { SpotlightCard } from '../motion/SpotlightCard'
import { Button } from '../UiPrimitives'
import { SPRING_INDICATOR, useAnimatedNumber } from '../../lib/motion'

interface PlanSpec {
  id: string
  name: string
  tagline: string
  monthly: number | null
  annual: number | null
  featured?: boolean
  badge?: string
  cta: string
  features: string[]
}

const PLANS: PlanSpec[] = [
  {
    id: 'starter',
    name: 'Starter',
    tagline: 'For solo founders and independent consultants.',
    monthly: 0,
    annual: 0,
    cta: 'Start for free',
    features: [
      '1 isolated business workspace',
      'Up to 25 invoices per month',
      'Client & service catalog',
      'Branded PDF exports',
      'Secure single sign-in included',
    ],
  },
  {
    id: 'growth',
    name: 'Growth',
    tagline: 'For growing businesses and active finance teams.',
    monthly: 29,
    annual: 23,
    featured: true,
    badge: 'Most popular',
    cta: 'Start free trial',
    features: [
      'Up to 5 isolated business workspaces',
      'Unlimited invoices & payment records',
      'Team roles (Owner, Admin, Accountant, Viewer)',
      'Live cash-flow & aging breakdown reports',
      'Automated branded PDF email delivery',
      'Full workspace activity history',
    ],
  },
  {
    id: 'enterprise',
    name: 'Enterprise',
    tagline: 'For multi-entity organizations with strict governance.',
    monthly: null,
    annual: null,
    cta: 'Contact sales',
    features: [
      'Unlimited isolated business workspaces',
      'Custom enterprise SSO powered by WSO2',
      'Dedicated onboarding & migration support',
      'Custom branded PDF invoice layouts',
      'Priority support & uptime SLA',
    ],
  },
]

function AnimatedPrice({ amount }: { amount: number }) {
  const animated = useAnimatedNumber(amount, 320)
  return (
    <span className="font-mono-tabular text-[40px] leading-none font-medium tracking-[-0.03em] text-[#F5F4F0]">
      ${Math.round(animated)}
    </span>
  )
}

export function PricingBand() {
  const [annual, setAnnual] = useState(true)
  const { isAuthenticated, superAdminEligible, currentWorkspace, pendingInvites } = useApp()
  const navigate = useNavigate()

  const handlePlanAction = (planId: string) => {
    if (planId === 'enterprise') {
      window.location.href = 'mailto:hello@invox.app?subject=Invox%20Enterprise%20Inquiry'
      return
    }
    if (isAuthenticated) {
      if (superAdminEligible) {
        navigate('/admin')
      } else if (currentWorkspace) {
        navigate(`/${currentWorkspace.slug}/dashboard`)
      } else if (pendingInvites.length > 0) {
        navigate('/invite')
      } else {
        navigate('/register')
      }
      return
    }
    navigate('/login')
  }

  return (
    <section
      id="pricing"
      className="relative overflow-hidden bg-[#070709] text-[#F5F4F0] border-t border-white/[0.06]"
    >
      <AmbientBackdrop polarity="dark" intensity="expressive" />

      <div className="relative z-10 max-w-[1200px] mx-auto px-6 py-24 lg:py-28">
        {/* Header + Billing Cycle Toggle */}
        <div className="text-center max-w-[640px] mx-auto">
          <h2 className="text-[34px] sm:text-[46px] leading-[1.06] tracking-[-0.03em] font-medium text-[#F5F4F0]">
            Simple, transparent pricing
            <span className="block font-editorial-serif text-[42px] sm:text-[54px] leading-[1.04] text-[#A8A39B] mt-1">
              that grows with your team.
            </span>
          </h2>
          <p className="mt-4 text-[15px] text-[#A19D96]">
            Start free with your first workspace. Upgrade only when your billing volume or team expands.
          </p>

          {/* Monthly / Annual spring switcher */}
          <div className="mt-8 inline-flex items-center p-1 rounded-full border border-white/[0.1] bg-[#101014]">
            {[
              { isAnnual: false, label: 'Monthly' },
              { isAnnual: true, label: 'Annual', tag: 'Save 20%' },
            ].map((opt) => {
              const active = annual === opt.isAnnual
              return (
                <button
                  key={opt.label}
                  type="button"
                  onClick={() => setAnnual(opt.isAnnual)}
                  className={`relative h-9 px-4 rounded-full text-[13px] font-medium inline-flex items-center gap-2 cursor-pointer transition-colors ${
                    active ? 'text-[#09090B]' : 'text-[#A19D96] hover:text-[#F5F4F0]'
                  }`}
                >
                  {active && (
                    <motion.span
                      layoutId="pricing-billing-pill"
                      transition={SPRING_INDICATOR}
                      className="absolute inset-0 rounded-full bg-[#F5F4F0]"
                    />
                  )}
                  <span className="relative z-10">{opt.label}</span>
                  {opt.tag && (
                    <span
                      className={`relative z-10 text-[11px] font-mono-tabular px-1.5 py-0.5 rounded-full ${
                        active
                          ? 'bg-[#FF6B00] text-[#09090B]'
                          : 'bg-[#FF6B00]/15 text-[#FFB06B]'
                      }`}
                    >
                      {opt.tag}
                    </span>
                  )}
                </button>
              )
            })}
          </div>
        </div>

        {/* 3 Pricing Tiers */}
        <div className="mt-14 grid grid-cols-1 lg:grid-cols-3 gap-5 items-stretch">
          {PLANS.map((plan) => {
            const price = annual ? plan.annual : plan.monthly
            return (
              <SpotlightCard
                key={plan.id}
                className={`rounded-[20px] p-7 sm:p-8 flex flex-col justify-between gap-8 border transition-[border-color,box-shadow,transform] duration-[400ms] ease-[var(--ease-out)] ${
                  plan.featured
                    ? 'border-[#FF6B00]/55 bg-[#12100E]/95 shadow-[0_28px_72px_rgba(255,107,0,0.16)] hover:shadow-[0_34px_84px_rgba(255,107,0,0.22)] lg:-translate-y-2 lg:hover:-translate-y-2.5'
                    : 'border-white/[0.09] bg-[#101014]/92 hover:border-white/[0.2] hover:-translate-y-0.5'
                }`}
              >
                {/* Warm internal corona on featured Growth tier */}
                {plan.featured && (
                  <div
                    aria-hidden="true"
                    className="pointer-events-none absolute inset-x-0 top-0 h-40"
                    style={{
                      background:
                        'radial-gradient(ellipse 80% 70% at 50% 0%, rgba(255,107,0,0.22), transparent 72%)',
                    }}
                  />
                )}

                <div className="relative z-10 space-y-6">
                  <div className="flex items-start justify-between gap-3">
                    <div>
                      <h3 className="text-[20px] font-medium text-[#F5F4F0]">{plan.name}</h3>
                      <p className="mt-1 text-[13px] text-[#A19D96] leading-[1.5]">
                        {plan.tagline}
                      </p>
                    </div>
                    {plan.badge && (
                      <span className="shrink-0 font-mono-tabular text-[11px] px-2.5 py-1 rounded-full bg-[#FF6B00]/16 border border-[#FF6B00]/35 text-[#FFB06B]">
                        {plan.badge}
                      </span>
                    )}
                  </div>

                  {/* Price row */}
                  <div className="pb-6 border-b border-white/[0.08]">
                    {price !== null ? (
                      <div className="flex items-baseline gap-2">
                        <AnimatedPrice amount={price} />
                        <span className="text-[13px] text-[#8C8780]">
                          / workspace / month
                        </span>
                      </div>
                    ) : (
                      <div className="flex items-baseline gap-2">
                        <span className="text-[36px] leading-none font-medium tracking-[-0.03em] text-[#F5F4F0]">
                          Custom
                        </span>
                        <span className="text-[13px] text-[#8C8780]">annual billing</span>
                      </div>
                    )}
                    <p className="mt-2 text-[12px] text-[#726E68]">
                      {price === 0
                        ? 'No credit card required'
                        : price !== null
                          ? annual
                            ? `Billed annually ($${price * 12}/year)`
                            : 'Billed monthly, cancel anytime'
                          : 'Tailored to volume & security needs'}
                    </p>
                  </div>

                  {/* Feature list */}
                  <ul className="space-y-3">
                    {plan.features.map((feat) => (
                      <li key={feat} className="flex items-start gap-2.5 text-[13.5px] text-[#D8D4CE]">
                        <Check
                          size={15}
                          strokeWidth={2}
                          className={`mt-0.5 shrink-0 ${
                            plan.featured ? 'text-[#FF6B00]' : 'text-[#A19D96]'
                          }`}
                        />
                        <span>{feat}</span>
                      </li>
                    ))}
                  </ul>
                </div>

                <div className="relative z-10">
                  <Button
                    variant={plan.featured ? 'accent' : 'secondary'}
                    size="lg"
                    onClick={() => handlePlanAction(plan.id)}
                    className={`w-full rounded-full ${
                      plan.featured ? 'shadow-[0_12px_30px_rgba(255,107,0,0.3)]' : ''
                    }`}
                  >
                    {plan.cta}
                    <ArrowRight size={14} strokeWidth={1.75} />
                  </Button>
                </div>
              </SpotlightCard>
            )
          })}
        </div>
      </div>
    </section>
  )
}
