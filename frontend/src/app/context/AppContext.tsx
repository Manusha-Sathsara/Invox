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
import { asgardeoConfig } from '../config/asgardeoConfig'
import { configureApiAuth } from '../services/apiClient'
import { tenantApi } from '../services/invoxApi'
import { createPkceChallenge, parseJwt } from '../utils/pkce'
import { initialsOf } from '../lib/format'
import {
  roleHasPermission,
  type AppUser,
  type InvitationResponse,
  type InvoxPermission,
  type WorkspaceRole,
  type WorkspaceSummary,
} from '../types'

interface AppContextValue {
  isDark: boolean
  toggleDark: () => void
  setDark: (dark: boolean) => void
  isAuthenticated: boolean
  authLoading: boolean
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
  completeSignIn: (payload: { accessToken: string; idToken?: string }) => Promise<void>
  signOut: () => void
  refreshWorkspaces: () => Promise<WorkspaceSummary[]>
  refreshPendingInvites: () => Promise<void>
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
    return typeof window !== 'undefined' && window.matchMedia?.('(prefers-color-scheme: dark)').matches
  })

  const [isAuthenticated, setIsAuthenticated] = useState(() => localStorage.getItem(AUTH_FLAG_KEY) === 'true')
  const [authLoading, setAuthLoading] = useState(false)
  const [workspacesLoading, setWorkspacesLoading] = useState(false)
  const [gatewayOffline, setGatewayOffline] = useState(false)
  const [commandPaletteOpen, setCommandPaletteOpen] = useState(false)

  const [currentUser, setCurrentUser] = useState<AppUser | null>(() => {
    try {
      const raw = localStorage.getItem(USER_KEY)
      return raw ? (JSON.parse(raw) as AppUser) : null
    } catch {
      return null
    }
  })

  const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([])
  const [currentWorkspace, setCurrentWorkspace] = useState<WorkspaceSummary | null>(null)
  const [pendingInvites, setPendingInvites] = useState<InvitationResponse[]>([])
  const currentSlugRef = useRef<string | null>(sessionStorage.getItem(WS_SLUG_KEY))
  const wsRefreshPromiseRef = useRef<Promise<string> | null>(null)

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
    if (asgardeo && typeof asgardeo.getAccessToken === 'function') {
      try {
        const sdkToken = await asgardeo.getAccessToken()
        if (sdkToken) {
          localStorage.setItem(ACCESS_TOKEN_KEY, sdkToken)
          return sdkToken
        }
      } catch {
        // fall through to stored PKCE token
      }
    }
    return localStorage.getItem(ACCESS_TOKEN_KEY) || ''
  }, [asgardeo])

  const mintWorkspaceToken = useCallback(async (slug: string): Promise<string> => {
    if (wsRefreshPromiseRef.current) return wsRefreshPromiseRef.current
    const promise = (async () => {
      try {
        const res = await tenantApi.mintContextToken(slug)
        const expiresAt = Date.now() + Math.max(60, res.expiresIn - 45) * 1000
        sessionStorage.setItem(WS_TOKEN_KEY, res.token)
        sessionStorage.setItem(WS_EXP_KEY, String(expiresAt))
        sessionStorage.setItem(WS_SLUG_KEY, res.slug)
        currentSlugRef.current = res.slug
        setCurrentWorkspace((prev) =>
          prev && prev.slug === res.slug
            ? { ...prev, role: res.role, currency: res.currency, membershipVersion: res.membershipVersion }
            : prev
        )
        return res.token
      } catch {
        return ''
      } finally {
        wsRefreshPromiseRef.current = null
      }
    })()
    wsRefreshPromiseRef.current = promise
    return promise
  }, [])

  const getWorkspaceToken = useCallback(async (): Promise<string> => {
    const token = sessionStorage.getItem(WS_TOKEN_KEY) || ''
    const exp = Number(sessionStorage.getItem(WS_EXP_KEY) || '0')
    const slug = currentSlugRef.current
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

  const refreshPendingInvites = useCallback(async () => {
    if (!localStorage.getItem(ACCESS_TOKEN_KEY)) return
    try {
      const list = await tenantApi.getMyInvitations()
      setPendingInvites(Array.isArray(list) ? list : [])
    } catch {
      // Gateway may be offline or user not authenticated yet
    }
  }, [])

  const refreshWorkspaces = useCallback(async (): Promise<WorkspaceSummary[]> => {
    if (!localStorage.getItem(ACCESS_TOKEN_KEY)) {
      setWorkspaces([])
      setCurrentWorkspace(null)
      return []
    }
    setWorkspacesLoading(true)
    try {
      const list = await tenantApi.getMyWorkspaces()
      const safeList = Array.isArray(list) ? list : []
      setWorkspaces(safeList)
      setGatewayOffline(false)
      if (safeList.length > 0) {
        const preferred =
          safeList.find((w) => w.slug === currentSlugRef.current) || safeList[0]
        setCurrentWorkspace(preferred)
        await mintWorkspaceToken(preferred.slug)
      } else {
        setCurrentWorkspace(null)
      }
      return safeList
    } catch (err: any) {
      if (err?.status === 0) {
        setGatewayOffline(true)
      }
      return []
    } finally {
      setWorkspacesLoading(false)
    }
  }, [mintWorkspaceToken])

  const selectWorkspace = useCallback(
    async (slug: string): Promise<boolean> => {
      const target = workspaces.find((w) => w.slug.toLowerCase() === slug.toLowerCase())
      if (!target) return false
      sessionStorage.removeItem(WS_TOKEN_KEY)
      sessionStorage.removeItem(WS_EXP_KEY)
      currentSlugRef.current = target.slug
      setCurrentWorkspace(target)
      const token = await mintWorkspaceToken(target.slug)
      return Boolean(token)
    },
    [workspaces, mintWorkspaceToken]
  )

  useEffect(() => {
    if (isAuthenticated) {
      refreshWorkspaces()
      refreshPendingInvites()
    }
  }, [isAuthenticated, refreshWorkspaces, refreshPendingInvites])

  // Sync if Asgardeo SDK session is active
  useEffect(() => {
    if (asgardeo?.isSignedIn) {
      setIsAuthenticated(true)
      localStorage.setItem(AUTH_FLAG_KEY, 'true')
      asgardeo
        .getDecodedIdToken?.()
        .then((claims: any) => {
          if (claims) {
            const user = userFromClaims(claims)
            setCurrentUser(user)
            localStorage.setItem(USER_KEY, JSON.stringify(user))
          }
        })
        .catch(() => {})
    }
  }, [asgardeo?.isSignedIn])

  const startSignIn = useCallback(async () => {
    setAuthLoading(true)
    try {
      const { verifier, challenge } = await createPkceChallenge()
      sessionStorage.setItem('pkce_verifier', verifier)
      const params = new URLSearchParams({
        client_id: asgardeoConfig.clientId,
        response_type: 'code',
        scope: asgardeoConfig.scope.join(' '),
        redirect_uri: asgardeoConfig.afterSignInUrl,
        code_challenge: challenge,
        code_challenge_method: 'S256',
      })
      window.location.href = `${asgardeoConfig.baseUrl.replace(/\/+$/, '')}/oauth2/authorize?${params.toString()}`
    } finally {
      setAuthLoading(false)
    }
  }, [])

  const completeSignIn = useCallback(
    async ({ accessToken, idToken }: { accessToken: string; idToken?: string }) => {
      localStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
      if (idToken) localStorage.setItem(ID_TOKEN_KEY, idToken)
      localStorage.setItem(AUTH_FLAG_KEY, 'true')
      const claims = parseJwt(idToken || accessToken) || {}
      const user = userFromClaims(claims)
      localStorage.setItem(USER_KEY, JSON.stringify(user))
      setCurrentUser(user)
      setIsAuthenticated(true)
      await Promise.all([refreshWorkspaces(), refreshPendingInvites()])
    },
    [refreshWorkspaces, refreshPendingInvites]
  )

  const signOut = useCallback(() => {
    setIsAuthenticated(false)
    setCurrentUser(null)
    setWorkspaces([])
    setCurrentWorkspace(null)
    setPendingInvites([])
    currentSlugRef.current = null
    localStorage.removeItem(AUTH_FLAG_KEY)
    localStorage.removeItem(ACCESS_TOKEN_KEY)
    localStorage.removeItem(ID_TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
    sessionStorage.clear()
    try {
      asgardeo?.signOut?.()
    } catch {
      // ignore SDK signOut failure offline
    }
    window.location.href = '/'
  }, [asgardeo])

  const currentRole = currentWorkspace?.role ?? null
  const can = useCallback((perm: InvoxPermission) => roleHasPermission(currentRole, perm), [currentRole])

  return (
    <AppContext.Provider
      value={{
        isDark,
        toggleDark,
        setDark,
        isAuthenticated,
        authLoading,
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
        completeSignIn,
        signOut,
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
