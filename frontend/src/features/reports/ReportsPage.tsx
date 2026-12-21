import { Download } from 'lucide-react'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useSession } from '@/features/auth/session'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { downloadCsv, type CsvColumn } from '@/lib/csv'
import { count, day, money, moneyShort, when } from '@/lib/format'
import type { TopProduct, TrendPoint } from '@/lib/types'
import { useSearchState } from '@/lib/useSearchState'
import { cn } from '@/lib/utils'
import { useSalesTrend, useSlowMovers, useStockValuation, useStoreComparison, useTopProducts, type DateRange } from './api'
import { HBarChart, SalesTrendChart } from './charts'

const TABS = [
  { id: 'trend', label: 'Sales trend' },
  { id: 'top', label: 'Best sellers' },
  { id: 'slow', label: 'Slow movers' },
  { id: 'valuation', label: 'Stock value' },
  { id: 'stores', label: 'Stores', ownerOnly: true },
] as const
type Tab = (typeof TABS)[number]['id']

const PRESETS = [7, 30, 90, 365]
const num = (v: string | number) => Number(v)
const pct = (v: string | number | null | undefined) => (v == null ? '—' : `${Number(v).toFixed(1)}%`)

export function ReportsPage() {
  useDocumentTitle('Reports')
  const { store } = useCurrentStore()
  const isOwner = useSession((s) => s.user?.role === 'OWNER')
  const { values, set } = useSearchState(['tab', 'days', 'from', 'to'] as const)
  const tab = (TABS.some((t) => t.id === values.tab) ? values.tab : 'trend') as Tab
  const range = rangeOf(values)
  if (!store) return null

  return (
    <section className="space-y-4">
      <div>
        <h1 className="text-2xl font-semibold">Reports <span className="text-muted-foreground">· {tab === 'stores' ? 'all stores' : store.name}</span></h1>
        <p className="text-sm text-muted-foreground">Net sales are after refunds and include GST. Gross profit is on the value before tax, at the cost of the batches sold.</p>
      </div>

      <div className="flex flex-wrap items-center gap-2" role="tablist" aria-label="Report">
        {TABS.filter((t) => !('ownerOnly' in t) || isOwner).map((t) => (
          <Button key={t.id} size="sm" role="tab" aria-selected={tab === t.id} variant={tab === t.id ? 'default' : 'outline'}
            onClick={() => set({ tab: t.id === 'trend' ? '' : t.id })}>{t.label}</Button>
        ))}
      </div>

      {(tab === 'trend' || tab === 'top' || tab === 'stores') && <RangePicker values={values} set={set} />}

      {tab === 'trend' && <TrendReport storeId={store.id} storeCode={store.code} range={range} />}
      {tab === 'top' && <TopReport storeId={store.id} storeCode={store.code} range={range} />}
      {tab === 'slow' && <SlowReport storeId={store.id} storeCode={store.code} />}
      {tab === 'valuation' && <ValuationReport storeId={store.id} storeCode={store.code} />}
      {tab === 'stores' && isOwner && <StoresReport range={range} />}
    </section>
  )
}

/** Custom from/to win over the preset; the API defaults to the last 30 days ending today (org timezone). */
function rangeOf(v: { days: string; from: string; to: string }): DateRange & { days?: number } {
  if (v.from || v.to) return { from: v.from || undefined, to: v.to || undefined }
  const days = Number(v.days) || 30
  if (days === 30) return {}
  const to = new Date()
  const from = new Date(to.getFullYear(), to.getMonth(), to.getDate() - (days - 1))
  return { from: iso(from), days }
}

