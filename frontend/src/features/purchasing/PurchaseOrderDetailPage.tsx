import { FileText, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { toast } from 'sonner'
import { ActivityTimeline } from '@/components/ActivityTimeline'
import { FormError } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { day, money, when } from '@/lib/format'
import { openPdf } from '@/lib/pdf'
import type { PoDetail } from '@/lib/types'
import { PO_STATUS_LABEL, PO_TONE, usePoAction, usePurchaseOrder, type ReceiptLineInput } from './api'

export function PurchaseOrderDetailPage() {
  const id = Number(useParams().id)
  const po = usePurchaseOrder(id)
  const action = usePoAction(id)
  const [dialog, setDialog] = useState<'receive' | 'cancel' | null>(null)
  useDocumentTitle(po.data?.number ?? 'Purchase order')
  if (po.isError) return <p className="text-destructive">{toProblem(po.error).detail ?? 'Purchase order not found'}</p>
  if (!po.data) return <p className="text-muted-foreground">Loading…</p>
  const p = po.data
  const canReceive = p.status === 'SENT' || p.status === 'PARTIALLY_RECEIVED'
  const canCancel = p.status === 'DRAFT' || p.status === 'SENT' || p.status === 'PARTIALLY_RECEIVED'
  const run = async (fn: () => Promise<unknown>, ok: string) => {
    try { await fn(); toast.success(ok) } catch (err) { toast.error(toProblem(err).detail ?? 'Something went wrong') }
  }

  return (
    <section className="space-y-4">
      <div>
        <Link to={`/purchase-orders?store=${p.storeId}`} className="text-sm text-muted-foreground hover:underline">← Purchase orders · {p.storeName}</Link>
        <div className="mt-2 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <h1 className="text-2xl font-semibold">{p.number}</h1>
            <Badge className={PO_TONE[p.status]}>{PO_STATUS_LABEL[p.status]}</Badge>
          </div>
          <div className="flex flex-wrap gap-2">
            {p.status === 'DRAFT' && (
              <Button disabled={action.isPending} onClick={() => run(() => action.mutateAsync({ action: 'send' }),
                p.supplier.email ? `Emailed to ${p.supplier.email}` : 'Marked as sent')}>
                {p.supplier.email ? 'Send to supplier' : 'Mark as sent'}
              </Button>
            )}
            {canReceive && <Button onClick={() => setDialog('receive')}>Receive delivery</Button>}
            <Button variant="outline" onClick={() => openPdf(`/purchase-orders/${p.id}/pdf`).catch(() => toast.error('Could not open the PDF'))}>
              <FileText className="size-4" aria-hidden /> PDF
            </Button>
            {canCancel && (
              <Button variant="outline" className="text-destructive" onClick={() => setDialog('cancel')}>
                {p.status === 'PARTIALLY_RECEIVED' ? 'Close short' : 'Cancel order'}
              </Button>
            )}
          </div>
        </div>
        <p className="mt-1 text-sm text-muted-foreground">
          {p.supplier.name}{p.supplier.email && <> · {p.supplier.email}</>}{p.supplier.phone && <> · {p.supplier.phone}</>}
          {p.expectedDate && <> · needed by {day(p.expectedDate)}</>}{p.sentAt && <> · sent {when(p.sentAt)}</>}
          {p.closeReason && <> · {p.closeReason}</>}
        </p>
        {p.note && <p className="text-sm">Note: {p.note}</p>}
      </div>

      <Card>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Item</TableHead>
                <TableHead className="text-right">Ordered</TableHead>
                <TableHead className="text-right">Received</TableHead>
                <TableHead className="text-right">Unit cost</TableHead>
                <TableHead className="text-right">Amount</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {p.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>
                    <Link to={`/inventory/${l.variantId}?store=${p.storeId}`} className="font-medium hover:underline">{l.productName} {l.variantName}</Link>
                    <div className="text-xs text-muted-foreground">{l.sku}{l.tracksExpiry && ' · tracks expiry'}</div>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{l.qtyOrdered}</TableCell>
                  <TableCell className={`text-right tabular-nums ${l.qtyReceived === l.qtyOrdered ? 'text-emerald-700 dark:text-emerald-400' : ''}`}>{l.qtyReceived}</TableCell>
                  <TableCell className="text-right tabular-nums">{money(l.unitCost)}</TableCell>
                  <TableCell className="text-right tabular-nums">{money(l.lineTotal)}</TableCell>
                </TableRow>
              ))}
              <TableRow>
                <TableCell colSpan={4} className="text-right font-medium">Total before tax</TableCell>
                <TableCell className="text-right font-semibold tabular-nums">{money(p.totalCost)}</TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <div className="grid gap-4 md:grid-cols-2">
        <Card>
          <CardHeader><CardTitle className="text-base">Deliveries</CardTitle></CardHeader>
          <CardContent className="space-y-3 text-sm">
            {p.receipts.length === 0 && <p className="text-muted-foreground">Nothing received yet.</p>}
            {p.receipts.map((r) => (
              <div key={r.id} className="rounded-md border p-2">
                <div className="flex justify-between">
                  <span>{when(r.createdAt)}</span>
                  {r.supplierInvoiceNo && <span className="text-muted-foreground">Supplier invoice {r.supplierInvoiceNo}</span>}
                </div>
                <ul className="mt-1 text-xs text-muted-foreground">
                  {r.lines.map((rl, i) => {
                    const line = p.lines.find((l) => l.id === rl.poLineId)
                    return <li key={i}>{line?.productName} {line?.variantName} × {rl.qty} · batch {rl.batchNo}{rl.expiryDate && ` (exp ${day(rl.expiryDate)})`} · {money(rl.unitCost)}</li>
                  })}
                </ul>
              </div>
            ))}
          </CardContent>
        </Card>
        <ActivityTimeline entries={p.activity} />
      </div>

      {dialog === 'receive' && <ReceiveDialog po={p} onClose={() => setDialog(null)} />}
      {dialog === 'cancel' && <CancelPoDialog po={p} onClose={() => setDialog(null)} />}
    </section>
  )
}

