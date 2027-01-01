import { useEffect } from 'react'
import { Link, useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { ArrowLeft, ArrowRight, ShieldCheck } from 'lucide-react'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { HeroEclipseShader } from './motion/HeroEclipseShader'
import { ElectricTraceCanvas, type ElectricWireSpec } from './motion/ElectricTrace'
import { SpotlightCard } from './motion/SpotlightCard'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

const LOGIN_WIRE: ElectricWireSpec[] = [
  {
    id: 'login-accent-line',
    d: 'M 0 24 C 110 24, 160 8, 280 24 C 370 36, 440 24, 520 24',
    duration: 3.4,
    delay: 0.2,
    length: 540,
    active: true,
  },
]

export function LoginPage() {
  const {
    startSignIn,
    isAuthenticated,
    identityChecked,
    superAdminEligible,
    currentWorkspace,
    pendingInvites,
    authLoading,
  } = useApp()
  const navigate = useNavigate()

  useEffect(() => {
    if (!isAuthenticated || !identityChecked) return
    if (superAdminEligible) {
      navigate('/admin', { replace: true })
    } else if (currentWorkspace) {
      navigate(`/${currentWorkspace.slug}/dashboard`, { replace: true })
    } else if (pendingInvites.length > 0) {
      navigate('/invite', { replace: true })
    } else {
      navigate('/register', { replace: true })
    }
  }, [isAuthenticated, identityChecked, superAdminEligible, currentWorkspace, pendingInvites.length, navigate])

  return (
    <div className="dark relative min-h-screen bg-[#070709] text-[#F5F4F0] grid grid-cols-1 lg:grid-cols-12 overflow-hidden">
      {/* Left atmospheric studio panel (Comp D) */}
      <div className="relative hidden lg:flex lg:col-span-6 flex-col justify-between p-10 xl:p-14 border-r border-white/[0.08] overflow-hidden">
        <AmbientBackdrop polarity="dark" intensity="expressive" />

        {/* Breathing volumetric burnt-amber eclipse rising from bottom edge */}
        <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[280px]">
          <HeroEclipseShader variant="corner" />
        </div>

        <div className="relative z-10 flex items-center justify-between">
          <Link to="/" className="text-[#F5F4F0]">
            <InvoxLogo />
          </Link>
          <Link
            to="/"
            className="inline-flex items-center gap-1.5 text-[13px] text-[#A19D96] hover:text-[#F5F4F0] transition-colors"
          >
            <ArrowLeft size={14} strokeWidth={1.5} />
            Back to homepage
          </Link>
        </div>

        <motion.div
          initial={{ opacity: 0, y: 14 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
          className="relative z-10 max-w-[460px] my-auto"
        >
          <h1 className="text-[42px] xl:text-[50px] leading-[1.06] tracking-[-0.03em] font-medium text-[#F5F4F0]">
            Welcome back to
            <span className="block font-editorial-serif text-[50px] xl:text-[58px] leading-[1.04] text-[#D8D4CE] mt-1">
              calmer billing.
            </span>
          </h1>

          {/* Floating live invoice preview pill with electric amber trace */}
          <div className="mt-8 relative">
            <div className="inline-flex items-center gap-3.5 px-4 py-2.5 rounded-full border border-white/[0.12] bg-[#111115]/90 backdrop-blur-md shadow-[0_14px_36px_rgba(0,0,0,0.45)]">
              <span className="w-2 h-2 rounded-full bg-[#FF6B00] shadow-[0_0_8px_#FF6B00]" />
              <span className="font-mono-tabular text-[12px] text-[#F5F4F0]">INV-2026-0041</span>
              <span className="text-[12px] text-[#3CC481]">Paid</span>
              <span className="font-mono-tabular text-[13px] font-medium text-[#F5F4F0] pl-1 border-l border-white/[0.12]">
                $12,400
              </span>
            </div>
            <div className="mt-5 h-10 w-full max-w-[380px] opacity-80">
              <ElectricTraceCanvas viewBox="0 0 520 48" wires={LOGIN_WIRE} polarity="dark" className="w-full h-full" />
            </div>
          </div>

          <p className="mt-6 font-mono-tabular text-[12px] text-[#8C8780]">
            Isolated workspaces · Instant branded PDFs · Live payment tracking
          </p>
        </motion.div>

        <div className="h-6" aria-hidden="true" />
      </div>

      {/* Right focused sign-in panel */}
      <div className="relative lg:col-span-6 flex flex-col justify-between p-6 sm:p-10 xl:p-14">
        <AmbientBackdrop polarity="dark" intensity="subtle" />

        {/* Mobile header + subtle breathing amber corona */}
        <div
          aria-hidden="true"
          className="lg:hidden invox-animate-eclipse pointer-events-none absolute inset-x-0 -top-24 h-64"
          style={{
            background:
              'radial-gradient(ellipse 75% 65% at 50% 20%, rgba(255,107,0,0.28), transparent 72%)',
          }}
        />
        <div className="relative z-10 flex lg:hidden items-center justify-between">
          <Link to="/" className="text-[#F5F4F0]">
            <InvoxLogo />
          </Link>
          <Link
            to="/"
            className="inline-flex items-center gap-1.5 text-[13px] text-[#A19D96] hover:text-[#F5F4F0]"
          >
            <ArrowLeft size={14} strokeWidth={1.5} />
            Home
          </Link>
        </div>

        <motion.div
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
          className="relative z-10 w-full max-w-[420px] mx-auto my-auto py-12"
        >
          <SpotlightCard className="rounded-[20px] border border-white/[0.1] bg-[#101014]/92 backdrop-blur-xl p-8 sm:p-9 shadow-[0_28px_72px_rgba(0,0,0,0.55)] space-y-6">
            <div className="space-y-2">
              <h2 className="text-[26px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
                Sign in to Invox
              </h2>
              <p className="text-[14px] leading-[1.55] text-[#A19D96]">
                Access all your business workspaces with one secure sign-in.
              </p>
            </div>

            <Button
              variant="accent"
              size="lg"
              className="w-full rounded-full shadow-[0_10px_28px_rgba(255,107,0,0.28)]"
              disabled={authLoading}
              onClick={startSignIn}
            >
              {authLoading ? 'Opening sign-in…' : 'Continue to Sign In'}
              {!authLoading && <ArrowRight size={15} strokeWidth={1.75} />}
            </Button>

            <div className="flex items-center justify-center gap-2 pt-1 text-[12px] text-[#8C8780]">
              <ShieldCheck size={14} strokeWidth={1.5} className="text-[#3CC481]" />
              <span>Enterprise security powered by WSO2</span>
            </div>

            <div className="pt-5 border-t border-white/[0.08] text-center text-[13px] text-[#A19D96]">
              New to Invox?{' '}
              <Link
                to="/register"
                className="text-[#F5F4F0] hover:text-[#FF6B00] font-medium transition-colors"
              >
                Set up a workspace
              </Link>
            </div>
          </SpotlightCard>
        </motion.div>

        <div className="relative z-10 text-center lg:text-right text-[12px] text-[#726E68]">
          Invox Billing Platform
        </div>
      </div>
    </div>
  )
}
