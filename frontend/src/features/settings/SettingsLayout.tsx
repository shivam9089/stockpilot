import { NavLink, Outlet } from 'react-router'
import { RequireRole } from '@/features/auth/guards'
import { cn } from '@/lib/utils'

const tab = ({ isActive }: { isActive: boolean }) =>
  cn('border-b-2 px-1 pb-2 text-sm', isActive ? 'border-foreground font-medium' : 'border-transparent text-muted-foreground hover:text-foreground')

export function SettingsLayout() {
  return (
    <RequireRole roles={['OWNER']}>
      <section className="space-y-6">
        <h1 className="text-2xl font-semibold">Settings</h1>
        <nav className="flex gap-5 border-b" aria-label="Settings">
          <NavLink to="/settings/stores" className={tab}>Stores</NavLink>
          <NavLink to="/settings/team" className={tab}>Team</NavLink>
          <NavLink to="/settings/organization" className={tab}>Organization</NavLink>
        </nav>
        <Outlet />
      </section>
    </RequireRole>
  )
}
