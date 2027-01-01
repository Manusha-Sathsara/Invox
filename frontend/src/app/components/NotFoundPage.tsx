import { Link, useNavigate } from 'react-router'
import { motion } from 'motion/react'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { HeroEclipseShader } from './motion/HeroEclipseShader'
import { DURATION, EASE_OUT_EXPO } from '../lib/motion'

/**
 * Atmospheric 404 Not Found screen (Comp D right panel).
 * Framed with crisp corner registration brackets, living architectural backdrop,
 * and oversized editorial 404 backlit by the breathing burnt-amber eclipse ring.
 */
export function NotFoundPage() {
  const { isAuthenticated, superAdminEligible, currentWorkspace } = useApp()
  const navigate = useNavigate()

  const dashboardHref =
    isAuthenticated && superAdminEligible
      ? '/admin'
      : isAuthenticated && currentWorkspace
        ? `/${currentWorkspace.slug}/dashboard`
        : isAuthenticated
          ? '/register'
          : '/login'

  return (
    <div className="dark relative min-h-screen flex flex-col justify-between bg-[#070709] text-[#F5F4F0] p-6 sm:p-10 overflow-hidden">
      <AmbientBackdrop polarity="dark" intensity="expressive" />

      {/* Centered breathing burnt-amber eclipse ring backlighting the 404 numeral */}
      <HeroEclipseShader variant="center" />

      {/* Subtle architectural corner registration ticks (cleanly offset from header) */}
      <span aria-hidden="true" className="hidden sm:block pointer-events-none fixed top-6 left-6 w-4 h-4 border-t border-l border-white/20" />
      <span aria-hidden="true" className="hidden sm:block pointer-events-none fixed top-6 right-6 w-4 h-4 border-t border-r border-white/20" />
      <span aria-hidden="true" className="hidden sm:block pointer-events-none fixed bottom-6 left-6 w-4 h-4 border-b border-l border-white/20" />
      <span aria-hidden="true" className="hidden sm:block pointer-events-none fixed bottom-6 right-6 w-4 h-4 border-b border-r border-white/20" />

      <header className="relative z-10 max-w-[1200px] w-full mx-auto px-4 flex items-center justify-between">
        <Link to="/" className="text-[#F5F4F0]">
          <InvoxLogo />
        </Link>
        <span className="font-mono-tabular text-[12px] text-[#726E68]">Status 404</span>
      </header>

      <motion.main
        initial={{ opacity: 0, y: 12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: DURATION.enter, ease: EASE_OUT_EXPO }}
        className="relative z-10 max-w-[520px] mx-auto text-center my-auto py-16"
      >
        <p className="font-editorial-serif not-italic text-[110px] sm:text-[148px] leading-none tracking-[-0.04em] text-[#F5F4F0]/92 select-none">
          404
        </p>
        <h1 className="mt-4 text-[26px] sm:text-[32px] tracking-[-0.025em] font-medium text-[#F5F4F0]">
          This page isn&apos;t in your ledger
        </h1>
        <p className="mt-2.5 text-[14px] sm:text-[15px] text-[#A19D96]">
          Check the workspace link or head back to your overview.
        </p>

        <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
          <Button
            variant="accent"
            size="lg"
            className="rounded-full px-6 shadow-[0_10px_28px_rgba(255,107,0,0.28)]"
            onClick={() => navigate(dashboardHref)}
          >
            {isAuthenticated
              ? superAdminEligible
                ? 'Open Platform Admin'
                : 'Back to Dashboard'
              : 'Sign in'}
          </Button>
          <Button
            variant="secondary"
            size="lg"
            className="rounded-full px-6"
            onClick={() => navigate('/')}
          >
            Go Home
          </Button>
        </div>
      </motion.main>

      <footer className="relative z-10 text-center font-mono-tabular text-[12px] text-[#726E68]">
        Invox · Powered by WSO2
      </footer>
    </div>
  )
}
