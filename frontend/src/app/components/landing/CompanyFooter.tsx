import { useState } from 'react'
import { Link } from 'react-router'
import { ArrowRight } from 'lucide-react'
import { toast } from 'sonner'
import { InvoxLogo } from '../InvoxLogo'
import { Button, StatusDot } from '../UiPrimitives'
import { AmbientBackdrop } from '../motion/AmbientBackdrop'

interface CompanyFooterProps {
  isAuthenticated: boolean
  onPrimaryCta: () => void
}

export function CompanyFooter({ isAuthenticated, onPrimaryCta }: CompanyFooterProps) {
  const [email, setEmail] = useState('')

  const handleSubscribe = (e: React.FormEvent) => {
    e.preventDefault()
    if (!email.trim()) return
    toast.success('Subscribed to Invox product updates')
    setEmail('')
  }

  return (
    <div className="relative overflow-hidden bg-[#070709] text-[#F5F4F0] border-t border-white/[0.06]">
      <AmbientBackdrop polarity="dark" intensity="expressive" />

      {/* Breathing Solar-Amber Closing CTA Band */}
      <section className="relative overflow-hidden">
        <div
          aria-hidden="true"
          className="invox-animate-eclipse pointer-events-none absolute inset-x-0 bottom-0 h-[280px]"
          style={{
            background:
              'radial-gradient(ellipse 80% 78% at 50% 114%, rgba(255,148,66,0.9) 0%, rgba(255,107,0,0.48) 32%, rgba(160,46,0,0.14) 58%, transparent 78%)',
          }}
        />

        <div className="relative z-10 max-w-[960px] mx-auto px-6 pt-24 pb-28 text-center">
          <h2 className="text-[34px] sm:text-[48px] leading-[1.06] tracking-[-0.03em] font-medium text-[#F5F4F0]">
            Ready to simplify your billing?
          </h2>
          <p className="mt-4 text-[15px] sm:text-[16px] text-[#A19D96] max-w-[440px] mx-auto">
            Set up your first business workspace in under a minute.
          </p>
          <div className="mt-8 flex flex-wrap items-center justify-center gap-3.5">
            <Button
              variant="accent"
              size="lg"
              onClick={onPrimaryCta}
              className="rounded-full px-7 shadow-[0_12px_36px_rgba(255,107,0,0.34)]"
            >
              {isAuthenticated ? 'Open workspace' : 'Get started free'}
              <ArrowRight size={15} strokeWidth={1.75} />
            </Button>
            <a
              href="#pricing"
              className="invox-press h-11 px-6 rounded-full border border-white/[0.14] bg-[#141418]/75 hover:bg-[#1D1D23] backdrop-blur-md text-[14px] font-medium text-[#F5F4F0] inline-flex items-center justify-center transition-[background-color,border-color,transform] duration-150"
            >
              Compare plans
            </a>
          </div>
        </div>
      </section>

      {/* Enterprise Multi-Column Company Footer */}
      <footer className="relative z-10 border-t border-white/[0.1] bg-[#070709]/88 backdrop-blur-xl">
        <div className="max-w-[1200px] mx-auto px-6 pt-16 pb-12">
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-12 gap-10 lg:gap-8">
            {/* Brand + Status + Newsletter (4 cols) */}
            <div className="lg:col-span-4 space-y-5">
              <a href="#top" className="inline-flex text-[#F5F4F0]">
                <InvoxLogo />
              </a>
              <p className="text-[13.5px] leading-[1.6] text-[#A19D96] max-w-[300px]">
                Multi-workspace invoicing, payment tracking, and branded PDF delivery built for modern finance teams.
              </p>

              <div className="flex flex-wrap items-center gap-4 pt-1">
                <StatusDot tone="green" label="All systems operational" />
                <span className="font-mono-tabular text-[11px] text-[#726E68]">
                  Powered by WSO2
                </span>
              </div>

              <form onSubmit={handleSubscribe} className="pt-2 max-w-[320px]">
                <label className="block text-[12px] text-[#8C8780] mb-2">
                  Product release notes
                </label>
                <div className="flex items-center gap-1.5 p-1 rounded-full border border-white/[0.12] bg-[#101014] focus-within:border-[#FF6B00]/60 transition-colors">
                  <input
                    type="email"
                    required
                    placeholder="you@company.com"
                    value={email}
                    onChange={(e) => setEmail(e.target.value)}
                    className="flex-1 min-w-0 h-8 pl-3.5 pr-2 bg-transparent text-[13px] text-[#F5F4F0] placeholder:text-[#726E68] focus:outline-none"
                  />
                  <button
                    type="submit"
                    aria-label="Subscribe to product updates"
                    className="invox-press h-8 w-8 rounded-full bg-[#FF6B00] hover:bg-[#FF7E21] text-[#09090B] flex items-center justify-center shrink-0 transition-colors cursor-pointer"
                  >
                    <ArrowRight size={14} strokeWidth={2} />
                  </button>
                </div>
              </form>
            </div>

            {/* Product */}
            <div className="lg:col-span-2 space-y-3.5">
              <p className="text-[13px] font-medium text-[#F5F4F0]">Product</p>
              <ul className="space-y-2.5 text-[13px] text-[#8C8780]">
                <li><a href="#preview" className="hover:text-[#F5F4F0] transition-colors">Live preview</a></li>
                <li><a href="#workflow" className="hover:text-[#F5F4F0] transition-colors">Workspaces</a></li>
                <li><a href="#how-it-works" className="hover:text-[#F5F4F0] transition-colors">How it works</a></li>
                <li><a href="#pricing" className="hover:text-[#F5F4F0] transition-colors">Pricing</a></li>
                <li><a href="#faq" className="hover:text-[#F5F4F0] transition-colors">FAQ</a></li>
              </ul>
            </div>

            {/* Platform */}
            <div className="lg:col-span-2 space-y-3.5">
              <p className="text-[13px] font-medium text-[#F5F4F0]">Platform</p>
              <ul className="space-y-2.5 text-[13px] text-[#8C8780]">
                <li><Link to="/login" className="hover:text-[#F5F4F0] transition-colors">Sign in</Link></li>
                <li><Link to="/register" className="hover:text-[#F5F4F0] transition-colors">Create workspace</Link></li>
                <li><Link to="/invite" className="hover:text-[#F5F4F0] transition-colors">Accept invite</Link></li>
                <li><a href="#security" className="hover:text-[#F5F4F0] transition-colors">Team roles</a></li>
              </ul>
            </div>

            {/* Solutions */}
            <div className="lg:col-span-2 space-y-3.5">
              <p className="text-[13px] font-medium text-[#F5F4F0]">Capabilities</p>
              <ul className="space-y-2.5 text-[13px] text-[#8C8780]">
                <li><a href="#workflow" className="hover:text-[#F5F4F0] transition-colors">Multi-company</a></li>
                <li><a href="#how-it-works" className="hover:text-[#F5F4F0] transition-colors">Smart numbering</a></li>
                <li><a href="#how-it-works" className="hover:text-[#F5F4F0] transition-colors">Payment tracking</a></li>
                <li><a href="#how-it-works" className="hover:text-[#F5F4F0] transition-colors">Branded PDFs</a></li>
              </ul>
            </div>

            {/* Company */}
            <div className="lg:col-span-2 space-y-3.5">
              <p className="text-[13px] font-medium text-[#F5F4F0]">Company</p>
              <ul className="space-y-2.5 text-[13px] text-[#8C8780]">
                <li><a href="#security" className="hover:text-[#F5F4F0] transition-colors">Security</a></li>
                <li><a href="mailto:hello@invox.app" className="hover:text-[#F5F4F0] transition-colors">Contact sales</a></li>
                <li><a href="#faq" className="hover:text-[#F5F4F0] transition-colors">Privacy</a></li>
                <li><a href="#faq" className="hover:text-[#F5F4F0] transition-colors">Terms</a></li>
              </ul>
            </div>
          </div>

          {/* Bottom Legal & Social Bar */}
          <div className="mt-14 pt-6 border-t border-white/[0.08] flex flex-col sm:flex-row items-center justify-between gap-4 text-[12px] text-[#726E68]">
            <p>© {new Date().getFullYear()} Invox Inc. All rights reserved.</p>
            <div className="flex items-center gap-5">
              <a
                href="https://github.com/Manusha-Sathsara/Invox"
                target="_blank"
                rel="noreferrer"
                aria-label="Invox on GitHub"
                className="text-[#8C8780] hover:text-[#F5F4F0] transition-colors"
              >
                GitHub
              </a>
              <a
                href="mailto:hello@invox.app"
                className="text-[#8C8780] hover:text-[#F5F4F0] transition-colors"
              >
                hello@invox.app
              </a>
            </div>
          </div>
        </div>
      </footer>
    </div>
  )
}
