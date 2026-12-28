import { createBrowserRouter, Outlet, redirect } from 'react-router'
import { AppProvider, useApp } from './context/AppContext'
import { LandingPage } from './components/LandingPage'
import { LoginPage } from './components/LoginPage'
import { RegisterPage } from './components/RegisterPage'
import { AuthCallback } from './components/AuthCallback'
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
    <div className={isDark ? 'dark' : ''}>
      <div className="min-h-screen bg-[var(--bg-canvas)] text-[var(--text-primary)] transition-colors duration-200">
        <Outlet />
      </div>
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
      { path: 'callback', Component: AuthCallback },
      { path: 'auth/callback', Component: AuthCallback },
      {
        path: ':tenant',
        Component: AppLayout,
        children: [
          { index: true, loader: ({ params }) => redirect(`/${params.tenant}/dashboard`) },
          { path: 'dashboard', Component: Dashboard },
          { path: 'invoices', Component: InvoiceList },
          { path: 'invoices/new', Component: InvoiceEditor },
          { path: 'invoices/:id', Component: InvoiceEditor },
          { path: 'customers', Component: CustomersView },
          { path: 'products', Component: ProductsView },
          { path: 'settings', Component: SettingsView },
        ],
      },
      { path: '*', loader: () => redirect('/') },
    ],
  },
])
