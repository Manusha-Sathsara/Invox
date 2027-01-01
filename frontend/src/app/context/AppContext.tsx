import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import { useAsgardeo } from '@asgardeo/react'
import { ADMIN_ELEVATION_SCOPES, asgardeoConfig } from '../config/asgardeoConfig'
import { configureApiAuth } from '../services/apiClient'
import { tenantApi } from '../services/invoxApi'
import { createPkceChallenge, generateOAuthState, parseJwt } from '../utils/pkce'
import { initialsOf } from '../lib/format'
import {
  roleHasPermission,
  type AppUser,
  type IdentityProfile,
  type InvitationResponse,
  type InvoxPermission,
  type WorkspaceRole,
  type WorkspaceSummary,
} from '../types'

export const ADMIN_AUTO_ELEVATE_KEY = 'invox_admin_auto_elevate_attempted'

export interface CompleteSignInResult {
  workspaces: WorkspaceSummary[]
  pendingInvites: InvitationResponse[]
  identity: IdentityProfile | null
}

interface AppContextValue {
  isDark: boolean
  toggleDark: () => void
  setDark: (dark: boolean) => void
  isAuthenticated: boolean
  authLoading: boolean
  identityChecked: boolean
  identityError: boolean
  superAdminEligible: boolean
  superAdminActive: boolean
  resetAdminElevation: () => void
  isCurrentWorkspaceSuspended: boolean
  suspendedWorkspaceNotice: string | null
  clearSuspendedWorkspaceNotice: () => void
  currentUser: AppUser | null
  workspaces: WorkspaceSummary[]
  workspacesLoading: boolean
  gatewayOffline: boolean
  currentWorkspace: WorkspaceSummary | null
  currentRole: WorkspaceRole | null
  pendingInvites: InvitationResponse[]
  commandPaletteOpen: boolean
  setCommandPaletteOpen: (open: boolean) => void
  can: (permission: InvoxPermission) => boolean
  startSignIn: () => Promise<void>
  startAdminSignIn: () => Promise<void>
  completeSignIn: (payload: { accessToken: string; idToken?: string }) => Promise<CompleteSignInResult>
  signOut: () => void
  refreshIdentity: () => Promise<IdentityProfile | null>
  refreshWorkspaces: () => Promise<WorkspaceSummary[]>
  refreshPendingInvites: () => Promise<InvitationResponse[]>
  selectWorkspace: (slug: string) => Promise<boolean>
}

const AppContext = createContext<AppContextValue>(null!)

const AUTH_FLAG_KEY = 'invox_auth'
const ACCESS_TOKEN_KEY = 'invox_token'
const ID_TOKEN_KEY = 'invox_id_token'
const USER_KEY = 'invox_user'
const WS_TOKEN_KEY = 'invox_workspace_token'
const WS_EXP_KEY = 'invox_workspace_token_exp'
const WS_SLUG_KEY = 'invox_workspace_slug'
const THEME_KEY = 'invox_theme'
const AUTH_SYNC_CHANNEL = 'invox-auth-sync'

