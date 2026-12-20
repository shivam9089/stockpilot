import { Plus, Search } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Pagination } from '@/components/Pagination'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDebounced } from '@/hooks/useDebounced'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { usePermissions } from '@/hooks/usePermissions'
import { money } from '@/lib/format'
import { useSearchState } from '@/lib/useSearchState'
import { useCategories, useProducts } from './api'

export function ProductsPage() {
  useDocumentTitle('Products')
  const { editCatalog } = usePermissions()
  const { values, page, set } = useSearchState(['q', 'categoryId', 'active', 'sort'] as const)
  const [search, setSearch] = useState(values.q)
  const debounced = useDebounced(search)
  useEffect(() => { if (debounced !== values.q) set({ q: debounced }) }, [debounced, values.q, set])

  const categories = useCategories()
  const products = useProducts({ ...values, page })

  return (
    <section className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">Products</h1>
        {editCatalog && (
          <div className="flex gap-2">
            <Button variant="outline" render={<Link to="/catalog/import" />}>Import CSV</Button>
            <Button render={<Link to="/products/new" />}><Plus className="size-4" aria-hidden /> New product</Button>
          </div>
        )}
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <div className="relative w-full max-w-sm">
          <Search className="pointer-events-none absolute top-2.5 left-2.5 size-4 text-muted-foreground" aria-hidden />
          <Input className="pl-8" placeholder="Name, brand, SKU or barcode" aria-label="Search products"
            value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
        <NativeSelect aria-label="Category" value={values.categoryId} onChange={(e) => set({ categoryId: e.target.value })}>
          <option value="">All categories</option>
          {categories.data?.map((c) => <option key={c.id} value={c.id}>{c.name} ({c.productCount})</option>)}
        </NativeSelect>
        <NativeSelect aria-label="Status" value={values.active} onChange={(e) => set({ active: e.target.value })}>
          <option value="">Active</option>
          <option value="false">Archived</option>
        </NativeSelect>
        <NativeSelect aria-label="Sort" value={values.sort} onChange={(e) => set({ sort: e.target.value })}>
          <option value="">Name A–Z</option>
          <option value="-name">Name Z–A</option>
          <option value="-updatedAt">Recently changed</option>
          <option value="-createdAt">Newest</option>
        </NativeSelect>
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Product</TableHead>
              <TableHead>Category</TableHead>
              <TableHead className="text-right">Variants</TableHead>
              <TableHead className="text-right">Price</TableHead>
              <TableHead className="text-right">GST</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody className={products.isPlaceholderData ? 'opacity-60' : undefined}>
            {products.isPending && <TableRow><TableCell colSpan={5}>Loading…</TableCell></TableRow>}
            {products.data?.items.length === 0 && (
              <TableRow><TableCell colSpan={5} className="py-8 text-center text-muted-foreground">No products match.</TableCell></TableRow>
            )}
            {products.data?.items.map((p) => (
              <TableRow key={p.id}>
                <TableCell>
                  <Link to={`/products/${p.id}`} className="font-medium hover:underline">{p.name}</Link>
                  <div className="text-xs text-muted-foreground">
                    {p.brand ?? 'No brand'} · <span className="font-mono">{p.skus.slice(0, 3).join(', ')}{p.skus.length > 3 ? '…' : ''}</span>
                    {p.tracksExpiry && <Badge variant="outline" className="ml-2">Expiry tracked</Badge>}
                  </div>
                </TableCell>
                <TableCell>{p.category?.name ?? <span className="text-muted-foreground">—</span>}</TableCell>
                <TableCell className="text-right tabular-nums">{p.variantCount}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {p.minPrice == null ? '—' : p.minPrice === p.maxPrice ? money(p.minPrice) : `${money(p.minPrice)} – ${money(p.maxPrice)}`}
                </TableCell>
                <TableCell className="text-right tabular-nums">{p.gstRate}%</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {products.data && <Pagination {...products.data} onPage={(p) => set({ page: p })} />}
    </section>
  )
}
