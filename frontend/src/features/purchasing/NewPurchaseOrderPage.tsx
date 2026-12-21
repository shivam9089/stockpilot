import { Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { toast } from 'sonner'
import { FormError, NativeSelect } from '@/components/forms'
import { ItemPicker } from '@/components/ItemPicker'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useSuppliers } from '@/features/catalog/api'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { money } from '@/lib/format'
import { useCreatePo } from './api'

interface Draft { variantId: number; name: string; sku: string; onHand: number; qty: string; unitCost: string }

export function NewPurchaseOrderPage() {
  useDocumentTitle('New purchase order')
  const { store } = useCurrentStore()
  const navigate = useNavigate()
  const suppliers = useSuppliers()
  const create = useCreatePo(store?.id)
  const [supplierId, setSupplierId] = useState('')
  const [expectedDate, setExpectedDate] = useState('')
  const [note, setNote] = useState('')
  const [lines, setLines] = useState<Draft[]>([])
  const [error, setError] = useState<string | null>(null)
  if (!store) return null

  const set = (variantId: number, patch: Partial<Draft>) =>
    setLines((ls) => ls.map((l) => (l.variantId === variantId ? { ...l, ...patch } : l)))
  const total = lines.reduce((s, l) => s + (Number(l.qty) || 0) * (Number(l.unitCost) || 0), 0)
  const invalid = lines.some((l) => !Number.isInteger(Number(l.qty)) || Number(l.qty) < 1 || Number.isNaN(Number(l.unitCost)) || Number(l.unitCost) < 0)

  const submit = async () => {
    setError(null)
    if (!supplierId) return setError('Pick a supplier')
    if (lines.length === 0) return setError('Add at least one item')
    if (invalid) return setError('Each line needs a whole quantity of at least 1 and a cost of 0 or more')
    try {
      const po = await create.mutateAsync({
        supplierId: Number(supplierId), ...(expectedDate ? { expectedDate } : {}), ...(note.trim() ? { note: note.trim() } : {}),
        lines: lines.map((l) => ({ variantId: l.variantId, qty: Number(l.qty), unitCost: Number(l.unitCost) })),
      })
      toast.success(`${po.number} saved as a draft`)
      navigate(`/purchase-orders/${po.id}`)
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not save the order')
    }
  }

  return (
    <section className="space-y-4">
      <div>
        <Link to={`/purchase-orders?store=${store.id}`} className="text-sm text-muted-foreground hover:underline">← Purchase orders</Link>
        <h1 className="mt-2 text-2xl font-semibold">New purchase order <span className="text-muted-foreground">· delivered to {store.name}</span></h1>
      </div>
      <FormError message={error} />
      <div className="grid gap-3 sm:grid-cols-3">
        <div className="grid gap-1.5">
          <Label htmlFor="po-supplier">Supplier</Label>
          <NativeSelect id="po-supplier" value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
            <option value="">Choose…</option>
            {suppliers.data?.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}{s.email ? '' : ' (no email)'}</option>)}
          </NativeSelect>
        </div>
        <div className="grid gap-1.5">
          <Label htmlFor="po-date">Needed by (optional)</Label>
          <Input id="po-date" type="date" value={expectedDate} onChange={(e) => setExpectedDate(e.target.value)} />
        </div>
        <div className="grid gap-1.5">
          <Label htmlFor="po-note">Note for the supplier (optional)</Label>
          <Input id="po-note" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
        </div>
      </div>

      <ItemPicker storeId={store.id} exclude={lines.map((l) => l.variantId)} onPick={(r) => setLines((ls) => [...ls, {
        variantId: r.variantId, name: `${r.productName} ${r.variantName}`, sku: r.sku, onHand: r.onHand,
        qty: String(r.reorderLevel > 0 ? Math.max(1, r.reorderLevel * 2 - r.onHand) : 10), unitCost: String(r.costPrice),
      }])} />

      <Card>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Item</TableHead>
                <TableHead className="text-right">On hand</TableHead>
                <TableHead className="w-28 text-right">Qty</TableHead>
                <TableHead className="w-32 text-right">Unit cost ₹</TableHead>
                <TableHead className="text-right">Amount</TableHead>
                <TableHead className="w-10"><span className="sr-only">Remove</span></TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {lines.map((l) => (
                <TableRow key={l.variantId}>
                  <TableCell><div className="font-medium">{l.name}</div><div className="text-xs text-muted-foreground">{l.sku}</div></TableCell>
                  <TableCell className="text-right tabular-nums">{l.onHand}</TableCell>
                  <TableCell><Input aria-label={`Quantity of ${l.name}`} inputMode="numeric" className="h-7 text-right" value={l.qty} onChange={(e) => set(l.variantId, { qty: e.target.value })} /></TableCell>
                  <TableCell><Input aria-label={`Unit cost of ${l.name}`} inputMode="decimal" className="h-7 text-right" value={l.unitCost} onChange={(e) => set(l.variantId, { unitCost: e.target.value })} /></TableCell>
                  <TableCell className="text-right tabular-nums">{money((Number(l.qty) || 0) * (Number(l.unitCost) || 0))}</TableCell>
                  <TableCell><Button variant="ghost" size="icon-xs" aria-label={`Remove ${l.name}`} onClick={() => setLines((ls) => ls.filter((x) => x.variantId !== l.variantId))}><Trash2 /></Button></TableCell>
                </TableRow>
              ))}
              {lines.length === 0 && <TableRow><TableCell colSpan={6} className="py-8 text-center text-muted-foreground">Search above to add items.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
      <div className="flex items-center justify-end gap-3">
        <span className="text-sm">Total <strong className="tabular-nums">{money(total)}</strong> before tax</span>
        <Button disabled={create.isPending} onClick={submit}>Save draft</Button>
      </div>
    </section>
  )
}
