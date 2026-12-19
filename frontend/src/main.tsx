import { QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, Navigate, RouterProvider } from 'react-router'
import { AppLayout } from '@/components/AppLayout'
import { Toaster } from '@/components/ui/sonner'
import { GuestOnly, RequireAuth } from '@/features/auth/guards'
import { LoginPage } from '@/features/auth/LoginPage'
import { refreshSession } from '@/lib/api'
import { queryClient } from '@/lib/queryClient'
import { DashboardPage } from '@/pages/DashboardPage'
import { NotFoundPage } from '@/pages/NotFoundPage'
import './index.css'

// Less-visited pages are code-split with `lazy`: React Router loads them on first visit.
const router = createBrowserRouter([
  {
    element: <GuestOnly />,
    children: [
      { path: '/login', element: <LoginPage /> },
      { path: '/register', lazy: () => import('@/features/auth/RegisterPage').then((m) => ({ Component: m.RegisterPage })) },
      { path: '/forgot-password', lazy: () => import('@/features/auth/ForgotPasswordPage').then((m) => ({ Component: m.ForgotPasswordPage })) },
    ],
  },
  // Token links work whether or not someone is signed in on this browser.
  { path: '/reset-password', lazy: () => import('@/features/auth/ResetPasswordPage').then((m) => ({ Component: m.ResetPasswordPage })) },
  { path: '/accept-invite', lazy: () => import('@/features/auth/AcceptInvitePage').then((m) => ({ Component: m.AcceptInvitePage })) },
  {
    element: <RequireAuth />,
    children: [
      {
        element: <AppLayout />,
        children: [
          { path: '/', element: <DashboardPage /> },
          {
            path: '/settings',
            lazy: () => import('@/features/settings/SettingsLayout').then((m) => ({ Component: m.SettingsLayout })),
            children: [
              { index: true, element: <Navigate to="stores" replace /> },
              { path: 'stores', lazy: () => import('@/features/settings/StoresPage').then((m) => ({ Component: m.StoresPage })) },
              { path: 'team', lazy: () => import('@/features/settings/TeamPage').then((m) => ({ Component: m.TeamPage })) },
              { path: 'organization', lazy: () => import('@/features/settings/OrganizationPage').then((m) => ({ Component: m.OrganizationPage })) },
            ],
          },
        ],
      },
    ],
  },
  { path: '*', element: <NotFoundPage /> },
])

// Restore the session from the refresh cookie before the first render decides where to go.
void refreshSession()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
      <Toaster richColors position="top-right" />
    </QueryClientProvider>
  </StrictMode>,
)
