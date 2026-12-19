import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { day } from '@/lib/format'
import { applyServerErrors } from '@/lib/forms'
import type { AdjustmentReason, StockDetail } from '@/lib/types'
import { REASON_LABEL, useAdjustStock } from './api'

const ADD_REASONS: AdjustmentReason[] = ['OPENING_STOCK', 'COUNT_CORRECTION', 'OTHER']
const REMOVE_REASONS: AdjustmentReason[] = ['DAMAGE', 'EXPIRED', 'THEFT', 'COUNT_CORRECTION', 'OTHER']

const schema = z.object({
  reason: z.string(),
  qty: z.coerce.number<number>({ error: 'Enter a quantity' }).int('Whole units only').min(1, 'At least 1'),
  batchId: z.string(),
  batchNo: z.string().max(40),
  expiryDate: z.string(),
  unitCost: z.union([z.literal(''), z.coerce.number<number>().min(0)]),
  note: z.string().max(500),
})
type Values = z.infer<typeof schema>

/** Add or remove stock of one item in one store; every change becomes a ledger movement. */
export function AdjustStockDialog({ storeId, detail, mode, onClose }: {
  storeId: number
  detail: StockDetail
  mode: 'add' | 'remove'
  onClose: () => void
}) {
  const adjust = useAdjustStock(storeId)
  const [error, setError] = useState<string | null>(null)
  const item = detail.item
  const reasons = mode === 'add' ? ADD_REASONS : REMOVE_REASONS
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { reason: reasons[0], qty: 1, batchId: '', batchNo: '', expiryDate: '', unitCost: '', note: '' },
  })
  const { errors, isSubmitting } = form.formState
  const batchId = useWatch({ control: form.control, name: 'batchId' })

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    if (mode === 'add' && item.tracksExpiry && !v.expiryDate && !v.batchId) {
      form.setError('expiryDate', { message: 'This item tracks expiry: enter the expiry date' })
      return
    }
    if (mode === 'remove') {
      const max = v.batchId ? detail.batches.find((b) => b.id === Number(v.batchId))?.qtyOnHand ?? 0 : item.available
      if (v.qty > max) {
        form.setError('qty', { message: `Only ${max} available` })
        return
      }
    }
    try {
      await adjust.mutateAsync({
        reason: v.reason as AdjustmentReason,
        ...(v.note ? { note: v.note } : {}),
        lines: [{
          variantId: item.variantId,
          qtyDelta: mode === 'add' ? v.qty : -v.qty,
          ...(v.batchId ? { batchId: Number(v.batchId) } : {}),
          ...(mode === 'add' && !v.batchId && v.batchNo ? { batchNo: v.batchNo } : {}),
          ...(mode === 'add' && !v.batchId && v.expiryDate ? { expiryDate: v.expiryDate } : {}),
          ...(mode === 'add' && v.unitCost !== '' ? { unitCost: v.unitCost } : {}),
        }],
      })
      onClose()
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{mode === 'add' ? 'Add stock' : 'Remove stock'}</DialogTitle>
          <DialogDescription>{item.productName} · {item.variantName}. Available now: {item.available}.</DialogDescription>
        </DialogHeader>
        <form onSubmit={onSubmit} className="grid gap-3" noValidate>
          <FormError message={error} />
          <Field id="adj-reason" label="Reason">
            <NativeSelect id="adj-reason" {...form.register('reason')}>
              {reasons.map((r) => <option key={r} value={r}>{REASON_LABEL[r]}</option>)}
            </NativeSelect>
          </Field>
          <TextField id="adj-qty" label="Quantity" type="number" min="1" step="1" autoFocus error={errors.qty?.message} {...form.register('qty')} />

          {mode === 'remove' && detail.batches.length > 0 && (
            <Field id="adj-batch" label="From batch" hint="Automatic picks the earliest expiry first">
              <NativeSelect id="adj-batch" {...form.register('batchId')}>
                <option value="">Automatic (earliest expiry first)</option>
                {detail.batches.map((b) => (
                  <option key={b.id} value={b.id}>{b.batchNo} · {b.expiryDate ? `exp ${day(b.expiryDate)}` : 'no expiry'} · {b.qtyOnHand} units</option>
                ))}
              </NativeSelect>
            </Field>
          )}

          {mode === 'add' && (
            <>
              {detail.batches.length > 0 && (
                <Field id="adj-batch" label="Batch">
                  <NativeSelect id="adj-batch" {...form.register('batchId')}>
                    <option value="">New batch</option>
                    {detail.batches.map((b) => <option key={b.id} value={b.id}>{b.batchNo} · {b.expiryDate ? `exp ${day(b.expiryDate)}` : 'no expiry'}</option>)}
                  </NativeSelect>
                </Field>
              )}
              {!batchId && item.tracksExpiry && (
                <div className="grid gap-3 sm:grid-cols-2">
                  <TextField id="adj-batchno" label="Batch number" placeholder="B240117" error={errors.batchNo?.message} {...form.register('batchNo')} />
                  <TextField id="adj-expiry" label="Expiry date" type="date" error={errors.expiryDate?.message} {...form.register('expiryDate')} />
                </div>
              )}
              {!batchId && (
                <TextField id="adj-cost" label="Unit cost ₹ (optional)" type="number" step="0.01" min="0"
                  hint="Defaults to the item's cost price" error={errors.unitCost?.message} {...form.register('unitCost')} />
              )}
            </>
          )}
          <TextField id="adj-note" label="Note (optional)" {...form.register('note')} />
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" variant={mode === 'remove' ? 'destructive' : 'default'} disabled={isSubmitting}>
              {mode === 'add' ? 'Add stock' : 'Remove stock'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
