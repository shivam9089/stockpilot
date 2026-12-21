import { Printer } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { toast } from 'sonner'
import { ActivityTimeline } from '@/components/ActivityTimeline'
import { FormError, NativeSelect } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useSession } from '@/features/auth/session'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { day, money, when } from '@/lib/format'
import type { OrderDetail, PaymentMethod } from '@/lib/types'
import { METHOD_LABEL, openInvoice, useCancelOrder, useOrder, usePayOrder, useReturnItems } from './api'
import { PaymentFields } from './PaymentFields'
import { EMPTY_TENDER, tenderState, toPayments, type Tender } from './tender'
import { StatusBadge } from './StatusBadge'

export function OrderDetailPage() {
  const orderId = Number(useParams().id)
  const order = useOrder(orderId)
  const role = useSession((s) => s.user?.role)
  const [dialog, setDialog] = useState<'return' | 'cancel' | 'pay' | null>(null)
  useDocumentTitle(order.data?.invoiceNo ?? `Order #${orderId}`)

  if (order.isError) return <p className="text-destructive">{toProblem(order.error).detail ?? 'Order not found'}</p>
  if (!order.data) return <p className="text-muted-foreground">Loading…</p>
  const o = order.data
  const manager = role === 'OWNER' || role === 'MANAGER'
  const invoiced = o.invoiceNo != null
  const unpaid = o.status === 'DRAFT' || o.status === 'RESERVED'
  const canReturn = o.status === 'PAID' || o.status === 'PARTIALLY_RETURNED'
  const canCancel = unpaid || (o.status === 'PAID' && manager)
  const print = () => openInvoice(o.id).catch((err) => toast.error(toProblem(err).detail ?? 'Could not open the invoice'))

  return (
    <section className="space-y-4">
      <div>
        <Link to={`/orders?store=${o.storeId}`} className="text-sm text-muted-foreground hover:underline">← Orders · {o.storeName}</Link>
        <div className="mt-2 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <h1 className="text-2xl font-semibold">{o.invoiceNo ?? `Bill #${o.id}`}</h1>
            <StatusBadge status={o.status} />
          </div>
          <div className="flex flex-wrap gap-2">
            {unpaid && <Button onClick={() => setDialog('pay')}>Take payment</Button>}
            {invoiced && <Button variant="outline" onClick={print}><Printer className="size-4" aria-hidden /> Invoice</Button>}
            {canReturn && <Button variant="outline" onClick={() => setDialog('return')}>Return items</Button>}
            {canCancel && <Button variant="outline" className="text-destructive" onClick={() => setDialog('cancel')}>Cancel bill</Button>}
          </div>
        </div>
        <p className="mt-1 text-sm text-muted-foreground">
          Created {when(o.createdAt)}{o.createdByName && <> by {o.createdByName}</>}
          {o.paidAt && <> · paid {when(o.paidAt)}</>}
          {o.reservedUntil && <> · stock held until {when(o.reservedUntil)}</>}
          {o.cancelledAt && <> · cancelled {when(o.cancelledAt)}{o.cancelReason && <> ({o.cancelReason})</>}</>}
        </p>
        {(o.customerName || o.customerPhone || o.customerGstin) && (
          <p className="text-sm">Customer: {[o.customerName, o.customerPhone, o.customerGstin && `GSTIN ${o.customerGstin}`].filter(Boolean).join(' · ')}</p>
        )}
      </div>

      <Card>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Item</TableHead>
                <TableHead className="text-right">Qty</TableHead>
                <TableHead className="text-right">Price</TableHead>
                <TableHead className="text-right">Discount</TableHead>
                <TableHead className="text-right">Taxable</TableHead>
                <TableHead className="text-right">GST</TableHead>
                <TableHead className="text-right">Amount</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {o.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>
                    <Link to={`/inventory/${l.variantId}?store=${o.storeId}`} className="font-medium hover:underline">{l.productName} {l.variantName}</Link>
                    <div className="text-xs text-muted-foreground">
                      {l.sku}{l.hsnCode && <> · HSN {l.hsnCode}</>}
                      {l.allocations.length > 0 && <> · batches {l.allocations.map((a) => `${a.batchNo}${a.expiryDate ? ` (exp ${day(a.expiryDate)})` : ''} × ${a.qty}`).join(', ')}</>}
                    </div>
                    {l.qtyReturned > 0 && <div className="text-xs text-sky-700 dark:text-sky-400">{l.qtyReturned} returned · {money(l.refundedAmount)} refunded</div>}
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{l.qty}</TableCell>
                  <TableCell className="text-right tabular-nums">{money(l.unitPrice)}</TableCell>
                  <TableCell className="text-right tabular-nums">{l.discount > 0 ? money(l.discount) : '—'}</TableCell>
                  <TableCell className="text-right tabular-nums">{money(l.taxableValue)}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {money(l.cgst + l.sgst + l.igst)}<div className="text-xs text-muted-foreground">{l.gstRate}%</div>
                  </TableCell>
                  <TableCell className="text-right font-medium tabular-nums">{money(l.lineTotal)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <div className="grid gap-4 md:grid-cols-2">
        <Card>
          <CardHeader><CardTitle className="text-base">Totals</CardTitle></CardHeader>
          <CardContent>
            <dl className="grid grid-cols-2 gap-y-1 text-sm">
              <dt className="text-muted-foreground">Taxable value</dt><dd className="text-right tabular-nums">{money(o.subtotal)}</dd>
              {o.interstate ? (
                <><dt className="text-muted-foreground">IGST (place of supply {o.placeOfSupply})</dt><dd className="text-right tabular-nums">{money(o.igstTotal)}</dd></>
              ) : (
                <>
                  <dt className="text-muted-foreground">CGST</dt><dd className="text-right tabular-nums">{money(o.cgstTotal)}</dd>
                  <dt className="text-muted-foreground">SGST</dt><dd className="text-right tabular-nums">{money(o.sgstTotal)}</dd>
                </>
              )}
              {o.discountTotal > 0 && <><dt className="text-muted-foreground">Discounts (included)</dt><dd className="text-right tabular-nums">{money(o.discountTotal)}</dd></>}
              <dt className="text-muted-foreground">Round off</dt><dd className="text-right tabular-nums">{money(o.roundOff)}</dd>
              <dt className="font-semibold">Total</dt><dd className="text-right text-lg font-semibold tabular-nums">{money(o.grandTotal)}</dd>
              {o.changeDue > 0 && <><dt className="text-muted-foreground">Tendered / change</dt><dd className="text-right tabular-nums">{money(o.amountTendered)} / {money(o.changeDue)}</dd></>}
              {o.refundedTotal > 0 && <><dt className="text-muted-foreground">Refunded</dt><dd className="text-right tabular-nums">−{money(o.refundedTotal)}</dd></>}
            </dl>
          </CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle className="text-base">Payments & returns</CardTitle></CardHeader>
          <CardContent className="space-y-3 text-sm">
            {o.payments.length === 0 && <p className="text-muted-foreground">Nothing paid yet.</p>}
            <ul className="space-y-1">
              {o.payments.map((p) => (
                <li key={p.id} className="flex justify-between">
                  <span>{p.kind === 'REFUND' ? 'Refund' : 'Paid'} · {METHOD_LABEL[p.method]}{p.reference && <span className="text-muted-foreground"> · {p.reference}</span>}
                    <span className="text-muted-foreground"> · {when(p.createdAt)}</span></span>
                  <span className={`tabular-nums ${p.kind === 'REFUND' ? 'text-destructive' : ''}`}>{p.kind === 'REFUND' ? '−' : ''}{money(p.amount)}</span>
                </li>
              ))}
            </ul>
            {o.returns.map((r) => (
              <div key={r.id} className="rounded-md border p-2">
                <div className="flex justify-between"><span>Return · {when(r.createdAt)}</span><span className="tabular-nums">{money(r.refundTotal)}</span></div>
                <div className="text-xs text-muted-foreground">
                  {r.lines.map((rl) => `${o.lines.find((l) => l.id === rl.orderLineId)?.productName ?? 'Item'} × ${rl.qty}`).join(', ')}
                  {r.reason && <> · {r.reason}</>}
                </div>
              </div>
            ))}
          </CardContent>
        </Card>
      </div>

      <ActivityTimeline entries={o.activity} />

      {dialog === 'pay' && <PayDialog order={o} onClose={() => setDialog(null)} />}
      {dialog === 'return' && <ReturnDialog order={o} manager={manager} onClose={() => setDialog(null)} />}
      {dialog === 'cancel' && <CancelDialog order={o} onClose={() => setDialog(null)} />}
    </section>
  )
}

function PayDialog({ order, onClose }: { order: OrderDetail; onClose: () => void }) {
  const pay = usePayOrder(order.id)
  const [tender, setTender] = useState<Tender>(EMPTY_TENDER)
  const [error, setError] = useState<string | null>(null)
  const state = tenderState(order.grandTotal, tender)
  const submit = async () => {
    setError(null)
    try {
      const paid = await pay.mutateAsync(toPayments(tender))
      toast.success(`Paid · invoice ${paid.invoiceNo}`, paid.changeDue > 0 ? { description: `Change to give: ${money(paid.changeDue)}` } : undefined)
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Payment failed')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Take payment · {money(order.grandTotal)}</DialogTitle>
          <DialogDescription>{order.status === 'RESERVED' ? 'The stock is already set aside for this bill.' : 'Stock is checked when you take payment.'}</DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <PaymentFields idPrefix="order-pay" total={order.grandTotal} value={tender} onChange={setTender} />
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Back</Button>
          <Button disabled={!state.ok || pay.isPending} onClick={submit}>{pay.isPending ? 'Charging…' : `Charge ${money(order.grandTotal)}`}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function ReturnDialog({ order, manager, onClose }: { order: OrderDetail; manager: boolean; onClose: () => void }) {
  const ret = useReturnItems(order.id)
  const returnable = order.lines.filter((l) => l.qty > l.qtyReturned)
  const [qty, setQty] = useState<Record<number, string>>({})
  const [method, setMethod] = useState<PaymentMethod>('CASH')
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const chosen = returnable.map((l) => ({ line: l, qty: Number(qty[l.id] || 0) })).filter((x) => x.qty > 0)
  // Estimate as the server computes it: pro rata of what was paid for the line.
  const estimate = chosen.reduce((s, x) => s + (x.qty + x.line.qtyReturned === x.line.qty
    ? x.line.lineTotal - x.line.refundedAmount : Math.round((x.line.lineTotal * x.qty / x.line.qty) * 100) / 100), 0)
  const invalid = chosen.some((x) => !Number.isInteger(x.qty) || x.qty > x.line.qty - x.line.qtyReturned)

  const submit = async () => {
    setError(null)
    try {
      await ret.mutateAsync({ lines: chosen.map((x) => ({ lineId: x.line.id, qty: x.qty })), refundMethod: method, ...(reason.trim() ? { reason: reason.trim() } : {}) })
      toast.success('Return recorded, stock is back on the shelf')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Return failed')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>Return items</DialogTitle>
          <DialogDescription>
            Units go back into the batches they were sold from.{!manager && ' Returns after the day of sale need a manager.'}
          </DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-2">
          {returnable.map((l) => (
            <div key={l.id} className="grid grid-cols-[1fr_5rem] items-center gap-3">
              <Label htmlFor={`ret-${l.id}`} className="font-normal">
                {l.productName} {l.variantName}
                <span className="block text-xs text-muted-foreground">{l.qty - l.qtyReturned} of {l.qty} can be returned · {money(l.lineTotal / l.qty)} each</span>
              </Label>
              <Input id={`ret-${l.id}`} inputMode="numeric" placeholder="0" className="text-right" value={qty[l.id] ?? ''}
                onChange={(e) => setQty((q) => ({ ...q, [l.id]: e.target.value }))} />
            </div>
          ))}
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          <div className="grid gap-1.5">
            <Label htmlFor="ret-method">Refund by</Label>
            <NativeSelect id="ret-method" value={method} onChange={(e) => setMethod(e.target.value as PaymentMethod)}>
              {(Object.keys(METHOD_LABEL) as PaymentMethod[]).map((m) => <option key={m} value={m}>{METHOD_LABEL[m]}</option>)}
            </NativeSelect>
          </div>
          <div className="grid gap-1.5">
            <Label htmlFor="ret-reason">Reason (optional)</Label>
            <Input id="ret-reason" value={reason} maxLength={200} onChange={(e) => setReason(e.target.value)} />
          </div>
        </div>
        <DialogFooter className="items-center">
          <span className="mr-auto text-sm">Refund about <strong className="tabular-nums">{money(estimate)}</strong></span>
          <Button variant="outline" onClick={onClose}>Back</Button>
          <Button disabled={chosen.length === 0 || invalid || ret.isPending} onClick={submit}>Record return</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function CancelDialog({ order, onClose }: { order: OrderDetail; onClose: () => void }) {
  const cancel = useCancelOrder(order.id)
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const paid = order.status === 'PAID'
  const submit = async () => {
    setError(null)
    try {
      await cancel.mutateAsync(reason.trim())
      toast.success(paid ? 'Bill cancelled: stock restocked, payments refunded' : 'Bill cancelled')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not cancel')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Cancel this bill?</DialogTitle>
          <DialogDescription>
            {paid ? `Every item goes back into stock and ${money(order.grandTotal)} is recorded as refunded. The invoice number stays used.`
              : order.status === 'RESERVED' ? 'The stock held for it is released.' : 'Nothing was reserved or paid yet.'}
          </DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-1.5">
          <Label htmlFor="cancel-reason">Reason{paid ? '' : ' (optional)'}</Label>
          <Input id="cancel-reason" value={reason} maxLength={200} autoFocus onChange={(e) => setReason(e.target.value)} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Keep it</Button>
          <Button variant="destructive" disabled={cancel.isPending || (paid && !reason.trim())} onClick={submit}>Cancel bill</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
