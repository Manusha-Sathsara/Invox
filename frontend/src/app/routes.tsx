import { createBrowserRouter, Navigate, Outlet } from 'react-router'
import { Toaster } from 'sonner'
import { AppProvider, useApp } from './context/AppContext'
import { LandingPage } from './components/LandingPage'
import { LoginPage } from './components/LoginPage'
import { RegisterPage } from './components/RegisterPage'
import { AuthCallback } from './components/AuthCallback'
import { InvitePage } from './components/InvitePage'
import { AdminPortalPage } from './components/AdminPortalPage'
import { NotFoundPage } from './components/NotFoundPage'
import { AppLayout } from './layouts/AppLayout'
import { Dashboard } from './components/Dashboard'
import { InvoiceList } from './components/InvoiceList'
import { InvoiceEditor } from './components/InvoiceEditor'
import { CustomersView } from './components/CustomersView'
import { ProductsView } from './components/ProductsView'
import { SettingsView } from './components/SettingsView'

function RootInner() {
  const { isDark } = useApp()

  return (
    <div className={isDark ? 'dark' : 'theme-light'}>
      <div className="min-h-screen bg-[var(--bg-canvas)] text-[var(--text-primary)] transition-colors duration-200">
        <Outlet />
      </div>
      <Toaster
        theme={isDark ? 'dark' : 'light'}
        position="bottom-right"
        richColors={false}
        toastOptions={{
          style: {
            background: isDark ? '#141418' : '#FFFFFF',
            color: isDark ? '#F5F4F0' : '#141413',
            border: isDark ? '1px solid rgba(255,255,255,0.14)' : '1px solid rgba(20,20,19,0.12)',
            borderRadius: '12px',
            fontSize: '13px',
            fontFamily: 'var(--font-sans)',
            boxShadow: isDark
              ? '0 18px 42px rgba(0,0,0,0.58)'
              : '0 12px 30px rgba(20,20,19,0.1)',
          },
        }}
      />
    </div>
  )
}

function Root() {
  return (
    <AppProvider>
      <RootInner />
    </AppProvider>
  )
}

export const router = createBrowserRouter([
  {
    path: '/',
    Component: Root,
    children: [
      { index: true, Component: LandingPage },
      { path: 'login', Component: LoginPage },
      { path: 'register', Component: RegisterPage },
      { path: 'invite', Component: InvitePage },
      { path: 'invitations/accept', Component: InvitePage },
      { path: 'callback', Component: AuthCallback },
      { path: 'auth/callback', Component: AuthCallback },
      { path: 'admin', Component: AdminPortalPage },
      { path: '404', Component: NotFoundPage },
      {
        path: ':tenant',
        Component: AppLayout,
        children: [
          { index: true, element: <Navigate to="dashboard" replace /> },
          { path: 'dashboard', Component: Dashboard },
          { path: 'invoices', Component: InvoiceList },
          { path: 'invoices/new', Component: InvoiceEditor },
          { path: 'invoices/:id', Component: InvoiceEditor },
          { path: 'customers', Component: CustomersView },
          { path: 'products', Component: ProductsView },
          { path: 'settings', Component: SettingsView },
          { path: '*', Component: NotFoundPage },
        ],
      },
      { path: '*', Component: NotFoundPage },
    ],
  },
])
