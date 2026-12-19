import { Search } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { ExpiryBadge } from '@/components/ExpiryBadge'
import { NativeSelect } from '@/components/forms'
import { Pagination } from '@/components/Pagination'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCategories } from '@/features/catalog/api'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDebounced } from '@/hooks/useDebounced'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { money } from '@/lib/format'
import { useSearchState } from '@/lib/useSearchState'
import { cn } from '@/lib/utils'
import { useStock, useStockSummary } from './api'

const VIEWS = [
  { key: '', label: 'All items' },
  { key: 'low', label: 'Low stock' },
  { key: 'expiring', label: 'Expiring in 30 days' },
] as const

export function InventoryPage() {
  useDocumentTitle('Inventory')
  const { store } = useCurrentStore()
  const { values, page, set } = useSearchState(['q', 'categoryId', 'view', 'sort'] as const)
  const [search, setSearch] = useState(values.q)
  const debounced = useDebounced(search)
  useEffect(() => { if (debounced !== values.q) set({ q: debounced }) }, [debounced, values.q, set])

  const categories = useCategories()
  const summary = useStockSummary(store?.id)
  const stock = useStock(store?.id, {
    q: values.q, categoryId: values.categoryId, sort: values.sort, page,
    lowStock: values.view === 'low' ? 'true' : '', expiringWithinDays: values.view === 'expiring' ? '30' : '',
  })
  const today = summary.data?.today ?? ''

  if (!store) return <p className="text-muted-foreground">You are not assigned to any store.</p>

  return (
    <section className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">Inventory <span className="text-muted-foreground">· {store.name}</span></h1>
        <Button variant="outline" render={<Link to={`/inventory/movements?store=${store.id}`} />}>Stock ledger</Button>
      </div>

      <div className="flex flex-wrap gap-2" role="tablist" aria-label="Inventory views">
        {VIEWS.map((v) => {
          const n = v.key === 'low' ? summary.data?.lowStock : v.key === 'expiring' ? summary.data?.expiringSoon : undefined
          return (
            <button key={v.key} role="tab" aria-selected={values.view === v.key} onClick={() => set({ view: v.key })}
              className={cn('rounded-full border px-3 py-1 text-sm', values.view === v.key ? 'border-foreground bg-foreground text-background' : 'bg-background hover:bg-muted')}>
              {v.label}{n != null && ` (${n})`}
            </button>
          )
        })}
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <div className="relative w-full max-w-sm">
          <Search className="pointer-events-none absolute top-2.5 left-2.5 size-4 text-muted-foreground" aria-hidden />
          <Input className="pl-8" placeholder="Name, brand, SKU or barcode" aria-label="Search stock"
            value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
        <NativeSelect aria-label="Category" value={values.categoryId} onChange={(e) => set({ categoryId: e.target.value })}>
          <option value="">All categories</option>
          {categories.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </NativeSelect>
        <NativeSelect aria-label="Sort" value={values.sort} onChange={(e) => set({ sort: e.target.value })}>
          <option value="">Name</option>
          <option value="onHand">Lowest stock first</option>
          <option value="-onHand">Highest stock first</option>
        </NativeSelect>
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Item</TableHead>
              <TableHead>Category</TableHead>
              <TableHead className="text-right">On hand</TableHead>
              <TableHead className="text-right">Available</TableHead>
              <TableHead className="text-right">Reorder at</TableHead>
              <TableHead>Next expiry</TableHead>
              <TableHead className="text-right">Price</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody className={stock.isPlaceholderData ? 'opacity-60' : undefined}>
            {stock.isPending && <TableRow><TableCell colSpan={7}>Loading…</TableCell></TableRow>}
            {stock.data?.items.length === 0 && (
              <TableRow><TableCell colSpan={7} className="py-8 text-center text-muted-foreground">Nothing here.</TableCell></TableRow>
            )}
            {stock.data?.items.map((r) => (
              <TableRow key={r.variantId}>
                <TableCell>
                  <Link to={`/inventory/${r.variantId}?store=${store.id}`} className="font-medium hover:underline">
                    {r.productName}
                  </Link>
                  <div className="text-xs text-muted-foreground">{r.variantName} · <span className="font-mono">{r.sku}</span></div>
                </TableCell>
                <TableCell className="text-sm">{r.category ?? '—'}</TableCell>
                <TableCell className="text-right tabular-nums">{r.stocked ? r.onHand : '—'}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {r.stocked ? (
                    <>
                      <span className={r.lowStock ? 'font-medium text-destructive' : undefined}>{r.available}</span>
                      {r.lowStock && <Badge variant="destructive" className="ml-2">Low</Badge>}
                    </>
                  ) : <span className="text-muted-foreground">Not stocked</span>}
                </TableCell>
                <TableCell className="text-right tabular-nums text-muted-foreground">{r.reorderLevel || '—'}</TableCell>
                <TableCell>{r.tracksExpiry ? <ExpiryBadge expiry={r.nextExpiry} today={today} /> : <span className="text-muted-foreground">n/a</span>}</TableCell>
                <TableCell className="text-right tabular-nums">{money(r.sellPrice)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {stock.data && <Pagination {...stock.data} onPage={(p) => set({ page: p })} />}
    </section>
  )
}
