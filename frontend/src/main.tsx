import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { AsgardeoProvider } from '@asgardeo/react'
import App from './app/App'
import './styles/index.css'
import { asgardeoConfig } from './app/config/asgardeoConfig'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AsgardeoProvider
      baseUrl={asgardeoConfig.baseUrl}
      clientId={asgardeoConfig.clientId}
      afterSignInUrl={asgardeoConfig.afterSignInUrl}
      afterSignOutUrl={asgardeoConfig.afterSignOutUrl}
      scopes={asgardeoConfig.scope}
    >
      <App />
    </AsgardeoProvider>
  </StrictMode>
)
