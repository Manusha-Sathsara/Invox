import { useEffect, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { AlertCircle, Check, Loader2 } from 'lucide-react'
import { asgardeoConfig } from '../config/asgardeoConfig'
import { ADMIN_AUTO_ELEVATE_KEY, useApp } from '../context/AppContext'
import { InvoxLogo } from './InvoxLogo'
import { Button } from './UiPrimitives'
import { AmbientBackdrop } from './motion/AmbientBackdrop'
import { HeroEclipseShader } from './motion/HeroEclipseShader'

const STEPS = [
  'Verifying your account',
  'Loading your workspaces',
  'Opening your dashboard',
]

// Shares a single in-flight OAuth code exchange across React 18 StrictMode double-mounts
// so the single-use code is only sent once AND the surviving mounted effect completes navigation.
const codeExchangeCache = new Map<string, Promise<{ access_token: string; id_token?: string }>>()

function exchangeAuthorizationCode(
  code: string,
  returnedState: string | null
): Promise<{ access_token: string; id_token?: string }> {
  const existing = codeExchangeCache.get(code)
  if (existing) return existing

  const expectedState = sessionStorage.getItem('oauth_state')
  if (!expectedState || !returnedState || returnedState !== expectedState) {
    sessionStorage.removeItem('oauth_state')
    sessionStorage.removeItem('pkce_verifier')
    return Promise.reject(
      new Error('Sign-in security verification failed (state mismatch). Please try signing in again.')
    )
  }

  const verifier = sessionStorage.getItem('pkce_verifier') || ''
  const body = new URLSearchParams({
    grant_type: 'authorization_code',
    client_id: asgardeoConfig.clientId,
    code,
    redirect_uri: asgardeoConfig.afterSignInUrl,
  })
  if (verifier) body.set('code_verifier', verifier)

  const promise = fetch(`${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oauth2/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  }).then(async (tokenRes) => {
    const tokenData = await tokenRes.json().catch(() => ({}))
    if (!tokenRes.ok || !tokenData.access_token) {
      throw new Error(tokenData.error_description || 'Could not complete sign-in.')
    }
    return tokenData as { access_token: string; id_token?: string }
  })

  codeExchangeCache.set(code, promise)
  return promise
}

export function AuthCallback() {
  const [searchParams] = useSearchParams()
  const navigate = useNavigate()
  const { completeSignIn, startAdminSignIn } = useApp()
  const [stepIdx, setStepIdx] = useState(0)
  const [errorMsg, setErrorMsg] = useState<string | null>(null)

  useEffect(() => {
    let active = true

    async function run() {
      try {
        const err = searchParams.get('error')
        const errDesc = searchParams.get('error_description')
        if (err) throw new Error(errDesc || err)

        const code = searchParams.get('code')
        if (!code) throw new Error('Sign-in response was incomplete. Please try again.')

        if (active) setStepIdx(0)
        const tokenData = await exchangeAuthorizationCode(code, searchParams.get('state'))

        if (!active) return
        setStepIdx(1)
        const { workspaces, pendingInvites, identity } = await completeSignIn({
          accessToken: tokenData.access_token,
          idToken: tokenData.id_token,
        })
        sessionStorage.removeItem('pkce_verifier')
        sessionStorage.removeItem('oauth_state')
        codeExchangeCache.delete(code)

        if (!active) return
        setStepIdx(2)

        // Read & clear post-login redirect immediately; strictly allowlist '/admin'.
        const postLoginRedirect = sessionStorage.getItem('invox_post_login_redirect')
        sessionStorage.removeItem('invox_post_login_redirect')

        // Fail closed on transient /tenants/me failures instead of misrouting an operator into /register.
        if (!identity) {
          throw new Error('Could not verify your account profile. Please try signing in again.')
        }

        // Strict operator routing: Platform Super Admins go directly to /admin (never customer workspaces).
        if (identity.superAdminEligible) {
          sessionStorage.removeItem('invox_pending_invite_token')
          if (identity.superAdminActive) {
            sessionStorage.removeItem(ADMIN_AUTO_ELEVATE_KEY)
            navigate('/admin', { replace: true })
            return
          }
          // 1-shot silent SSO scope elevation via active Asgardeo session; anti-loop guard stops infinite bounces.
          if (sessionStorage.getItem(ADMIN_AUTO_ELEVATE_KEY) !== '1') {
            sessionStorage.setItem(ADMIN_AUTO_ELEVATE_KEY, '1')
            await startAdminSignIn()
            return
          }
          navigate('/admin', { replace: true })
          return
        }

        if (postLoginRedirect === '/admin') {
          navigate('/admin', { replace: true })
          return
        }

        const pendingInviteToken = sessionStorage.getItem('invox_pending_invite_token')
        if (pendingInviteToken) {
          navigate(`/invite?token=${encodeURIComponent(pendingInviteToken)}`, { replace: true })
          return
        }

        if (workspaces.length > 0) {
          navigate(`/${workspaces[0].slug}/dashboard`, { replace: true })
        } else if (pendingInvites.length > 0) {
          navigate('/invite', { replace: true })
        } else {
          navigate('/register', { replace: true })
        }
      } catch (err: any) {
        if (active) {
          sessionStorage.removeItem('invox_post_login_redirect')
          setErrorMsg(err?.message || 'Sign-in could not be completed.')
        }
      }
    }

    run()
    return () => {
      active = false
    }
  }, [])

  return (
    <div className="dark relative min-h-screen flex items-center justify-center bg-[#070709] text-[#F5F4F0] px-4 overflow-hidden">
      <AmbientBackdrop polarity="dark" intensity="expressive" />
      <HeroEclipseShader variant="center" className="opacity-55" />

      <div className="relative z-10 w-full max-w-sm invox-card-rim rounded-[20px] border border-white/[0.12] bg-[#101014]/92 backdrop-blur-xl p-8 text-center space-y-6 shadow-[0_28px_72px_rgba(0,0,0,0.6)]">
        <div className="flex justify-center">
          <InvoxLogo />
        </div>

        {errorMsg ? (
          <>
            <div className="w-11 h-11 rounded-[12px] bg-[#E55858]/15 border border-[#E55858]/30 text-[#E55858] flex items-center justify-center mx-auto">
              <AlertCircle size={19} strokeWidth={1.5} />
            </div>
            <div className="space-y-1.5">
              <h1 className="text-[18px] font-medium text-[#F5F4F0]">Sign-in could not finish</h1>
              <p className="text-[13px] text-[#A19D96]">{errorMsg}</p>
            </div>
            <div className="flex flex-col gap-2">
              <Button variant="accent" className="w-full rounded-full" onClick={() => navigate('/login')}>
                Try signing in again
              </Button>
              <Button variant="ghost" className="w-full rounded-full" onClick={() => navigate('/')}>
                Return home
              </Button>
            </div>
          </>
        ) : (
          <div className="space-y-4">
            <h1 className="text-[18px] font-medium text-[#F5F4F0]">Signing you in</h1>
            <ol className="text-left space-y-2.5 pt-2">
              {STEPS.map((label, idx) => {
                const done = idx < stepIdx
                const current = idx === stepIdx
                return (
                  <li
                    key={label}
                    className={`flex items-center gap-3 text-[13px] transition-opacity duration-200 ${
                      done || current ? 'opacity-100' : 'opacity-40'
                    }`}
                  >
                    <span
                      className={`w-5 h-5 rounded-full flex items-center justify-center shrink-0 ${
                        done
                          ? 'bg-[#3CC481]/15 text-[#3CC481]'
                          : current
                            ? 'bg-[#FF6B00]/15 text-[#FF6B00]'
                            : 'bg-white/[0.06] text-[#726E68]'
                      }`}
                    >
                      {done ? (
                        <Check size={12} strokeWidth={2.2} />
                      ) : current ? (
                        <Loader2 size={12} className="animate-spin" />
                      ) : (
                        <span className="w-1.5 h-1.5 rounded-full bg-current" />
                      )}
                    </span>
                    <span className={current ? 'text-[#F5F4F0] font-medium' : 'text-[#A19D96]'}>
                      {label}
                    </span>
                  </li>
                )
              })}
            </ol>
          </div>
        )}
      </div>
    </div>
  )
}
