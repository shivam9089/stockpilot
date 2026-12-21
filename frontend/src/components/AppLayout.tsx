import { useQueryClient } from '@tanstack/react-query'
import { ChevronDown, LogOut, Monitor, Moon, Store as StoreIcon, Sun } from 'lucide-react'
import { useTheme } from 'next-themes'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { authApi } from '@/features/auth/api'
import { useAlertSummary } from '@/features/alerts/api'
import { useSession } from '@/features/auth/session'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { cn } from '@/lib/utils'

const navClass = ({ isActive }: { isActive: boolean }) =>
  cn('rounded-md px-3 py-1.5 text-sm', isActive ? 'bg-muted font-medium text-foreground' : 'text-muted-foreground hover:text-foreground')

// Less frequent pages live under "More", so the header fits on one row.
const MORE = [
  { to: '/purchase-orders', label: 'Purchasing' },
  { to: '/transfers', label: 'Transfers' },
  { to: '/catalog/setup', label: 'Suppliers & categories' },
  { to: '/catalog/import', label: 'Import products' },
  { to: '/settings', label: 'Settings', ownerOnly: true },
]

function MoreMenu({ owner }: { owner: boolean }) {
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const items = MORE.filter((m) => !m.ownerOnly || owner)
  const active = items.find((m) => pathname.startsWith(m.to))
  return (
    <DropdownMenu>
      <DropdownMenuTrigger className={cn(navClass({ isActive: !!active }), 'flex items-center gap-1')}>
        {active?.label ?? 'More'} <ChevronDown className="size-3.5" aria-hidden />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start">
        {items.map((m) => <DropdownMenuItem key={m.to} onClick={() => navigate(m.to)}>{m.label}</DropdownMenuItem>)}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

const THEMES = [
  { id: 'light', label: 'Light', Icon: Sun },
  { id: 'dark', label: 'Dark', Icon: Moon },
  { id: 'system', label: 'System', Icon: Monitor },
] as const

function ThemeToggle() {
  const { theme = 'system', setTheme } = useTheme()
  const current = THEMES.find((t) => t.id === theme) ?? THEMES[2]
  return (
    <DropdownMenu>
      <DropdownMenuTrigger render={<Button variant="ghost" size="sm" aria-label={`Theme: ${current.label}`} />}>
        <current.Icon className="size-4" aria-hidden />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        {THEMES.map(({ id, label, Icon }) => (
          <DropdownMenuItem key={id} onClick={() => setTheme(id)}>
            <Icon className="size-4" aria-hidden /> {label}{id === theme ? ' ✓' : ''}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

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
          <span className="font-semibold tracking-tight" title={user.organization.name}>StockPilot</span>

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
            {user.role !== 'CASHIER' && <NavLink to="/reports" className={navClass}>Reports</NavLink>}
            {user.role !== 'CASHIER' && (
              <NavLink to="/alerts" className={navClass}>
                Alerts{openAlerts ? <span className="ml-1.5 rounded-full bg-destructive px-1.5 py-0.5 text-xs font-medium text-white tabular-nums"
                  aria-label={`${openAlerts} open`}>{openAlerts > 99 ? '99+' : openAlerts}</span> : null}
              </NavLink>
            )}
            {user.role !== 'CASHIER' && <MoreMenu owner={user.role === 'OWNER'} />}
          </nav>

          <div className="ml-auto flex items-center gap-1 text-sm">
            <ThemeToggle />
            <Button variant="ghost" size="sm" onClick={logout} title={`${user.name} · ${user.role.toLowerCase()}`}>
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
