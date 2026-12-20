import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { NativeSelect } from '@/components/forms'
import { Pagination } from '@/components/Pagination'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDebounced } from '@/hooks/useDebounced'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { money, when } from '@/lib/format'
import type { OrderStatus } from '@/lib/types'
import { useSearchState } from '@/lib/useSearchState'
import { STATUS_LABEL, useOrders, useSalesSummary } from './api'
import { StatusBadge } from './StatusBadge'

export function OrdersPage() {
  useDocumentTitle('Orders')
  const { store } = useCurrentStore()
  const navigate = useNavigate()
  const { values, page, set } = useSearchState(['status', 'q', 'from', 'to'] as const)
  const [text, setText] = useState(values.q)
  const q = useDebounced(text, 300)
  useEffect(() => { if (q !== values.q) set({ q }) }, [q, values.q, set])
  const orders = useOrders(store?.id, { status: values.status as OrderStatus | '', q: values.q, from: values.from, to: values.to, page })
  const summary = useSalesSummary(store?.id)
  if (!store) return null
  const s = summary.data

  return (
    <section className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">Orders <span className="text-muted-foreground">· {store.name}</span></h1>
          {s && (
            <p className="text-sm text-muted-foreground">
              Today: {s.orders} bills · net {money(s.net)} (cash {money(s.cash)}, UPI {money(s.upi)}, card {money(s.card)})
              {s.refunds > 0 && <> · refunds {money(s.refunds)}</>}
            </p>
          )}
        </div>
        <Button render={<Link to={`/pos?store=${store.id}`} />}>Open POS</Button>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <Input aria-label="Search orders" placeholder="Invoice no, customer or phone" className="w-64" value={text} onChange={(e) => setText(e.target.value)} />
        <NativeSelect aria-label="Status" value={values.status} onChange={(e) => set({ status: e.target.value })}>
          <option value="">All statuses</option>
          {(Object.keys(STATUS_LABEL) as OrderStatus[]).map((st) => <option key={st} value={st}>{STATUS_LABEL[st]}</option>)}
        </NativeSelect>
        <label className="flex items-center gap-1 text-sm text-muted-foreground">From
          <Input type="date" className="w-40" value={values.from} onChange={(e) => set({ from: e.target.value })} />
        </label>
        <label className="flex items-center gap-1 text-sm text-muted-foreground">To
          <Input type="date" className="w-40" value={values.to} onChange={(e) => set({ to: e.target.value })} />
        </label>
      </div>

      <Card className={orders.isPlaceholderData ? 'opacity-60' : undefined}>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Bill</TableHead>
                <TableHead>Time</TableHead>
                <TableHead>Customer</TableHead>
                <TableHead className="text-right">Items</TableHead>
                <TableHead className="text-right">Total</TableHead>
                <TableHead>Status</TableHead>
                <TableHead>By</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {orders.data?.items.map((o) => (
                <TableRow key={o.id} className="cursor-pointer" onClick={() => navigate(`/orders/${o.id}`)}>
                  <TableCell>
                    <Link to={`/orders/${o.id}`} className="font-medium hover:underline" onClick={(e) => e.stopPropagation()}>
                      {o.invoiceNo ?? `#${o.id}`}
                    </Link>
                  </TableCell>
                  <TableCell className="whitespace-nowrap text-muted-foreground">{when(o.createdAt)}</TableCell>
                  <TableCell>{o.customerName ?? o.customerPhone ?? <span className="text-muted-foreground">Walk-in</span>}</TableCell>
                  <TableCell className="text-right tabular-nums">{o.itemCount}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {money(o.grandTotal)}
                    {o.refundedTotal > 0 && <div className="text-xs text-muted-foreground">−{money(o.refundedTotal)} refunded</div>}
                  </TableCell>
                  <TableCell><StatusBadge status={o.status} /></TableCell>
                  <TableCell className="text-muted-foreground">{o.createdByName ?? '—'}</TableCell>
                </TableRow>
              ))}
              {orders.data?.items.length === 0 && (
                <TableRow><TableCell colSpan={7} className="py-8 text-center text-muted-foreground">No orders match.</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
      {orders.data && <Pagination {...orders.data} onPage={(p) => set({ page: p })} />}
    </section>
  )
}
