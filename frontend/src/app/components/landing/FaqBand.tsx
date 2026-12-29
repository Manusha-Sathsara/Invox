import { useState } from 'react'
import { AnimatePresence, motion } from 'motion/react'
import { Plus, Mail } from 'lucide-react'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'
import { EASE_OUT_EXPO } from '../../lib/motion'

interface FaqItem {
  q: string
  a: string
}

const FAQS: FaqItem[] = [
  {
    q: 'Can I manage multiple separate companies from one login?',
    a: 'Yes. Create as many isolated workspaces as your plan allows and switch between them from the sidebar in one click. Clients, invoice sequences, tax defaults, and team permissions never cross between businesses.',
  },
  {
    q: 'How do team roles and approvals work?',
    a: 'Every workspace supports four built-in roles — Owner, Admin, Accountant, and Viewer. Invite teammates by email link so accountants can issue invoices and log payments without accessing sensitive company ownership settings.',
  },
  {
    q: 'What happens to our currency once we start invoicing?',
    a: 'Each workspace uses one consistent billing currency so financial reports and totals stay exact. Once your first invoice is issued, that currency locks automatically to protect your accounting history.',
  },
  {
    q: 'Are invoice PDFs branded and ready to email to clients?',
    a: 'Yes. Invox generates clean, print-ready branded PDFs featuring your company details, tax breakdown, and payment instructions in the background — ready to download or deliver to your client anytime.',
  },
  {
    q: 'Can I record partial payments on large retainers or milestones?',
    a: 'Yes. Log multiple partial payments by bank transfer, card, check, or cash against any sent invoice. Invox automatically updates remaining balances, overdue alerts, and cash-flow charts in real time.',
  },
  {
    q: 'How is our financial data protected?',
    a: 'Invox uses enterprise single sign-in and strict per-workspace data isolation powered by WSO2 infrastructure, alongside activity logs so workspace owners always know who changed what and when.',
  },
]

export function FaqBand() {
  const [openIdx, setOpenIdx] = useState<number | null>(0)

  return (
    <section
      id="faq"
      className="relative overflow-hidden bg-[#08080A] text-[#F5F4F0] border-t border-white/[0.06]"
    >
      <AmbientBackdrop polarity="dark" intensity="subtle" />

      <div className="relative z-10 max-w-[1200px] mx-auto px-6 py-24 lg:py-28">
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-12 lg:gap-16 items-start">
          {/* Left sticky editorial header */}
          <div className="lg:col-span-4 lg:sticky lg:top-28 space-y-5">
            <h2 className="text-[32px] sm:text-[42px] leading-[1.06] tracking-[-0.03em] font-medium text-[#F5F4F0]">
              Common questions,
              <span className="block font-editorial-serif text-[40px] sm:text-[50px] leading-[1.04] text-[#A8A39B] mt-1">
                answered clearly.
              </span>
            </h2>
            <p className="text-[14px] leading-[1.6] text-[#A19D96]">
              Everything you need to know about setting up workspaces, inviting finance teammates, and sending branded invoices.
            </p>
            <a
              href="mailto:hello@invox.app"
              className="inline-flex items-center gap-2 px-4 py-2 rounded-full border border-white/[0.12] bg-[#111114] hover:border-[#FF6B00]/50 text-[13px] text-[#F5F4F0] transition-colors"
            >
              <Mail size={14} strokeWidth={1.5} className="text-[#FF6B00]" />
              Ask our team
            </a>
          </div>

          {/* Right smooth accordion */}
          <div className="lg:col-span-8 space-y-3">
            {FAQS.map((item, idx) => {
              const isOpen = openIdx === idx
              return (
                <div
                  key={item.q}
                  className={`invox-card-rim rounded-[14px] border transition-[border-color,background-color] duration-[380ms] ease-[var(--ease-out)] ${
                    isOpen
                      ? 'border-[#FF6B00]/45 bg-[#131214]/95'
                      : 'border-white/[0.08] bg-[#101013]/88 hover:border-white/[0.18]'
                  }`}
                >
                  <button
                    type="button"
                    aria-expanded={isOpen}
                    onClick={() => setOpenIdx(isOpen ? null : idx)}
                    className="w-full px-6 py-5 flex items-center justify-between gap-4 text-left cursor-pointer"
                  >
                    <span className="text-[15px] sm:text-[16px] font-medium text-[#F5F4F0]">
                      {item.q}
                    </span>
                    <span
                      className={`w-7 h-7 rounded-full border flex items-center justify-center shrink-0 transition-[transform,border-color,color] duration-250 ease-[var(--ease-out)] ${
                        isOpen
                          ? 'rotate-45 border-[#FF6B00]/50 text-[#FF6B00]'
                          : 'border-white/[0.12] text-[#A19D96]'
                      }`}
                    >
                      <Plus size={14} strokeWidth={1.75} />
                    </span>
                  </button>

                  <AnimatePresence initial={false}>
                    {isOpen && (
                      <motion.div
                        key="content"
                        initial={{ height: 0, opacity: 0 }}
                        animate={{ height: 'auto', opacity: 1 }}
                        exit={{ height: 0, opacity: 0 }}
                        transition={{ duration: 0.26, ease: EASE_OUT_EXPO }}
                        className="overflow-hidden"
                      >
                        <p className="px-6 pb-5 text-[14px] leading-[1.65] text-[#A19D96]">
                          {item.a}
                        </p>
                      </motion.div>
                    )}
                  </AnimatePresence>
                </div>
              )
            })}
          </div>
        </div>
      </div>
    </section>
  )
}
