import { useCallback } from 'react'
import { useSearchParams } from 'react-router'
import { useSession } from '@/features/auth/session'
import type { MeStore } from '@/lib/types'

const LAST_STORE_KEY = 'stockpilot-last-store'

/**
 * The store the user is working in. Lives in the URL (?store=12) so links and refreshes keep it;
 * falls back to the last used store, then the first assigned one.
 */
export function useCurrentStore(): { store: MeStore | null; stores: MeStore[]; select: (id: number) => void } {
  const stores = useSession((s) => s.user?.stores ?? [])
  const [params, setParams] = useSearchParams()
  const wanted = Number(params.get('store') ?? localStorage.getItem(LAST_STORE_KEY))
  const store = stores.find((s) => s.id === wanted) ?? stores[0] ?? null

  const select = useCallback(
    (id: number) => {
      localStorage.setItem(LAST_STORE_KEY, String(id))
      setParams((p) => {
        p.set('store', String(id))
        return p
      })
    },
    [setParams],
  )
  return { store, stores, select }
}
