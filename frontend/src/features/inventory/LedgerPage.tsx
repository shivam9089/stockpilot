import { Link } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Pagination } from '@/components/Pagination'
import { Button } from '@/components/ui/button'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import type { MovementType } from '@/lib/types'
import { useSearchState } from '@/lib/useSearchState'
import { MOVEMENT_LABEL, useLedger } from './api'
import { MovementsTable } from './MovementsTable'

export function LedgerPage() {
  useDocumentTitle('Stock ledger')
  const { store } = useCurrentStore()
  const { values, page, set } = useSearchState(['type', 'variantId'] as const)
  const ledger = useLedger(store?.id, { type: values.type as MovementType | '', variantId: values.variantId, page })
  if (!store) return null

  return (
    <section className="space-y-4">
      <div>
        <Link to={`/inventory?store=${store.id}`} className="text-sm text-muted-foreground hover:underline">← Inventory</Link>
        <h1 className="mt-2 text-2xl font-semibold">Stock ledger <span className="text-muted-foreground">· {store.name}</span></h1>
        <p className="text-sm text-muted-foreground">Every change to stock, newest first. Entries are never edited: mistakes are fixed with a correcting entry.</p>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <NativeSelect aria-label="Movement type" value={values.type} onChange={(e) => set({ type: e.target.value })}>
          <option value="">All types</option>
          {(Object.keys(MOVEMENT_LABEL) as MovementType[]).map((t) => <option key={t} value={t}>{MOVEMENT_LABEL[t]}</option>)}
        </NativeSelect>
        {values.variantId && <Button variant="outline" size="sm" onClick={() => set({ variantId: '' })}>Showing one item · show all</Button>}
      </div>
      <div className={ledger.isPlaceholderData ? 'opacity-60' : undefined}>
        {ledger.data && <MovementsTable rows={ledger.data.items} showItem={!values.variantId} />}
      </div>
      {ledger.data && <Pagination {...ledger.data} onPage={(p) => set({ page: p })} />}
    </section>
  )
}
