import { useEffect } from 'react'
import { useNavigate } from 'react-router'
import { ShieldCheck } from 'lucide-react'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'

export function LoginPage() {
  const { startSignIn, isAuthenticated, currentWorkspace, authLoading } = useApp()
  const navigate = useNavigate()

  useEffect(() => {
    if (isAuthenticated) {
      navigate(currentWorkspace ? `/${currentWorkspace.slug}/dashboard` : '/register', { replace: true })
    }
  }, [isAuthenticated, currentWorkspace, navigate])

  return (
    <div className="min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4">
      <div className="w-full max-w-sm rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] p-8 space-y-6">
        <div className="flex justify-center">
          <InvoxLogo />
        </div>
        <div className="text-center space-y-1">
          <h1 className="text-[20px] font-medium text-[var(--text-primary)]">Sign in to Invox</h1>
          <p className="text-[13px] text-[var(--text-secondary)]">
            Authentication is handled by Asgardeo OIDC with PKCE.
          </p>
        </div>
        <Button
          variant="accent"
          size="lg"
          className="w-full"
          disabled={authLoading}
          onClick={startSignIn}
        >
          {authLoading ? 'Redirecting…' : 'Continue with Asgardeo'}
        </Button>
        <div className="flex items-center justify-center gap-1.5 text-[12px] text-[var(--text-muted)]">
          <ShieldCheck size={14} strokeWidth={1.5} className="text-[var(--positive)]" />
          <span>No secrets stored in browser</span>
        </div>
      </div>
    </div>
  )
}