function clearStoredAuth() {
  sessionStorage.removeItem(AUTH_FLAG_KEY)
  sessionStorage.removeItem(ACCESS_TOKEN_KEY)
  sessionStorage.removeItem(ID_TOKEN_KEY)
  sessionStorage.removeItem(USER_KEY)
  sessionStorage.removeItem(WS_TOKEN_KEY)
  sessionStorage.removeItem(WS_EXP_KEY)
  sessionStorage.removeItem(WS_SLUG_KEY)
  sessionStorage.removeItem('oauth_state')
  sessionStorage.removeItem('pkce_verifier')
  // Clean up any legacy localStorage auth keys from earlier builds
  localStorage.removeItem(AUTH_FLAG_KEY)
  localStorage.removeItem(ACCESS_TOKEN_KEY)
  localStorage.removeItem(ID_TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

function hasValidStoredSession(): boolean {
  if (sessionStorage.getItem(AUTH_FLAG_KEY) !== 'true') {
    // Purge legacy localStorage auth artifacts if present
    if (localStorage.getItem(ACCESS_TOKEN_KEY) || localStorage.getItem(AUTH_FLAG_KEY)) {
      clearStoredAuth()
    }
    return false
  }
  const token = sessionStorage.getItem(ACCESS_TOKEN_KEY)
  if (!token) {
    clearStoredAuth()
    return false
  }
  const claims = parseJwt(token)
  if (!claims) {
    clearStoredAuth()
    return false
  }
  if (typeof claims.exp === 'number' && claims.exp * 1000 <= Date.now() + 15_000) {
    clearStoredAuth()
    return false
  }
  return true
}

function userFromClaims(claims: Record<string, any>): AppUser {
  const email: string = claims.email || claims.preferred_username || claims.username || ''
  const nameFromClaims: string =
    claims.given_name
      ? `${claims.given_name} ${claims.family_name || ''}`.trim()
      : claims.name || ''
  const fallbackName = email.includes('@')
    ? email
        .split('@')[0]
        .replace(/[._-]+/g, ' ')
        .replace(/\b\w/g, (c) => c.toUpperCase())
    : 'Member'
  const name = nameFromClaims && !/^[0-9a-f-]{32,}$/i.test(nameFromClaims) ? nameFromClaims : fallbackName
  return {
    sub: String(claims.sub || email || 'user'),
    name,
    email,
    initials: initialsOf(name),
  }
}

export function AppProvider({ children }: { children: ReactNode }) {
  let asgardeo: any = null
  try {
    asgardeo = useAsgardeo()
  } catch {
    asgardeo = null
  }

  const [isDark, setIsDark] = useState(() => {
    const saved = localStorage.getItem(THEME_KEY)
    if (saved === 'dark') return true
    if (saved === 'light') return false
    return true
  })

  const [isAuthenticated, setIsAuthenticated] = useState(() => hasValidStoredSession())
  const [authLoading, setAuthLoading] = useState(false)
  const [identityChecked, setIdentityChecked] = useState(false)
  const [identityError, setIdentityError] = useState(false)
  const [superAdminEligible, setSuperAdminEligible] = useState(false)
  const [superAdminActive, setSuperAdminActive] = useState(false)
  const [suspendedWorkspaceNotice, setSuspendedWorkspaceNotice] = useState<string | null>(null)
  const [workspacesLoading, setWorkspacesLoading] = useState(false)
  const [gatewayOffline, setGatewayOffline] = useState(false)
  const [commandPaletteOpen, setCommandPaletteOpen] = useState(false)

  const clearSuspendedWorkspaceNotice = useCallback(() => {
    setSuspendedWorkspaceNotice(null)
  }, [])

  const [currentUser, setCurrentUser] = useState<AppUser | null>(() => {
    if (!hasValidStoredSession()) return null
    try {
      const raw = sessionStorage.getItem(USER_KEY)
      return raw ? (JSON.parse(raw) as AppUser) : null
    } catch {
      return null
    }
  })

  const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([])
  const workspacesRef = useRef<WorkspaceSummary[]>([])
  const [currentWorkspace, setCurrentWorkspace] = useState<WorkspaceSummary | null>(null)
  const [pendingInvites, setPendingInvites] = useState<InvitationResponse[]>([])
  const currentSlugRef = useRef<string | null>(sessionStorage.getItem(WS_SLUG_KEY))
  const suspendedSlugsRef = useRef<Set<string>>(new Set())
  const wsRefreshPromiseRef = useRef<Promise<string> | null>(null)
  const skipNextAuthEffectRef = useRef(false)
  const authChannelRef = useRef<BroadcastChannel | null>(null)

  // Same-origin tab-to-tab session sync via BroadcastChannel (tokens stay strictly in sessionStorage — never localStorage)
  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return
    const channel = new BroadcastChannel(AUTH_SYNC_CHANNEL)
    authChannelRef.current = channel

    channel.onmessage = (event: MessageEvent) => {
      const msg = event.data
      if (!msg || typeof msg !== 'object') return

      if (msg.type === 'INVOX_AUTH_PING') {
        if (!hasValidStoredSession()) return
        const accessToken = sessionStorage.getItem(ACCESS_TOKEN_KEY)
        if (!accessToken) return
        channel.postMessage({
          type: 'INVOX_AUTH_STATE',
          accessToken,
          idToken: sessionStorage.getItem(ID_TOKEN_KEY) || undefined,
          userRaw: sessionStorage.getItem(USER_KEY) || undefined,
        })
      } else if (msg.type === 'INVOX_AUTH_STATE') {
        if (hasValidStoredSession() || typeof msg.accessToken !== 'string' || !msg.accessToken) return
        const claims = parseJwt(msg.accessToken)
        if (!claims || (typeof claims.exp === 'number' && claims.exp * 1000 <= Date.now() + 15_000)) {
          return
        }
        sessionStorage.setItem(ACCESS_TOKEN_KEY, msg.accessToken)
        if (typeof msg.idToken === 'string' && msg.idToken) {
          sessionStorage.setItem(ID_TOKEN_KEY, msg.idToken)
        }
        sessionStorage.setItem(AUTH_FLAG_KEY, 'true')
        let syncedUser: AppUser | null = null
        if (typeof msg.userRaw === 'string') {
          try {
            syncedUser = JSON.parse(msg.userRaw) as AppUser
          } catch {
            syncedUser = null
          }
        }
        const resolvedUser = syncedUser || userFromClaims(parseJwt(msg.idToken || msg.accessToken) || claims)
        sessionStorage.setItem(USER_KEY, JSON.stringify(resolvedUser))
        setCurrentUser(resolvedUser)
        setIdentityChecked(false)
        setIsAuthenticated(true)
      } else if (msg.type === 'INVOX_AUTH_LOGOUT') {
        setIsAuthenticated(false)
        setCurrentUser(null)
        setSuperAdminEligible(false)
        setSuperAdminActive(false)
        setIdentityError(false)
        setSuspendedWorkspaceNotice(null)
        suspendedSlugsRef.current.clear()
        workspacesRef.current = []
        setWorkspaces([])
        setCurrentWorkspace(null)
        setPendingInvites([])
        currentSlugRef.current = null
        clearStoredAuth()
        sessionStorage.clear()
      }
    }

    if (!hasValidStoredSession()) {
      channel.postMessage({ type: 'INVOX_AUTH_PING' })
    }

    return () => {
      authChannelRef.current = null
      channel.close()
    }
  }, [])

  const setDark = useCallback((dark: boolean) => {
    setIsDark(dark)
    localStorage.setItem(THEME_KEY, dark ? 'dark' : 'light')
  }, [])

  const toggleDark = useCallback(() => {
    setIsDark((prev) => {
      const next = !prev
      localStorage.setItem(THEME_KEY, next ? 'dark' : 'light')
      return next
    })
  }, [])

  // Keyboard shortcut: Cmd/Ctrl + K opens global command palette
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setCommandPaletteOpen((open) => !open)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])

  const getAccessToken = useCallback(async (): Promise<string> => {
    // Prefer a valid, non-expired PKCE token in sessionStorage so SDK refresh cannot clobber an elevated admin token.
    const stored = sessionStorage.getItem(ACCESS_TOKEN_KEY) || ''
    if (stored) {
      const claims = parseJwt(stored)
      if (claims && (typeof claims.exp !== 'number' || claims.exp * 1000 > Date.now() + 15_000)) {
        return stored
      }
    }
    if (asgardeo && typeof asgardeo.getAccessToken === 'function') {
      try {
        const sdkToken = await asgardeo.getAccessToken()
        if (sdkToken) {
          sessionStorage.setItem(ACCESS_TOKEN_KEY, sdkToken)
          return sdkToken
        }
      } catch {
        // fall through to stored token
      }
    }
    return stored
  }, [asgardeo])

  const mintWorkspaceToken = useCallback(async (slug: string): Promise<string> => {
    const slugKey = slug.toLowerCase()
    if (suspendedSlugsRef.current.has(slugKey)) {
      sessionStorage.removeItem(WS_TOKEN_KEY)
      sessionStorage.removeItem(WS_EXP_KEY)
      setSuspendedWorkspaceNotice(
        `This workspace (${slug}) has been suspended by a platform administrator. Contact Invox support for assistance.`
      )
      return ''
    }
    if (wsRefreshPromiseRef.current) return wsRefreshPromiseRef.current
    const promise = (async () => {
      try {
        const res = await tenantApi.mintContextToken(slug)
        const expiresAt = Date.now() + Math.max(60, res.expiresIn - 45) * 1000
        sessionStorage.setItem(WS_TOKEN_KEY, res.token)
        sessionStorage.setItem(WS_EXP_KEY, String(expiresAt))
        sessionStorage.setItem(WS_SLUG_KEY, res.slug)
        currentSlugRef.current = res.slug
        suspendedSlugsRef.current.delete(slugKey)
        setSuspendedWorkspaceNotice(null)
        setCurrentWorkspace((prev) =>
          prev && prev.slug === res.slug
            ? { ...prev, role: res.role, currency: res.currency, membershipVersion: res.membershipVersion, status: 'ACTIVE' }
            : prev
        )
        return res.token
      } catch (err: any) {
        if (err?.errorCode === 'TENANT_SUSPENDED') {
          suspendedSlugsRef.current.add(slugKey)
          sessionStorage.removeItem(WS_TOKEN_KEY)
          sessionStorage.removeItem(WS_EXP_KEY)
          setCurrentWorkspace((prev) =>
            prev && prev.slug.toLowerCase() === slugKey ? { ...prev, status: 'SUSPENDED' } : prev
          )
          setSuspendedWorkspaceNotice(
            `This workspace (${slug}) has been suspended by a platform administrator. Contact Invox support for assistance.`
          )
        }
        return ''
      } finally {
        wsRefreshPromiseRef.current = null
      }
    })()
    wsRefreshPromiseRef.current = promise
    return promise
  }, [])

  const getWorkspaceToken = useCallback(async (): Promise<string> => {
    const slug = currentSlugRef.current
    if (slug && suspendedSlugsRef.current.has(slug.toLowerCase())) {
      return ''
    }
    const token = sessionStorage.getItem(WS_TOKEN_KEY) || ''
    const exp = Number(sessionStorage.getItem(WS_EXP_KEY) || '0')
    if (token && exp > Date.now()) {
      return token
    }
    if (slug) {
      return mintWorkspaceToken(slug)
    }
    return ''
  }, [mintWorkspaceToken])

  useEffect(() => {
    configureApiAuth({
      getAccessToken,
      getWorkspaceToken,
      refreshWorkspaceToken: async () => {
        const slug = currentSlugRef.current
        if (!slug) return ''
        sessionStorage.removeItem(WS_TOKEN_KEY)
        sessionStorage.removeItem(WS_EXP_KEY)
        return mintWorkspaceToken(slug)
      },
    })
  }, [getAccessToken, getWorkspaceToken, mintWorkspaceToken])

  const refreshIdentity = useCallback(async (): Promise<IdentityProfile | null> => {
    if (!sessionStorage.getItem(ACCESS_TOKEN_KEY)) {
      setSuperAdminEligible(false)
      setSuperAdminActive(false)
      setIdentityError(false)
      setIdentityChecked(true)
      return null
    }
    setIdentityError(false)
    try {
      const profile = await tenantApi.getMe()
      const eligible = Boolean(profile?.superAdminEligible)
      const active = Boolean(profile?.superAdminActive)
      setSuperAdminEligible(eligible)
      setSuperAdminActive(active)
      if (active) {
        sessionStorage.removeItem(ADMIN_AUTO_ELEVATE_KEY)
      }
      return profile
    } catch (err: any) {
      setSuperAdminEligible(false)
      setSuperAdminActive(false)
      if (err?.status === 401) {
        clearStoredAuth()
        currentSlugRef.current = null
        workspacesRef.current = []
        setIsAuthenticated(false)
        setCurrentUser(null)
        setWorkspaces([])
        setCurrentWorkspace(null)
        setPendingInvites([])
      } else {
        setIdentityError(true)
      }
      return null
    } finally {
      setIdentityChecked(true)
    }
  }, [])

  const resetAdminElevation = useCallback(() => {
    setSuperAdminActive(false)
    void refreshIdentity()
  }, [refreshIdentity])

  const refreshPendingInvites = useCallback(async (): Promise<InvitationResponse[]> => {
    if (!sessionStorage.getItem(ACCESS_TOKEN_KEY)) return []
    try {
      const list = await tenantApi.getMyInvitations()
      const safe = Array.isArray(list) ? list : []
      setPendingInvites(safe)
      return safe
    } catch {
      return []
    }
  }, [])

  const refreshWorkspaces = useCallback(async (): Promise<WorkspaceSummary[]> => {
    if (!sessionStorage.getItem(ACCESS_TOKEN_KEY)) {
      workspacesRef.current = []
      setWorkspaces([])
      setCurrentWorkspace(null)
      return []
    }
    setWorkspacesLoading(true)
    try {
      const list = await tenantApi.getMyWorkspaces()
      const safeList = Array.isArray(list) ? list : []
      workspacesRef.current = safeList
      setWorkspaces(safeList)
      setGatewayOffline(false)
      suspendedSlugsRef.current = new Set(
        safeList.filter((w) => w.status === 'SUSPENDED').map((w) => w.slug.toLowerCase())
      )
      if (safeList.length > 0) {
        const preferred =
          safeList.find((w) => w.slug === currentSlugRef.current) ||
          safeList.find((w) => w.status === 'ACTIVE') ||
          safeList[0]
        currentSlugRef.current = preferred.slug
        setCurrentWorkspace(preferred)
        if (preferred.status === 'SUSPENDED') {
          sessionStorage.removeItem(WS_TOKEN_KEY)
          sessionStorage.removeItem(WS_EXP_KEY)
          setSuspendedWorkspaceNotice(
            `This workspace (${preferred.name}) has been suspended by a platform administrator. Contact Invox support for assistance.`
          )
        } else {
          await mintWorkspaceToken(preferred.slug)
        }
      } else {
        setCurrentWorkspace(null)
      }
      return safeList
    } catch (err: any) {
      if (err?.status === 0) {
        setGatewayOffline(true)
      } else if (err?.status === 401) {
        // Access token expired or rejected by Gateway — clear stale session cleanly
        clearStoredAuth()
        currentSlugRef.current = null
        workspacesRef.current = []
        setIsAuthenticated(false)
        setCurrentUser(null)
        setWorkspaces([])
        setCurrentWorkspace(null)
        setPendingInvites([])
      }
      return []
    } finally {
      setWorkspacesLoading(false)
    }
  }, [mintWorkspaceToken])

  const selectWorkspace = useCallback(
    async (slug: string): Promise<boolean> => {
      const target = workspacesRef.current.find(
        (w) => w.slug.toLowerCase() === slug.toLowerCase()
      )
      if (!target) return false
      sessionStorage.removeItem(WS_TOKEN_KEY)
      sessionStorage.removeItem(WS_EXP_KEY)
      currentSlugRef.current = target.slug
      setCurrentWorkspace(target)
      if (target.status === 'SUSPENDED' || suspendedSlugsRef.current.has(target.slug.toLowerCase())) {
        setSuspendedWorkspaceNotice(
          `This workspace (${target.name}) has been suspended by a platform administrator. Contact Invox support for assistance.`
        )
        return false
      }
      setSuspendedWorkspaceNotice(null)
      const token = await mintWorkspaceToken(target.slug)
      return Boolean(token)
    },
    [mintWorkspaceToken]
  )

  useEffect(() => {
    if (!isAuthenticated) {
      skipNextAuthEffectRef.current = false
      setSuperAdminEligible(false)
      setSuperAdminActive(false)
      setIdentityChecked(true)
      return
    }
    if (skipNextAuthEffectRef.current) {
      skipNextAuthEffectRef.current = false
      return
    }
    let cancelled = false
    setIdentityChecked(false)
    void refreshIdentity().then((profile) => {
      if (cancelled) return
      if (!profile || profile.superAdminEligible) {
        workspacesRef.current = []
        currentSlugRef.current = null
        setWorkspaces([])
        setCurrentWorkspace(null)
        setPendingInvites([])
        return
      }
      void refreshWorkspaces()
      void refreshPendingInvites()
    })
    return () => {
      cancelled = true
    }
  }, [isAuthenticated, refreshIdentity, refreshWorkspaces, refreshPendingInvites])

  // Sync if Asgardeo SDK session is active AND no valid PKCE session is already stored
  useEffect(() => {
    if (!asgardeo?.isSignedIn || hasValidStoredSession()) return
    let cancelled = false
    Promise.resolve(asgardeo.getAccessToken?.())
      .then(async (token: any) => {
        if (cancelled || typeof token !== 'string' || !token) return
        const claims = parseJwt(token)
        if (!claims || (typeof claims.exp === 'number' && claims.exp * 1000 <= Date.now() + 15_000)) {
          return
        }
        sessionStorage.setItem(ACCESS_TOKEN_KEY, token)
        sessionStorage.setItem(AUTH_FLAG_KEY, 'true')
        const idClaims = (await asgardeo.getDecodedIdToken?.().catch(() => null)) || claims
        if (cancelled) return
        const user = userFromClaims(idClaims)
        setCurrentUser(user)
        sessionStorage.setItem(USER_KEY, JSON.stringify(user))
        setIsAuthenticated(true)
      })
      .catch(() => {})
    return () => {
      cancelled = true
    }
  }, [asgardeo])

  const startSignIn = useCallback(async () => {
    setAuthLoading(true)
    try {
      const { verifier, challenge } = await createPkceChallenge()
      const state = generateOAuthState()
      sessionStorage.setItem('pkce_verifier', verifier)
      sessionStorage.setItem('oauth_state', state)
      sessionStorage.removeItem('invox_post_login_redirect')
      sessionStorage.removeItem(ADMIN_AUTO_ELEVATE_KEY)
      const params = new URLSearchParams({
        client_id: asgardeoConfig.clientId,
        response_type: 'code',
        scope: asgardeoConfig.scope.join(' '),
        redirect_uri: asgardeoConfig.afterSignInUrl,
        code_challenge: challenge,
        code_challenge_method: 'S256',
        state,
      })
      window.location.href = `${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oauth2/authorize?${params.toString()}`
    } finally {
      setAuthLoading(false)
    }
  }, [])

  const startAdminSignIn = useCallback(async () => {
    setAuthLoading(true)
    try {
      const { verifier, challenge } = await createPkceChallenge()
      const state = generateOAuthState()
      sessionStorage.setItem('pkce_verifier', verifier)
      sessionStorage.setItem('oauth_state', state)
      sessionStorage.setItem('invox_post_login_redirect', '/admin')
      const params = new URLSearchParams({
        client_id: asgardeoConfig.clientId,
        response_type: 'code',
        scope: ADMIN_ELEVATION_SCOPES.join(' '),
        redirect_uri: asgardeoConfig.afterSignInUrl,
        code_challenge: challenge,
        code_challenge_method: 'S256',
        state,
      })
      window.location.href = `${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oauth2/authorize?${params.toString()}`
    } finally {
      setAuthLoading(false)
    }
  }, [])

  const completeSignIn = useCallback(
    async ({ accessToken, idToken }: { accessToken: string; idToken?: string }): Promise<CompleteSignInResult> => {
      // Clear any prior account's workspace token/slug before binding the newly authenticated identity
      const previousRawUser = sessionStorage.getItem(USER_KEY)
      let previousSub: string | null = null
      if (previousRawUser) {
        try {
          previousSub = (JSON.parse(previousRawUser) as AppUser)?.sub || null
        } catch {
          previousSub = null
        }
      }
      sessionStorage.removeItem(WS_TOKEN_KEY)
      sessionStorage.removeItem(WS_EXP_KEY)
      sessionStorage.removeItem(WS_SLUG_KEY)
      currentSlugRef.current = null
      suspendedSlugsRef.current.clear()

      sessionStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
      if (idToken) sessionStorage.setItem(ID_TOKEN_KEY, idToken)
      sessionStorage.setItem(AUTH_FLAG_KEY, 'true')
      const claims = parseJwt(idToken || accessToken) || {}
      const user = userFromClaims(claims)
      if (previousSub && previousSub !== user.sub) {
        sessionStorage.removeItem('invox_pending_invite_token')
      }
      sessionStorage.setItem(USER_KEY, JSON.stringify(user))
      setCurrentUser(user)
      setIdentityChecked(false)
      skipNextAuthEffectRef.current = true
      setIsAuthenticated(true)
      authChannelRef.current?.postMessage({
        type: 'INVOX_AUTH_STATE',
        accessToken,
        idToken,
        userRaw: JSON.stringify(user),
      })

      const identity = await refreshIdentity()
      if (!identity || identity.superAdminEligible) {
        if (identity?.superAdminEligible) {
          sessionStorage.removeItem('invox_pending_invite_token')
        }
        workspacesRef.current = []
        currentSlugRef.current = null
        setWorkspaces([])
        setCurrentWorkspace(null)
        setPendingInvites([])
        return { workspaces: [], pendingInvites: [], identity }
      }

      const [loadedWorkspaces, loadedInvites] = await Promise.all([
        refreshWorkspaces(),
        refreshPendingInvites(),
      ])
      return { workspaces: loadedWorkspaces, pendingInvites: loadedInvites, identity }
    },
    [refreshWorkspaces, refreshPendingInvites, refreshIdentity]
  )

  const signOut = useCallback(() => {
    const idTokenHint = sessionStorage.getItem(ID_TOKEN_KEY)
    setIsAuthenticated(false)
    setCurrentUser(null)
    setSuperAdminEligible(false)
    setSuperAdminActive(false)
    setIdentityError(false)
    setSuspendedWorkspaceNotice(null)
    suspendedSlugsRef.current.clear()
    setWorkspaces([])
    setCurrentWorkspace(null)
    setPendingInvites([])
    currentSlugRef.current = null
    clearStoredAuth()
    sessionStorage.clear()
    authChannelRef.current?.postMessage({ type: 'INVOX_AUTH_LOGOUT' })
    if (idTokenHint) {
      const logoutParams = new URLSearchParams({
        id_token_hint: idTokenHint,
        post_logout_redirect_uri: asgardeoConfig.afterSignOutUrl,
      })
      window.location.href = `${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oidc/logout?${logoutParams.toString()}`
      return
    }
    window.location.href = '/'
  }, [])

  const currentRole = currentWorkspace?.role ?? null
  const isCurrentWorkspaceSuspended = Boolean(
    currentWorkspace &&
      (currentWorkspace.status === 'SUSPENDED' ||
        suspendedSlugsRef.current.has(currentWorkspace.slug.toLowerCase()))
  )
  const can = useCallback((perm: InvoxPermission) => roleHasPermission(currentRole, perm), [currentRole])

  return (
    <AppContext.Provider
      value={{
        isDark,
        toggleDark,
        setDark,
        isAuthenticated,
        authLoading,
        identityChecked,
        identityError,
        superAdminEligible,
        superAdminActive,
        resetAdminElevation,
        isCurrentWorkspaceSuspended,
        suspendedWorkspaceNotice,
        clearSuspendedWorkspaceNotice,
        currentUser,
        workspaces,
        workspacesLoading,
        gatewayOffline,
        currentWorkspace,
        currentRole,
        pendingInvites,
        commandPaletteOpen,
        setCommandPaletteOpen,
        can,
        startSignIn,
        startAdminSignIn,
        completeSignIn,
        signOut,
        refreshIdentity,
        refreshWorkspaces,
        refreshPendingInvites,
        selectWorkspace,
      }}
    >
      {children}
    </AppContext.Provider>
  )
}

export function useApp() {
  return useContext(AppContext)
}
