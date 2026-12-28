import { useEffect, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { AlertCircle, Loader2, ShieldCheck } from 'lucide-react'
import { asgardeoConfig } from '../config/asgardeoConfig'
import { useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'

export function AuthCallback() {
  const [searchParams] = useSearchParams()
  const navigate = useNavigate()
  const { completeSignIn, refreshWorkspaces } = useApp()
  const [status, setStatus] = useState('Verifying authorization code')
  const [errorMsg, setErrorMsg] = useState<string | null>(null)

  useEffect(() => {
    let active = true

    async function run() {
      try {
        const err = searchParams.get('error')
        const errDesc = searchParams.get('error_description')
        if (err) throw new Error(errDesc || err)

        const code = searchParams.get('code')
        if (!code) throw new Error('Missing authorization code from Asgardeo.')

        const verifier = sessionStorage.getItem('pkce_verifier') || ''
        const body = new URLSearchParams({
          grant_type: 'authorization_code',
          client_id: asgardeoConfig.clientId,
          code,
          redirect_uri: asgardeoConfig.afterSignInUrl,
        })
        if (verifier) body.set('code_verifier', verifier)

        if (active) setStatus('Exchanging PKCE token')
        const tokenRes = await fetch(`${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oauth2/token`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: body.toString(),
        })
        const tokenData = await tokenRes.json().catch(() => ({}))
        if (!tokenRes.ok || !tokenData.access_token) {
          throw new Error(tokenData.error_description || 'Token exchange failed.')
        }

        if (active) setStatus('Resolving workspaces')
        await completeSignIn({
          accessToken: tokenData.access_token,
          idToken: tokenData.id_token,
        })
        const workspaces = await refreshWorkspaces()
        sessionStorage.removeItem('pkce_verifier')

        if (!active) return
        if (workspaces.length > 0) {
          navigate(`/${workspaces[0].slug}/dashboard`, { replace: true })
        } else {
          navigate('/register', { replace: true })
        }
      } catch (err: any) {
        if (active) setErrorMsg(err?.message || 'Sign-in could not be completed.')
      }
    }

    run()
    return () => {
      active = false
    }
  }, [])

  return (
    <div className="min-h-screen flex items-center justify-center bg-[var(--bg-canvas)] px-4">
      <div className="w-full max-w-sm rounded-[16px] border border-[var(--hairline-strong)] bg-[var(--bg-surface)] p-8 text-center space-y-5">
        <div className="flex justify-center">
          <InvoxLogo />
        </div>
        {errorMsg ? (
          <>
            <div className="w-10 h-10 rounded-[10px] bg-[var(--negative-soft)] text-[var(--negative)] flex items-center justify-center mx-auto">
              <AlertCircle size={18} strokeWidth={1.5} />
            </div>
            <div className="space-y-1">
              <h1 className="text-[17px] font-medium text-[var(--text-primary)]">Sign-in failed</h1>
              <p className="text-[13px] text-[var(--text-secondary)]">{errorMsg}</p>
            </div>
            <Button variant="primary" className="w-full" onClick={() => navigate('/')}>
              Back to home
            </Button>
          </>
        ) : (
          <>
            <div className="inline-flex items-center gap-2 text-[13px] text-[var(--text-primary)]">
              <Loader2 size={15} className="animate-spin text-[var(--accent)]" />
              <span>{status}</span>
            </div>
            <div className="flex items-center justify-center gap-1.5 text-[12px] text-[var(--text-muted)]">
              <ShieldCheck size={14} strokeWidth={1.5} className="text-[var(--positive)]" />
              <span>OIDC PKCE verified</span>
            </div>
          </>
        )}
      </div>
    </div>
  )
}
