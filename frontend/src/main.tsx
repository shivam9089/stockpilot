import { QueryClientProvider } from '@tanstack/react-query'
import { ThemeProvider } from 'next-themes'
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
          { path: '/pos', lazy: () => import('@/features/sales/PosPage').then((m) => ({ Component: m.PosPage })) },
          { path: '/orders', lazy: () => import('@/features/sales/OrdersPage').then((m) => ({ Component: m.OrdersPage })) },
          { path: '/orders/:id', lazy: () => import('@/features/sales/OrderDetailPage').then((m) => ({ Component: m.OrderDetailPage })) },
          { path: '/inventory', lazy: () => import('@/features/inventory/InventoryPage').then((m) => ({ Component: m.InventoryPage })) },
          { path: '/inventory/movements', lazy: () => import('@/features/inventory/LedgerPage').then((m) => ({ Component: m.LedgerPage })) },
          { path: '/inventory/:variantId', lazy: () => import('@/features/inventory/StockItemPage').then((m) => ({ Component: m.StockItemPage })) },
          { path: '/products', lazy: () => import('@/features/catalog/ProductsPage').then((m) => ({ Component: m.ProductsPage })) },
          { path: '/products/new', lazy: () => import('@/features/catalog/NewProductPage').then((m) => ({ Component: m.NewProductPage })) },
          { path: '/products/:id', lazy: () => import('@/features/catalog/ProductDetailPage').then((m) => ({ Component: m.ProductDetailPage })) },
          { path: '/purchase-orders', lazy: () => import('@/features/purchasing/PurchaseOrdersPage').then((m) => ({ Component: m.PurchaseOrdersPage })) },
          { path: '/purchase-orders/new', lazy: () => import('@/features/purchasing/NewPurchaseOrderPage').then((m) => ({ Component: m.NewPurchaseOrderPage })) },
          { path: '/purchase-orders/:id', lazy: () => import('@/features/purchasing/PurchaseOrderDetailPage').then((m) => ({ Component: m.PurchaseOrderDetailPage })) },
          { path: '/transfers', lazy: () => import('@/features/transfers/TransfersPage').then((m) => ({ Component: m.TransfersPage })) },
          { path: '/transfers/new', lazy: () => import('@/features/transfers/NewTransferPage').then((m) => ({ Component: m.NewTransferPage })) },
          { path: '/transfers/:id', lazy: () => import('@/features/transfers/TransferDetailPage').then((m) => ({ Component: m.TransferDetailPage })) },
          { path: '/reports', lazy: () => import('@/features/reports/ReportsPage').then((m) => ({ Component: m.ReportsPage })) },
          { path: '/alerts', lazy: () => import('@/features/alerts/AlertsPage').then((m) => ({ Component: m.AlertsPage })) },
          { path: '/catalog/import', lazy: () => import('@/features/imports/ImportPage').then((m) => ({ Component: m.ImportPage })) },
          { path: '/catalog/setup', lazy: () => import('@/features/catalog/CatalogSetupPage').then((m) => ({ Component: m.CatalogSetupPage })) },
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
    <ThemeProvider attribute="class" defaultTheme="system" enableSystem disableTransitionOnChange>
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} />
        <Toaster richColors position="top-right" />
      </QueryClientProvider>
    </ThemeProvider>
  </StrictMode>,
)
