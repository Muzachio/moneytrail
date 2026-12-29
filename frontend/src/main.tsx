import { QueryClientProvider } from '@tanstack/react-query'
import { type ReactNode, StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { createQueryClient } from './api/queryClient'
import { DemoOpening } from './demo/DemoOpening'
import { isInDemo } from './demo/mode'
import './i18n/i18n'
import './index.css'
import { listenForInstallPrompt } from './pwa/install'
import { UpdatePrompt } from './pwa/UpdatePrompt'
import { routes } from './routes'

listenForInstallPrompt()

const root = createRoot(document.getElementById('root')!)

function show(app: ReactNode) {
  root.render(
    <StrictMode>
      <UpdatePrompt />
      {app}
    </StrictMode>,
  )
}

if (isInDemo(window.location.pathname)) {
  show(<DemoOpening />)
  // In a chunk of its own, which nobody who uses the app downloads. After a deploy an open app may
  // look for one that is gone: the bar above then offers the new version.
  import('./demo/openDemo').then(
    ({ openDemo }) => show(openDemo().app),
    () => show(<DemoOpening failed />),
  )
} else {
  show(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={createBrowserRouter(routes)} />
    </QueryClientProvider>,
  )
}