interface Row { key: number; lineId: number; qty: string; batchNo: string; expiryDate: string; unitCost: string }

/** One row per outstanding line, pre-filled with what's outstanding; "+ batch" splits a line across lots. */
function ReceiveDialog({ po, onClose }: { po: PoDetail; onClose: () => void }) {
  const action = usePoAction(po.id)
  const open = po.lines.filter((l) => l.qtyReceived < l.qtyOrdered)
  const [rows, setRows] = useState<Row[]>(() => open.map((l, i) => ({
    key: i, lineId: l.id, qty: String(l.qtyOrdered - l.qtyReceived), batchNo: '', expiryDate: '', unitCost: String(l.unitCost),
  })))
  const [invoiceNo, setInvoiceNo] = useState('')
  const [error, setError] = useState<string | null>(null)
  const lineOf = (id: number) => po.lines.find((l) => l.id === id)!
  const set = (key: number, patch: Partial<Row>) => setRows((rs) => rs.map((r) => (r.key === key ? { ...r, ...patch } : r)))

  const submit = async () => {
    setError(null)
    const chosen = rows.filter((r) => Number(r.qty) > 0)
    if (chosen.length === 0) return setError('Enter the quantity that arrived for at least one item')
    for (const r of chosen) {
      const l = lineOf(r.lineId)
      if (!Number.isInteger(Number(r.qty))) return setError(`Whole units only for ${l.productName}`)
      if (l.tracksExpiry && (!r.batchNo.trim() || !r.expiryDate)) return setError(`${l.productName}: enter the batch number and expiry from the pack`)
    }
    const lines: ReceiptLineInput[] = chosen.map((r) => ({
      lineId: r.lineId, qty: Number(r.qty), ...(r.batchNo.trim() ? { batchNo: r.batchNo.trim() } : {}),
      ...(r.expiryDate ? { expiryDate: r.expiryDate } : {}), ...(r.unitCost !== '' ? { unitCost: Number(r.unitCost) } : {}),
    }))
    try {
      const updated = await action.mutateAsync({ action: 'receipts', body: { lines, ...(invoiceNo.trim() ? { supplierInvoiceNo: invoiceNo.trim() } : {}) } })
      toast.success(updated.status === 'RECEIVED' ? 'Order fully received' : 'Delivery recorded')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not record the delivery')
    }
  }

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Receive delivery</DialogTitle>
          <DialogDescription>Count what arrived. Leave a quantity at 0 if it didn't come; the order stays open for the rest.</DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-1.5 sm:w-64">
          <Label htmlFor="rcv-invoice">Supplier invoice no. (optional)</Label>
          <Input id="rcv-invoice" maxLength={40} value={invoiceNo} onChange={(e) => setInvoiceNo(e.target.value)} />
        </div>
        <div className="max-h-[50vh] overflow-y-auto">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Item</TableHead>
                <TableHead className="w-20 text-right">Qty</TableHead>
                <TableHead className="w-32">Batch</TableHead>
                <TableHead className="w-40">Expiry</TableHead>
                <TableHead className="w-24 text-right">Cost ₹</TableHead>
                <TableHead className="w-8"><span className="sr-only">Batch actions</span></TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((r, i) => {
                const l = lineOf(r.lineId)
                const first = rows.findIndex((x) => x.lineId === r.lineId) === i
                return (
                  <TableRow key={r.key}>
                    <TableCell>
                      {first ? <><div className="font-medium">{l.productName} {l.variantName}</div>
                        <div className="text-xs text-muted-foreground">{l.qtyOrdered - l.qtyReceived} outstanding</div></>
                        : <span className="text-xs text-muted-foreground">↳ another batch</span>}
                    </TableCell>
                    <TableCell><Input aria-label={`Quantity received of ${l.productName}`} inputMode="numeric" className="h-7 text-right" value={r.qty} onChange={(e) => set(r.key, { qty: e.target.value })} /></TableCell>
                    <TableCell><Input aria-label={`Batch number of ${l.productName}`} className="h-7" placeholder={l.tracksExpiry ? 'Required' : 'Optional'} value={r.batchNo} onChange={(e) => set(r.key, { batchNo: e.target.value })} /></TableCell>
                    <TableCell>{l.tracksExpiry ? <Input aria-label={`Expiry of ${l.productName}`} type="date" className="h-7" value={r.expiryDate} onChange={(e) => set(r.key, { expiryDate: e.target.value })} /> : <span className="text-xs text-muted-foreground">No expiry</span>}</TableCell>
                    <TableCell><Input aria-label={`Unit cost of ${l.productName}`} inputMode="decimal" className="h-7 text-right" value={r.unitCost} onChange={(e) => set(r.key, { unitCost: e.target.value })} /></TableCell>
                    <TableCell>
                      {first ? (
                        <Button variant="ghost" size="icon-xs" aria-label={`Add another batch of ${l.productName}`}
                          onClick={() => setRows((rs) => { const at = rs.findLastIndex((x) => x.lineId === r.lineId) + 1
                            return [...rs.slice(0, at), { ...r, key: Math.max(...rs.map((x) => x.key)) + 1, qty: '0', batchNo: '', expiryDate: '' }, ...rs.slice(at)] })}><Plus /></Button>
                      ) : (
                        <Button variant="ghost" size="icon-xs" aria-label="Remove this batch row" onClick={() => setRows((rs) => rs.filter((x) => x.key !== r.key))}><Trash2 /></Button>
                      )}
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Back</Button>
          <Button disabled={action.isPending} onClick={submit}>Record delivery</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function CancelPoDialog({ po, onClose }: { po: PoDetail; onClose: () => void }) {
  const action = usePoAction(po.id)
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const short = po.status === 'PARTIALLY_RECEIVED'
  const submit = async () => {
    try {
      await action.mutateAsync({ action: 'cancel', body: { reason: reason.trim() || undefined } })
      toast.success(short ? 'Order closed' : 'Order cancelled')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not cancel')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{short ? 'Close this order short?' : 'Cancel this order?'}</DialogTitle>
          <DialogDescription>{short ? 'What has arrived stays in stock; the rest is no longer expected.' : 'Nothing has been received against it.'}</DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-1.5">
          <Label htmlFor="po-cancel-reason">Reason (optional)</Label>
          <Input id="po-cancel-reason" maxLength={200} autoFocus value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Keep it</Button>
          <Button variant="destructive" disabled={action.isPending} onClick={submit}>{short ? 'Close order' : 'Cancel order'}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
