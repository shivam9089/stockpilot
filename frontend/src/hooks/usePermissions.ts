import { useSession } from '@/features/auth/session'

/** UI-only mirror of the API's role checks (the API is the real gate). */
export function usePermissions() {
  const role = useSession((s) => s.user?.role)
  const manager = role === 'OWNER' || role === 'MANAGER'
  return { isOwner: role === 'OWNER', editCatalog: manager, adjustStock: manager, viewSuppliers: manager }
}
