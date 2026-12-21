import type { ReactNode } from 'react'
import { Navigate, Outlet, useLocation } from 'react-router'
import type { Role } from '@/lib/types'
import { useSession } from './session'

export function FullPageSpinner() {
  return (
    <div className="flex min-h-screen items-center justify-center text-muted-foreground" role="status">
      Loading…
    </div>
  )
}

/** Signed-in area. Remembers where the user was going so login can send them back. */
export function RequireAuth() {
  const status = useSession((s) => s.status)
  const location = useLocation()
  if (status === 'loading') return <FullPageSpinner />
  if (status === 'anonymous') return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  return <Outlet />
}

/** Login/register pages: signed-in users go straight to the app. */
export function GuestOnly() {
  const status = useSession((s) => s.status)
  if (status === 'loading') return <FullPageSpinner />
  if (status === 'authenticated') return <Navigate to="/" replace />
  return <Outlet />
}

/** UI-level role check. The API enforces the same rule; this only avoids showing dead ends. */
export function RequireRole({ roles, children }: { roles: Role[]; children: ReactNode }) {
  const role = useSession((s) => s.user?.role)
  if (!role || !roles.includes(role)) {
    return (
      <section>
        <h1 className="text-xl font-semibold">Not available</h1>
        <p className="mt-2 text-muted-foreground">Your role doesn't have access to this page.</p>
      </section>
    )
  }
  return <>{children}</>
}