function iso(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function RangePicker({ values, set }: { values: Record<'days' | 'from' | 'to', string>; set: (p: Record<string, string | null>) => void }) {
  const custom = !!(values.from || values.to)
  return (
    <div className="flex flex-wrap items-end gap-2">
      {PRESETS.map((d) => (
        <Button key={d} size="sm" variant={!custom && (Number(values.days) || 30) === d ? 'secondary' : 'ghost'}
          onClick={() => set({ days: d === 30 ? null : String(d), from: null, to: null })}>
          {d === 365 ? '1 year' : `${d} days`}
        </Button>
      ))}
      <label className="ml-2 text-xs text-muted-foreground">From
        <Input type="date" className="mt-1 h-8 w-40" value={values.from} onChange={(e) => set({ from: e.target.value, days: null })} />
      </label>
      <label className="text-xs text-muted-foreground">To
        <Input type="date" className="mt-1 h-8 w-40" value={values.to} onChange={(e) => set({ to: e.target.value, days: null })} />
      </label>
    </div>
  )
}

function ReportCard({ title, children, onExport, loading, error }: {
  title: ReactNode; children: ReactNode; onExport?: () => void; loading?: boolean; error?: unknown
}) {
  return (
    <Card className={cn(loading && 'opacity-60 transition-opacity')}>
      <CardHeader className="flex flex-row items-center justify-between gap-2">
        <CardTitle className="text-base">{title}</CardTitle>
        {onExport && <Button size="sm" variant="outline" onClick={onExport}><Download className="size-4" aria-hidden /> CSV</Button>}
      </CardHeader>
      <CardContent>{error ? <p className="text-sm text-destructive">Could not load this report.</p> : children}</CardContent>
    </Card>
  )
}

function Num({ children, className }: { children: ReactNode; className?: string }) {
  return <TableCell className={cn('text-right tabular-nums', className)}>{children}</TableCell>
}

function Th({ children, right }: { children: ReactNode; right?: boolean }) {
  return <TableHead className={right ? 'text-right' : undefined}>{children}</TableHead>
}

function Empty({ cols, text }: { cols: number; text: string }) {
  return <TableRow><TableCell colSpan={cols} className="py-8 text-center text-muted-foreground">{text}</TableCell></TableRow>
}

// ---- sales trend -----------------------------------------------------------------------------

const TREND_CSV: CsvColumn<TrendPoint>[] = [
  { header: 'Day', value: (p) => p.day }, { header: 'Bills', value: (p) => p.orders }, { header: 'Units', value: (p) => p.units },
  { header: 'Net sales', value: (p) => p.netSales }, { header: 'Gross profit', value: (p) => p.grossProfit },
  { header: '7-day average', value: (p) => p.netSales7dAvg },
]

function TrendReport({ storeId, storeCode, range }: { storeId: number; storeCode: string; range: DateRange }) {
  const q = useSalesTrend(storeId, range)
  const points = q.data?.points ?? []
  const total = points.reduce((a, p) => ({ net: a.net + num(p.netSales), profit: a.profit + num(p.grossProfit), orders: a.orders + p.orders, units: a.units + p.units }),
    { net: 0, profit: 0, orders: 0, units: 0 })
  return (
    <div className="space-y-4">
      <div className="grid gap-4 sm:grid-cols-4">
        <Stat label="Net sales" value={q.data ? money(total.net) : '…'} />
        <Stat label="Bills" value={q.data ? count(total.orders) : '…'} hint={total.orders ? `${money(total.net / total.orders)} average` : undefined} />
        <Stat label="Units sold" value={q.data ? count(total.units) : '…'} />
        <Stat label="Gross profit" value={q.data ? money(total.profit) : '…'} />
      </div>
      <ReportCard title={q.data ? `${day(q.data.range.from)} – ${day(q.data.range.to)}` : 'Sales trend'} loading={q.isPlaceholderData} error={q.error}
        onExport={q.data ? () => downloadCsv(`sales-trend-${storeCode}-${q.data.range.from}-${q.data.range.to}.csv`, points, TREND_CSV) : undefined}>
        {q.data && <SalesTrendChart points={points} height={300} />}
        <details className="mt-4">
          <summary className="cursor-pointer text-sm text-muted-foreground">Show as a table</summary>
          <Table className="mt-2">
            <TableHeader><TableRow><Th>Day</Th><Th right>Bills</Th><Th right>Units</Th><Th right>Net sales</Th><Th right>Gross profit</Th><Th right>7-day avg</Th></TableRow></TableHeader>
            <TableBody>
              {[...points].reverse().map((p) => (
                <TableRow key={p.day}>
                  <TableCell>{day(p.day)}</TableCell><Num>{count(p.orders)}</Num><Num>{count(p.units)}</Num>
                  <Num>{money(num(p.netSales))}</Num><Num>{money(num(p.grossProfit))}</Num><Num className="text-muted-foreground">{money(num(p.netSales7dAvg))}</Num>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </details>
      </ReportCard>
    </div>
  )
}

export function Stat({ label, value, hint, tone }: { label: string; value: string; hint?: ReactNode; tone?: 'up' | 'down' }) {
  return (
    <Card>
      <CardContent className="py-4">
        <div className="text-sm text-muted-foreground">{label}</div>
        <div className="mt-1 text-2xl font-semibold tabular-nums">{value}</div>
        {hint && <div className={cn('mt-1 text-xs text-muted-foreground', tone === 'up' && 'text-emerald-700 dark:text-emerald-400', tone === 'down' && 'text-destructive')}>{hint}</div>}
      </CardContent>
    </Card>
  )
}

// ---- best sellers (ABC) ----------------------------------------------------------------------

const ABC_TONE: Record<string, string> = {
  A: 'bg-sky-100 dark:bg-sky-950/60 text-sky-900 dark:text-sky-200',
  B: 'bg-muted text-foreground',
  C: 'bg-transparent text-muted-foreground border',
}

const TOP_CSV: CsvColumn<TopProduct>[] = [
  { header: 'Rank', value: (r) => r.rank }, { header: 'SKU', value: (r) => r.sku }, { header: 'Product', value: (r) => r.productName },
  { header: 'Variant', value: (r) => r.variantName }, { header: 'Units', value: (r) => r.units }, { header: 'Net sales', value: (r) => r.netSales },
  { header: 'Gross profit', value: (r) => r.grossProfit }, { header: 'Share %', value: (r) => r.sharePct },
  { header: 'Cumulative %', value: (r) => r.cumulativeSharePct }, { header: 'ABC', value: (r) => r.abcClass },
]

function TopReport({ storeId, storeCode, range }: { storeId: number; storeCode: string; range: DateRange }) {
  const q = useTopProducts(storeId, range, 200)
  const items = q.data?.items ?? []
  return (
    <ReportCard loading={q.isPlaceholderData} error={q.error}
      title={q.data ? <>Best sellers <span className="font-normal text-muted-foreground">· {count(q.data.itemsSold)} items sold{q.data.itemsSold > items.length ? `, top ${items.length} shown` : ''}</span></> : 'Best sellers'}
      onExport={q.data ? () => downloadCsv(`best-sellers-${storeCode}-${q.data.range.from}-${q.data.range.to}.csv`, items, TOP_CSV) : undefined}>
      <p className="mb-3 text-xs text-muted-foreground">
        <strong>A</strong> items bring in the first 80% of revenue, <strong>B</strong> the next 15%, <strong>C</strong> the rest. Keep A items in stock first.
      </p>
      <Table>
        <TableHeader><TableRow><Th right>#</Th><Th>Item</Th><Th right>Units</Th><Th right>Net sales</Th><Th right>Gross profit</Th><Th right>Share</Th><Th right>Cumulative</Th><Th>Class</Th></TableRow></TableHeader>
        <TableBody>
          {items.map((r) => (
            <TableRow key={r.variantId}>
              <Num className="text-muted-foreground">{r.rank}</Num>
              <TableCell>
                <Link to={`/inventory/${r.variantId}?store=${storeId}`} className="font-medium hover:underline">{r.productName}</Link>
                <div className="text-xs text-muted-foreground">{r.variantName} · {r.sku}</div>
              </TableCell>
              <Num>{count(r.units)}</Num><Num>{money(num(r.netSales))}</Num><Num>{money(num(r.grossProfit))}</Num>
              <Num>{pct(r.sharePct)}</Num><Num className="text-muted-foreground">{pct(r.cumulativeSharePct)}</Num>
              <TableCell><Badge className={ABC_TONE[r.abcClass]}>{r.abcClass}</Badge></TableCell>
            </TableRow>
          ))}
          {q.data && items.length === 0 && <Empty cols={8} text="Nothing sold in this period." />}
        </TableBody>
      </Table>
    </ReportCard>
  )
}

// ---- slow movers -----------------------------------------------------------------------------

function SlowReport({ storeId, storeCode }: { storeId: number; storeCode: string }) {
  const { values, set } = useSearchState(['window', 'cover'] as const)
  const windowDays = Number(values.window) || 60
  const minCoverDays = Number(values.cover) || 120
  const q = useSlowMovers(storeId, { windowDays, minCoverDays })
  const items = q.data?.items ?? []
  return (
    <ReportCard loading={q.isPlaceholderData} error={q.error}
      title={q.data ? <>Slow movers <span className="font-normal text-muted-foreground">· {money(num(q.data.totalValue))} tied up at cost</span></> : 'Slow movers'}
      onExport={q.data ? () => downloadCsv(`slow-movers-${storeCode}.csv`, items, [
        { header: 'SKU', value: (r) => r.sku }, { header: 'Product', value: (r) => r.productName }, { header: 'Variant', value: (r) => r.variantName },
        { header: 'On hand', value: (r) => r.onHand }, { header: `Sold (last ${windowDays} days)`, value: (r) => r.unitsSold },
        { header: 'Days of cover', value: (r) => r.daysOfCover ?? 'no sales' }, { header: 'Stock value', value: (r) => r.stockValue },
        { header: 'Last sold', value: (r) => r.lastSoldAt ?? '' },
      ]) : undefined}>
      <div className="mb-3 flex flex-wrap items-center gap-3 text-sm">
        <label className="flex items-center gap-2">Sales over the last
          <NativeSelect value={windowDays} onChange={(e) => set({ window: e.target.value === '60' ? null : e.target.value })}>
            {[30, 60, 90, 180].map((d) => <option key={d} value={d}>{d} days</option>)}
          </NativeSelect>
        </label>
        <label className="flex items-center gap-2">Stock lasting at least
          <NativeSelect value={minCoverDays} onChange={(e) => set({ cover: e.target.value === '120' ? null : e.target.value })}>
            {[60, 120, 180, 365].map((d) => <option key={d} value={d}>{d} days</option>)}
          </NativeSelect>
        </label>
        <span className="text-xs text-muted-foreground">Most money tied up first. Items with no sales at all are dead stock.</span>
      </div>
      <Table>
        <TableHeader><TableRow><Th>Item</Th><Th right>On hand</Th><Th right>Sold</Th><Th right>Days of cover</Th><Th right>Value at cost</Th><Th>Last sold</Th></TableRow></TableHeader>
        <TableBody>
          {items.map((r) => (
            <TableRow key={r.variantId}>
              <TableCell>
                <Link to={`/inventory/${r.variantId}?store=${storeId}`} className="font-medium hover:underline">{r.productName}</Link>
                <div className="text-xs text-muted-foreground">{r.variantName} · {r.sku}</div>
              </TableCell>
              <Num>{count(r.onHand)}</Num><Num>{count(r.unitsSold)}</Num>
              <Num>{r.daysOfCover == null ? <Badge variant="outline">No sales</Badge> : count(Math.round(num(r.daysOfCover)))}</Num>
              <Num>{money(num(r.stockValue))}</Num>
              <TableCell className="whitespace-nowrap text-muted-foreground">{r.lastSoldAt ? when(r.lastSoldAt) : 'Not in the last year'}</TableCell>
            </TableRow>
          ))}
          {q.data && items.length === 0 && <Empty cols={6} text="Nothing here: everything on the shelf is selling." />}
        </TableBody>
      </Table>
    </ReportCard>
  )
}

// ---- stock valuation -------------------------------------------------------------------------

function ValuationReport({ storeId, storeCode }: { storeId: number; storeCode: string }) {
  const q = useStockValuation(storeId)
  const cats = q.data?.categories ?? []
  const expired = cats.reduce((a, c) => a + num(c.expiredCostValue), 0)
  return (
    <div className="space-y-4">
      <div className="grid gap-4 sm:grid-cols-3">
        <Stat label="Stock at cost" value={q.data ? money(num(q.data.totalCost)) : '…'} />
        <Stat label="Stock at selling price" value={q.data ? money(num(q.data.totalRetail)) : '…'}
          hint={q.data && num(q.data.totalCost) > 0 ? `${pct(100 * (num(q.data.totalRetail) / num(q.data.totalCost) - 1))} markup` : undefined} />
        <Stat label="Expired, still on the shelf" value={q.data ? money(expired) : '…'} tone={expired > 0 ? 'down' : undefined}
          hint={expired > 0 ? <Link to={`/inventory?store=${storeId}&view=expiring`} className="underline">Write it off</Link> : undefined} />
      </div>
      <ReportCard title="Value at cost by category" loading={q.isFetching && !q.data} error={q.error}
        onExport={q.data ? () => downloadCsv(`stock-value-${storeCode}.csv`, cats, [
          { header: 'Category', value: (c) => c.category }, { header: 'Units', value: (c) => c.units },
          { header: 'Value at cost', value: (c) => c.costValue }, { header: 'Value at selling price', value: (c) => c.retailValue },
          { header: 'Expired (at cost)', value: (c) => c.expiredCostValue }, { header: 'Share %', value: (c) => c.sharePct },
        ]) : undefined}>
        {q.data && <HBarChart label="Stock value at cost by category" format={moneyShort}
          rows={cats.map((c) => ({ label: c.category, value: num(c.costValue), detail: pct(c.sharePct) }))} />}
        <details className="mt-4">
          <summary className="cursor-pointer text-sm text-muted-foreground">Show as a table</summary>
          <Table className="mt-2">
            <TableHeader><TableRow><Th>Category</Th><Th right>Units</Th><Th right>At cost</Th><Th right>At selling price</Th><Th right>Expired</Th><Th right>Share</Th></TableRow></TableHeader>
            <TableBody>
              {cats.map((c) => (
                <TableRow key={c.category}>
                  <TableCell>{c.category}</TableCell><Num>{count(c.units)}</Num><Num>{money(num(c.costValue))}</Num>
                  <Num>{money(num(c.retailValue))}</Num><Num className={num(c.expiredCostValue) > 0 ? 'text-destructive' : 'text-muted-foreground'}>{money(num(c.expiredCostValue))}</Num>
                  <Num>{pct(c.sharePct)}</Num>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </details>
      </ReportCard>
    </div>
  )
}

// ---- store comparison (owners) ---------------------------------------------------------------

function StoresReport({ range }: { range: DateRange }) {
  const q = useStoreComparison(range, true)
  const stores = q.data?.stores ?? []
  return (
    <ReportCard loading={q.isPlaceholderData} error={q.error}
      title={q.data ? `Stores · ${day(q.data.range.from)} – ${day(q.data.range.to)}` : 'Stores'}
      onExport={q.data ? () => downloadCsv(`stores-${q.data.range.from}-${q.data.range.to}.csv`, stores, [
        { header: 'Rank', value: (s) => s.rank }, { header: 'Code', value: (s) => s.code }, { header: 'Store', value: (s) => s.name },
        { header: 'Bills', value: (s) => s.orders }, { header: 'Net sales', value: (s) => s.netSales }, { header: 'Average bill', value: (s) => s.avgBasket },
        { header: 'Share %', value: (s) => s.sharePct }, { header: 'Previous period', value: (s) => s.previousNetSales }, { header: 'Growth %', value: (s) => s.growthPct ?? '' },
      ]) : undefined}>
      {q.data && <HBarChart label="Net sales by store" format={moneyShort}
        rows={stores.map((s) => ({ label: s.name, value: num(s.netSales), detail: pct(s.sharePct) }))} />}
      <Table className="mt-4">
        <TableHeader><TableRow><Th right>#</Th><Th>Store</Th><Th right>Bills</Th><Th right>Net sales</Th><Th right>Average bill</Th><Th right>Share</Th><Th right>vs previous period</Th></TableRow></TableHeader>
        <TableBody>
          {stores.map((s) => (
            <TableRow key={s.storeId}>
              <Num className="text-muted-foreground">{s.rank}</Num>
              <TableCell><span className="font-medium">{s.name}</span> <span className="text-xs text-muted-foreground">{s.code}</span></TableCell>
              <Num>{count(s.orders)}</Num><Num>{money(num(s.netSales))}</Num><Num>{money(num(s.avgBasket))}</Num><Num>{pct(s.sharePct)}</Num>
              <Num className={s.growthPct == null ? 'text-muted-foreground' : num(s.growthPct) >= 0 ? 'text-emerald-700 dark:text-emerald-400' : 'text-destructive'}>
                {s.growthPct == null ? '—' : `${num(s.growthPct) >= 0 ? '▲' : '▼'} ${pct(Math.abs(num(s.growthPct)))}`}
              </Num>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </ReportCard>
  )
}
