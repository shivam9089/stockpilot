import { useQueryClient } from '@tanstack/react-query'
import { LogOut, Store as StoreIcon } from 'lucide-react'
import { NavLink, Outlet, useNavigate } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { authApi } from '@/features/auth/api'
import { useAlertSummary } from '@/features/alerts/api'
import { useSession } from '@/features/auth/session'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { cn } from '@/lib/utils'

const navClass = ({ isActive }: { isActive: boolean }) =>
  cn('rounded-md px-3 py-1.5 text-sm', isActive ? 'bg-muted font-medium text-foreground' : 'text-muted-foreground hover:text-foreground')

export function AppLayout() {
  const user = useSession((s) => s.user)!
  const signOut = useSession((s) => s.signOut)
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const { store, stores, select } = useCurrentStore()
  const openAlerts = useAlertSummary(store?.id, user.role !== 'CASHIER').data?.open

  const logout = async () => {
    await authApi.logout().catch(() => undefined) // sign out locally even if the call fails
    signOut()
    queryClient.clear()
    navigate('/login', { replace: true })
  }

  return (
    <div className="min-h-screen bg-muted/30">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:z-50 focus:bg-background focus:p-2">
        Skip to content
      </a>
      <header className="border-b bg-background">
        <div className="mx-auto flex max-w-6xl flex-wrap items-center gap-x-4 gap-y-2 px-4 py-2.5">
          <span className="font-semibold tracking-tight">StockPilot</span>
          <span className="hidden text-sm text-muted-foreground sm:inline">{user.organization.name}</span>

          {stores.length > 0 && (
            <label className="flex items-center gap-2 text-sm">
              <StoreIcon className="size-4 text-muted-foreground" aria-hidden />
              <span className="sr-only">Current store</span>
              <NativeSelect value={store?.id ?? ''} onChange={(e) => select(Number(e.target.value))}>
                {stores.map((s) => (
                  <option key={s.id} value={s.id}>{s.name}</option>
                ))}
              </NativeSelect>
            </label>
          )}

          <nav className="flex items-center gap-1" aria-label="Main">
            <NavLink to="/" end className={navClass}>Dashboard</NavLink>
            <NavLink to="/pos" className={navClass}>POS</NavLink>
            <NavLink to="/orders" className={navClass}>Orders</NavLink>
            <NavLink to="/inventory" className={navClass}>Inventory</NavLink>
            <NavLink to="/products" className={navClass}>Products</NavLink>
            {user.role !== 'CASHIER' && <NavLink to="/purchase-orders" className={navClass}>Purchasing</NavLink>}
            {user.role !== 'CASHIER' && <NavLink to="/transfers" className={navClass}>Transfers</NavLink>}
            {user.role !== 'CASHIER' && <NavLink to="/catalog/setup" className={navClass}>Suppliers</NavLink>}
            {user.role !== 'CASHIER' && (
              <NavLink to="/alerts" className={navClass}>
                Alerts{openAlerts ? <span className="ml-1.5 rounded-full bg-destructive px-1.5 py-0.5 text-xs font-medium text-white tabular-nums"
                  aria-label={`${openAlerts} open`}>{openAlerts > 99 ? '99+' : openAlerts}</span> : null}
              </NavLink>
            )}
            {user.role === 'OWNER' && <NavLink to="/settings" className={navClass}>Settings</NavLink>}
          </nav>

          <div className="ml-auto flex items-center gap-3 text-sm">
            <span className="hidden text-muted-foreground md:inline">
              {user.name} · {user.role.toLowerCase()}
            </span>
            <Button variant="ghost" size="sm" onClick={logout}>
              <LogOut className="size-4" aria-hidden /> Sign out
            </Button>
          </div>
        </div>
      </header>
      <main id="main" className="mx-auto max-w-6xl px-4 py-8">
        <Outlet />
      </main>
    </div>
  )
}
