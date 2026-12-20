import { Link } from 'react-router'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { useSession } from '@/features/auth/session'
import { useStockSummary } from '@/features/inventory/api'
import { useSalesSummary } from '@/features/sales/api'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { count, money, moneyShort } from '@/lib/format'

export function DashboardPage() {
  useDocumentTitle('Dashboard')
  const user = useSession((s) => s.user)!
  const { store } = useCurrentStore()
  const summary = useStockSummary(store?.id)
  const s = summary.data
  const sales = useSalesSummary(store?.id).data
  const inv = (view?: string) => `/inventory?store=${store?.id}${view ? `&view=${view}` : ''}`

  return (
    <section className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Hi {user.name.split(' ')[0]}</h1>
        <p className="mt-1 text-muted-foreground">
          {store ? <>Working in <strong className="text-foreground">{store.name}</strong> ({store.code}).</> : 'You are not assigned to any store yet. Ask an owner to add you.'}
        </p>
      </div>
      {store && (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
          <Tile label="Sales today" value={sales ? money(sales.net) : '…'} to={`/orders?store=${store.id}`}
            hint={sales ? `${count(sales.orders)} bills${sales.heldOrders ? ` · ${sales.heldOrders} held` : ''}` : undefined} />
          <Tile label="Stock value (at cost)" value={s ? moneyShort(s.stockValue) : '…'} hint={s ? `${count(s.unitsOnHand)} units` : undefined} to={inv()} />
          <Tile label="Items in catalog" value={s ? count(s.activeVariants) : '…'} to="/products" />
          <Tile label="Low stock" value={s ? count(s.lowStock) : '…'} tone={s && s.lowStock > 0 ? 'warn' : undefined} hint="At or below reorder level" to={inv('low')} />
          <Tile label="Expiring in 30 days" value={s ? count(s.expiringSoon) : '…'} tone={s && s.expired > 0 ? 'bad' : s && s.expiringSoon > 0 ? 'warn' : undefined}
            hint={s ? `${count(s.expired)} batches already expired` : undefined} to={inv('expiring')} />
        </div>
      )}
      {store && <p className="text-sm"><Link to={`/pos?store=${store.id}`} className="underline">Open the POS</Link> to start a sale.</p>}
    </section>
  )
}

function Tile({ label, value, hint, to, tone }: { label: string; value: string; hint?: string; to: string; tone?: 'warn' | 'bad' }) {
  return (
    <Link to={to} className="rounded-xl focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none">
      <Card className="h-full transition-colors hover:bg-muted/40">
        <CardHeader><CardTitle className="text-sm font-medium text-muted-foreground">{label}</CardTitle></CardHeader>
        <CardContent>
          <div className={`text-2xl font-semibold tabular-nums ${tone === 'bad' ? 'text-destructive' : tone === 'warn' ? 'text-amber-700' : ''}`}>{value}</div>
          {hint && <p className="mt-1 text-xs text-muted-foreground">{hint}</p>}
        </CardContent>
      </Card>
    </Link>
  )
}
