import { Minus, Plus } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { ExpiryBadge } from '@/components/ExpiryBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { usePermissions } from '@/hooks/usePermissions'
import { toProblem } from '@/lib/api'
import { money, todayIso } from '@/lib/format'
import { useStockDetail, useStockSummary } from './api'
import { AdjustStockDialog } from './AdjustStockDialog'
import { MovementsTable } from './MovementsTable'

export function StockItemPage() {
  const variantId = Number(useParams().variantId)
  const { store } = useCurrentStore()
  const { adjustStock } = usePermissions()
  const detail = useStockDetail(store?.id, variantId)
  const summary = useStockSummary(store?.id)
  const [mode, setMode] = useState<'add' | 'remove' | null>(null)
  useDocumentTitle(detail.data?.item.productName ?? 'Stock')
  const today = summary.data?.today ?? todayIso()

  if (!store) return null
  if (detail.isError) return <p role="alert">{toProblem(detail.error).detail}</p>
  if (!detail.data) return <p className="text-muted-foreground">Loading…</p>
  const { item, batches, recentMovements } = detail.data

  return (
    <section className="space-y-6">
      <div>
        <Link to={`/inventory?store=${store.id}`} className="text-sm text-muted-foreground hover:underline">← Inventory · {store.name}</Link>
        <div className="mt-2 flex flex-wrap items-start justify-between gap-3">
          <div>
            <h1 className="text-2xl font-semibold">{item.productName}</h1>
            <p className="text-sm text-muted-foreground">
              {item.variantName} · <span className="font-mono">{item.sku}</span> ·{' '}
              <Link to={`/products/${item.productId}`} className="underline">Product details</Link>
            </p>
          </div>
          {adjustStock && (
            <div className="flex gap-2">
              <Button onClick={() => setMode('add')}><Plus className="size-4" aria-hidden /> Add stock</Button>
              <Button variant="outline" disabled={item.available === 0} onClick={() => setMode('remove')}>
                <Minus className="size-4" aria-hidden /> Remove stock
              </Button>
            </div>
          )}
        </div>
      </div>

      <div className="grid gap-4 sm:grid-cols-4">
        <Stat label="On hand" value={item.onHand} />
        <Stat label="Reserved" value={item.reserved} />
        <Stat label="Available" value={item.available} badge={item.lowStock ? 'Low stock' : undefined} />
        <Stat label="Stock value (cost)" value={money(batches.reduce((s, b) => s + b.qtyOnHand * b.costPrice, 0))} />
      </div>

      {item.tracksExpiry && (
        <div className="space-y-3">
          <h2 className="text-lg font-medium">Batches</h2>
          <div className="rounded-lg border bg-background">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Batch</TableHead>
                  <TableHead>Expiry</TableHead>
                  <TableHead className="text-right">Qty</TableHead>
                  <TableHead className="text-right">Unit cost</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {batches.length === 0 && <TableRow><TableCell colSpan={4} className="text-muted-foreground">No stock.</TableCell></TableRow>}
                {batches.map((b) => (
                  <TableRow key={b.id}>
                    <TableCell className="font-mono text-sm">{b.batchNo}</TableCell>
                    <TableCell><ExpiryBadge expiry={b.expiryDate} today={today} /></TableCell>
                    <TableCell className="text-right tabular-nums">{b.qtyOnHand}</TableCell>
                    <TableCell className="text-right tabular-nums">{money(b.costPrice)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </div>
      )}

      <div className="space-y-3">
        <div className="flex items-center justify-between">
          <h2 className="text-lg font-medium">Recent movements</h2>
          <Link to={`/inventory/movements?store=${store.id}&variantId=${variantId}`} className="text-sm underline">Full ledger</Link>
        </div>
        <MovementsTable rows={recentMovements} showItem={false} />
      </div>

      {mode && <AdjustStockDialog storeId={store.id} detail={detail.data} mode={mode} onClose={() => setMode(null)} />}
    </section>
  )
}

function Stat({ label, value, badge }: { label: string; value: string | number; badge?: string }) {
  return (
    <Card>
      <CardHeader><CardTitle className="text-sm font-medium text-muted-foreground">{label}</CardTitle></CardHeader>
      <CardContent className="flex items-center gap-2 text-2xl font-semibold tabular-nums">
        {value} {badge && <Badge variant="destructive">{badge}</Badge>}
      </CardContent>
    </Card>
  )
}
