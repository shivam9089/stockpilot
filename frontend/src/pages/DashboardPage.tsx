import { lazy, Suspense } from 'react'
import { Link } from 'react-router'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { useSession } from '@/features/auth/session'
import { useDashboardReport } from '@/features/reports/api'
import { useStockSummary } from '@/features/inventory/api'
import { useSalesSummary } from '@/features/sales/api'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { count, money, moneyShort } from '@/lib/format'

// Recharts is ~170 kB gzip: load it with the chart, not with the app shell (cashiers never see it).
const SalesTrendChart = lazy(() => import('@/features/reports/charts').then((m) => ({ default: m.SalesTrendChart })))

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
      {store && user.role !== 'CASHIER' && <SalesOverview storeId={store.id} />}
      {store && <p className="text-sm"><Link to={`/pos?store=${store.id}`} className="underline">Open the POS</Link> to start a sale.</p>}
    </section>
  )
}

/** Last 30 days for managers and owners: KPIs against the 30 days before, the daily trend, best sellers. */
function SalesOverview({ storeId }: { storeId: number }) {
  const q = useDashboardReport(storeId, 30)
  const d = q.data
  const k = d?.kpis
  const growth = k?.growthPct == null ? null : Number(k.growthPct)
  return (
    <div className="grid gap-4 lg:grid-cols-3">
      <Card className="lg:col-span-2">
        <CardHeader className="flex flex-row items-baseline justify-between gap-2">
          <CardTitle className="text-base">Last 30 days</CardTitle>
          <Link to={`/reports?store=${storeId}`} className="text-sm text-muted-foreground underline">All reports</Link>
        </CardHeader>
        <CardContent className="space-y-4">
          <dl className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <Kpi label="Net sales" value={k ? moneyShort(Number(k.netSales)) : '…'}
              hint={!k ? undefined : growth == null ? 'no sales in the 30 days before' : `${growth >= 0 ? '▲' : '▼'} ${Math.abs(growth).toFixed(1)}% vs previous 30 days`}
              tone={growth == null ? undefined : growth >= 0 ? 'up' : 'down'} />
            <Kpi label="Bills" value={k ? count(k.orders) : '…'} />
            <Kpi label="Average bill" value={k ? money(Number(k.avgBasket)) : '…'} />
            <Kpi label="Gross margin" value={k?.grossMarginPct != null ? `${Number(k.grossMarginPct).toFixed(1)}%` : '—'}
              hint={k ? `${moneyShort(Number(k.grossProfit))} profit` : undefined} />
          </dl>
          {d && k?.orders === 0 && <p className="py-8 text-center text-sm text-muted-foreground">No sales in the last 30 days.</p>}
          {d && k!.orders > 0 && <Suspense fallback={<div className="h-[248px]" />}><SalesTrendChart points={d.trend} height={220} /></Suspense>}
        </CardContent>
      </Card>
      <Card>
        <CardHeader className="flex flex-row items-baseline justify-between gap-2">
          <CardTitle className="text-base">Best sellers</CardTitle>
          <Link to={`/reports?store=${storeId}&tab=top`} className="text-sm text-muted-foreground underline">More</Link>
        </CardHeader>
        <CardContent>
          <ol className="space-y-3">
            {d?.topProducts.map((p) => (
              <li key={p.variantId} className="flex items-baseline justify-between gap-3 text-sm">
                <span className="min-w-0">
                  <span className="mr-2 tabular-nums text-muted-foreground">{p.rank}</span>
                  <Link to={`/inventory/${p.variantId}?store=${storeId}`} className="font-medium hover:underline">{p.productName}</Link>
                  <span className="block truncate pl-5 text-xs text-muted-foreground">{p.variantName} · {count(p.units)} sold</span>
                </span>
                <span className="shrink-0 tabular-nums">{moneyShort(Number(p.netSales))}</span>
              </li>
            ))}
            {d && d.topProducts.length === 0 && <li className="text-sm text-muted-foreground">No sales in the last 30 days.</li>}
          </ol>
        </CardContent>
      </Card>
    </div>
  )
}

function Kpi({ label, value, hint, tone }: { label: string; value: string; hint?: string; tone?: 'up' | 'down' }) {
  return (
    <div>
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="mt-0.5 text-xl font-semibold tabular-nums">{value}</dd>
      {hint && <dd className={`text-xs ${tone === 'up' ? 'text-emerald-700 dark:text-emerald-400' : tone === 'down' ? 'text-destructive' : 'text-muted-foreground'}`}>{hint}</dd>}
    </div>
  )
}

function Tile({ label, value, hint, to, tone }: { label: string; value: string; hint?: string; to: string; tone?: 'warn' | 'bad' }) {
  return (
    <Link to={to} className="rounded-xl focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none">
      <Card className="h-full transition-colors hover:bg-muted/40">
        <CardHeader><CardTitle className="text-sm font-medium text-muted-foreground">{label}</CardTitle></CardHeader>
        <CardContent>
          <div className={`text-2xl font-semibold tabular-nums ${tone === 'bad' ? 'text-destructive' : tone === 'warn' ? 'text-amber-700 dark:text-amber-400' : ''}`}>{value}</div>
          {hint && <p className="mt-1 text-xs text-muted-foreground">{hint}</p>}
        </CardContent>
      </Card>
    </Link>
  )
}
