import { ArrowRight } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { toast } from 'sonner'
import { ActivityTimeline } from '@/components/ActivityTimeline'
import { FormError } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { day, when } from '@/lib/format'
import type { TransferDetail } from '@/lib/types'
import { TRANSFER_LABEL, TRANSFER_TONE, useTransfer, useTransferAction } from './api'

type DialogKind = 'dispatch' | 'receive' | 'reject' | 'cancel'

export function TransferDetailPage() {
  const id = Number(useParams().id)
  const transfer = useTransfer(id)
  const action = useTransferAction(id)
  const [dialog, setDialog] = useState<DialogKind | null>(null)
  useDocumentTitle(transfer.data?.number ?? 'Transfer')
  if (transfer.isError) return <p className="text-destructive">{toProblem(transfer.error).detail ?? 'Transfer not found'}</p>
  if (!transfer.data) return <p className="text-muted-foreground">Loading…</p>
  const t = transfer.data
  const can = (a: TransferDetail['actions'][number]) => t.actions.includes(a)
  const approve = async () => {
    try { await action.mutateAsync({ action: 'approve' }); toast.success('Approved: ready to dispatch') }
    catch (err) { toast.error(toProblem(err).detail ?? 'Could not approve') }
  }
  const received = t.status === 'RECEIVED'

  return (
    <section className="space-y-4">
      <div>
        <Link to="/transfers" className="text-sm text-muted-foreground hover:underline">← Transfers</Link>
        <div className="mt-2 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <h1 className="text-2xl font-semibold">{t.number}</h1>
            <Badge className={TRANSFER_TONE[t.status]}>{TRANSFER_LABEL[t.status]}</Badge>
          </div>
          <div className="flex flex-wrap gap-2">
            {can('APPROVE') && <Button disabled={action.isPending} onClick={approve}>Approve</Button>}
            {can('DISPATCH') && <Button onClick={() => setDialog('dispatch')}>Dispatch</Button>}
            {can('RECEIVE') && <Button onClick={() => setDialog('receive')}>Receive</Button>}
            {can('REJECT') && <Button variant="outline" onClick={() => setDialog('reject')}>Reject</Button>}
            {can('CANCEL') && <Button variant="outline" className="text-destructive" onClick={() => setDialog('cancel')}>Cancel</Button>}
          </div>
        </div>
        <p className="mt-1 flex flex-wrap items-center gap-1 text-sm text-muted-foreground">
          {t.from.name} <ArrowRight className="size-3.5" aria-label="to" /> {t.to.name} · requested {when(t.createdAt)}
          {t.dispatchedAt && <> · dispatched {when(t.dispatchedAt)}</>}{t.receivedAt && <> · received {when(t.receivedAt)}</>}
          {t.closedReason && <> · {t.closedReason}</>}
        </p>
        {t.note && <p className="text-sm">Note: {t.note}</p>}
        {t.actions.length === 0 && (t.status === 'REQUESTED' || t.status === 'APPROVED' || t.status === 'IN_TRANSIT') && (
          <p className="text-sm text-muted-foreground">
            Waiting for {t.status === 'IN_TRANSIT' ? `${t.to.name} to receive it` : `${t.from.name} to ${t.status === 'REQUESTED' ? 'approve' : 'dispatch'} it`}.
          </p>
        )}
      </div>

      <div className="grid gap-4 lg:grid-cols-[1fr_20rem]">
        <Card>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Item</TableHead>
                  <TableHead className="text-right">Requested</TableHead>
                  <TableHead className="text-right">Sent</TableHead>
                  <TableHead className="text-right">Received</TableHead>
                  {received && <TableHead className="text-right">Short</TableHead>}
                </TableRow>
              </TableHeader>
              <TableBody>
                {t.lines.map((l) => (
                  <TableRow key={l.id}>
                    <TableCell>
                      <div className="font-medium">{l.productName} {l.variantName}</div>
                      <div className="text-xs text-muted-foreground">
                        {l.sku}
                        {l.batches.length > 0 && <> · {l.batches.map((b) => `${b.batchNo}${b.expiryDate ? ` (exp ${day(b.expiryDate)})` : ''} × ${b.qtySent}`).join(', ')}</>}
                      </div>
                    </TableCell>
                    <TableCell className="text-right tabular-nums">{l.qtyRequested}</TableCell>
                    <TableCell className="text-right tabular-nums">{t.dispatchedAt ? l.qtySent : '—'}</TableCell>
                    <TableCell className="text-right tabular-nums">{received ? l.qtyReceived : '—'}</TableCell>
                    {received && <TableCell className={`text-right tabular-nums ${l.shortfall > 0 ? 'font-medium text-destructive' : ''}`}>{l.shortfall || '—'}</TableCell>}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
        <ActivityTimeline entries={t.activity} />
      </div>

      {(dialog === 'dispatch' || dialog === 'receive') && <QtyDialog transfer={t} kind={dialog} onClose={() => setDialog(null)} />}
      {(dialog === 'reject' || dialog === 'cancel') && <ReasonDialog transfer={t} kind={dialog} onClose={() => setDialog(null)} />}
    </section>
  )
}

/** Dispatch: how many actually go (≤ requested). Receive: how many actually arrived (≤ sent). */
function QtyDialog({ transfer, kind, onClose }: { transfer: TransferDetail; kind: 'dispatch' | 'receive'; onClose: () => void }) {
  const action = useTransferAction(transfer.id)
  const max = (l: TransferDetail['lines'][number]) => (kind === 'dispatch' ? l.qtyRequested : l.qtySent)
  const [qty, setQty] = useState<Record<number, string>>(() => Object.fromEntries(transfer.lines.map((l) => [l.id, String(max(l))])))
  const [note, setNote] = useState('')
  const [error, setError] = useState<string | null>(null)
  const missing = transfer.lines.reduce((s, l) => s + Math.max(0, max(l) - (Number(qty[l.id]) || 0)), 0)

  const submit = async () => {
    setError(null)
    for (const l of transfer.lines) {
      const q = Number(qty[l.id])
      if (!Number.isInteger(q) || q < 0 || q > max(l)) return setError(`${l.productName}: enter 0 to ${max(l)}`)
    }
    try {
      await action.mutateAsync({ action: kind, body: { lines: transfer.lines.map((l) => ({ lineId: l.id, qty: Number(qty[l.id]) })),
        ...(note.trim() ? { note: note.trim() } : {}) } })
      toast.success(kind === 'dispatch' ? 'Dispatched: stock has left this store' : 'Received: stock is on the shelf')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Something went wrong')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{kind === 'dispatch' ? 'Dispatch' : 'Receive'} {transfer.number}</DialogTitle>
          <DialogDescription>
            {kind === 'dispatch' ? 'Earliest-expiring batches go first; expired stock never ships.'
              : 'Count what arrived. Anything less than sent is recorded as a transit shortfall.'}
          </DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-2">
          {transfer.lines.map((l) => (
            <div key={l.id} className="grid grid-cols-[1fr_5rem] items-center gap-3">
              <Label htmlFor={`tq-${l.id}`} className="font-normal">
                {l.productName} {l.variantName}
                <span className="block text-xs text-muted-foreground">{kind === 'dispatch' ? `${l.qtyRequested} requested` : `${l.qtySent} sent`}</span>
              </Label>
              <Input id={`tq-${l.id}`} inputMode="numeric" className="text-right" value={qty[l.id] ?? ''} onChange={(e) => setQty((q) => ({ ...q, [l.id]: e.target.value }))} />
            </div>
          ))}
        </div>
        <div className="grid gap-1.5">
          <Label htmlFor="tq-note">Note (optional)</Label>
          <Input id="tq-note" maxLength={200} placeholder={kind === 'dispatch' ? 'Vehicle, packer…' : 'Damage, missing cartons…'} value={note} onChange={(e) => setNote(e.target.value)} />
        </div>
        {missing > 0 && <p className="text-sm text-amber-700 dark:text-amber-400">{missing} unit{missing === 1 ? '' : 's'} {kind === 'dispatch' ? 'fewer than requested' : 'short'}.</p>}
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Back</Button>
          <Button disabled={action.isPending} onClick={submit}>{kind === 'dispatch' ? 'Dispatch' : 'Receive'}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function ReasonDialog({ transfer, kind, onClose }: { transfer: TransferDetail; kind: 'reject' | 'cancel'; onClose: () => void }) {
  const action = useTransferAction(transfer.id)
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const submit = async () => {
    try {
      await action.mutateAsync({ action: kind, body: { reason: reason.trim() || undefined } })
      toast.success(kind === 'reject' ? 'Transfer rejected' : 'Transfer cancelled')
      onClose()
    } catch (err) {
      setError(toProblem(err).detail ?? 'Something went wrong')
    }
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{kind === 'reject' ? 'Reject this request?' : 'Cancel this transfer?'}</DialogTitle>
          <DialogDescription>No stock has moved yet, so nothing else changes.</DialogDescription>
        </DialogHeader>
        <FormError message={error} />
        <div className="grid gap-1.5">
          <Label htmlFor="tr-reason">Reason (optional)</Label>
          <Input id="tr-reason" maxLength={200} autoFocus value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Back</Button>
          <Button variant="destructive" disabled={action.isPending} onClick={submit}>{kind === 'reject' ? 'Reject' : 'Cancel transfer'}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
