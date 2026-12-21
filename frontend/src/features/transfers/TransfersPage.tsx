import { ArrowRight, Plus } from 'lucide-react'
import { Link } from 'react-router'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { when } from '@/lib/format'
import type { TransferRow, TransferStatus } from '@/lib/types'
import { TRANSFER_LABEL, TRANSFER_TONE, useTransfers } from './api'

const COLUMNS: { title: string; statuses: TransferStatus[]; hint: string }[] = [
  { title: 'Requested', statuses: ['REQUESTED'], hint: 'Waiting for the sending store' },
  { title: 'Approved', statuses: ['APPROVED'], hint: 'To pack and dispatch' },
  { title: 'In transit', statuses: ['IN_TRANSIT'], hint: 'To receive and count' },
  { title: 'Done', statuses: ['RECEIVED', 'REJECTED', 'CANCELLED'], hint: 'Latest first' },
]

/** Every transfer into or out of the current store, as a board by status. */
export function TransfersPage() {
  useDocumentTitle('Transfers')
  const { store } = useCurrentStore()
  const transfers = useTransfers(store?.id)
  if (!store) return null
  const rows = transfers.data?.items ?? []

  return (
    <section className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">Transfers <span className="text-muted-foreground">· {store.name}</span></h1>
          <p className="text-sm text-muted-foreground">Stock moving between your stores. The sending store approves and dispatches; the receiving store counts it in.</p>
        </div>
        <Button render={<Link to={`/transfers/new?store=${store.id}`} />}><Plus className="size-4" aria-hidden /> New transfer</Button>
      </div>
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
        {COLUMNS.map((col) => {
          const items = rows.filter((r) => col.statuses.includes(r.status)).slice(0, col.title === 'Done' ? 12 : undefined)
          return (
            <div key={col.title} className="rounded-xl bg-muted/40 p-3">
              <h2 className="font-medium">{col.title} <span className="text-muted-foreground">({items.length})</span></h2>
              <p className="mb-2 text-xs text-muted-foreground">{col.hint}</p>
              <ul className="space-y-2">
                {items.map((t) => <TransferCard key={t.id} t={t} storeId={store.id} />)}
                {items.length === 0 && <li className="text-sm text-muted-foreground">None</li>}
              </ul>
            </div>
          )
        })}
      </div>
    </section>
  )
}

function TransferCard({ t, storeId }: { t: TransferRow; storeId: number }) {
  const incoming = t.to.id === storeId
  return (
    <li>
      <Link to={`/transfers/${t.id}`} className="block rounded-lg border bg-background p-3 text-sm shadow-xs hover:border-foreground/30">
        <div className="flex items-center justify-between gap-2">
          <span className="font-medium">{t.number}</span>
          <Badge className={incoming ? 'bg-emerald-50 dark:bg-emerald-950/40 text-emerald-800 dark:text-emerald-300' : 'bg-orange-50 dark:bg-orange-950/40 text-orange-800 dark:text-orange-300'}>{incoming ? 'Incoming' : 'Outgoing'}</Badge>
        </div>
        <div className="mt-1 flex items-center gap-1 text-muted-foreground">{t.from.code} <ArrowRight className="size-3" aria-label="to" /> {t.to.code}</div>
        <div className="mt-1 text-xs text-muted-foreground">
          {t.lineCount} items · {t.status === 'RECEIVED' ? `${t.qtyReceived} of ${t.qtySent} received` : t.qtySent > 0 ? `${t.qtySent} sent` : `${t.qtyRequested} requested`}
        </div>
        <div className="mt-1 flex items-center justify-between text-xs text-muted-foreground">
          <span>{when(t.createdAt)}{t.createdByName && ` · ${t.createdByName}`}</span>
          {['RECEIVED', 'REJECTED', 'CANCELLED'].includes(t.status) && <Badge className={TRANSFER_TONE[t.status]}>{TRANSFER_LABEL[t.status]}</Badge>}
        </div>
      </Link>
    </li>
  )
}
