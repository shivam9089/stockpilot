import { useCallback } from 'react'
import { useSearchParams } from 'react-router'

/**
 * Filters live in the URL, so a filtered list can be bookmarked, shared and survives refresh.
 * Changing any filter resets the page to 0; empty values are removed from the URL.
 */
export function useSearchState<K extends string>(keys: readonly K[]) {
  const [params, setParams] = useSearchParams()
  const values = Object.fromEntries(keys.map((k) => [k, params.get(k) ?? ''])) as Record<K, string>
  const page = Number(params.get('page') ?? 0)

  const set = useCallback(
    (patch: Partial<Record<K | 'page', string | number | null>>) => {
      setParams((p) => {
        for (const [k, v] of Object.entries(patch)) {
          if (v === '' || v == null || v === false) p.delete(k)
          else p.set(k, String(v))
        }
        if (!('page' in patch)) p.delete('page')
        return p
      }, { replace: true })
    },
    [setParams],
  )
  return { values, page, set }
}
