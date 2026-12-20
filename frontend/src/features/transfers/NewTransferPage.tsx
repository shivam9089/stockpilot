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
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { useCreateTransfer, useStoreDirectory } from './api'

interface Draft { variantId: number; name: string; sku: string; sourceOnHand: number | null; qty: string }

/** Either ask another store for stock (incoming) or offer stock to one (outgoing). */
export function NewTransferPage() {
  useDocumentTitle('New transfer')
  const { store } = useCurrentStore()
  const navigate = useNavigate()
  const directory = useStoreDirectory()
  const create = useCreateTransfer()
  const [direction, setDirection] = useState<'IN' | 'OUT'>('IN')
  const [otherId, setOtherId] = useState('')
  const [note, setNote] = useState('')
  const [lines, setLines] = useState<Draft[]>([])
  const [error, setError] = useState<string | null>(null)
  if (!store) return null
  const others = directory.data?.filter((s) => s.id !== store.id) ?? []
  const fromId = direction === 'IN' ? Number(otherId) : store.id
  const toId = direction === 'IN' ? store.id : Number(otherId)

  const submit = async () => {
    setError(null)
    if (!otherId) return setError(direction === 'IN' ? 'Pick the store to get stock from' : 'Pick the store to send to')
    if (lines.length === 0) return setError('Add at least one item')
    if (lines.some((l) => !Number.isInteger(Number(l.qty)) || Number(l.qty) < 1)) return setError('Quantities must be whole numbers of at least 1')
    try {
      const t = await create.mutateAsync({ fromStoreId: fromId, toStoreId: toId, ...(note.trim() ? { note: note.trim() } : {}),
        lines: lines.map((l) => ({ variantId: l.variantId, qty: Number(l.qty) })) })
      toast.success(`${t.number} requested`)
      navigate(`/transfers/${t.id}`)
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not create the transfer')
    }
  }

  return (
    <section className="space-y-4">
      <div>
        <Link to={`/transfers?store=${store.id}`} className="text-sm text-muted-foreground hover:underline">← Transfers</Link>
        <h1 className="mt-2 text-2xl font-semibold">New transfer</h1>
      </div>
      <FormError message={error} />
      <div className="grid gap-3 sm:grid-cols-3">
        <div className="grid gap-1.5">
          <Label htmlFor="tr-dir">Direction</Label>
          <NativeSelect id="tr-dir" value={direction} onChange={(e) => { setDirection(e.target.value as 'IN' | 'OUT'); setLines([]) }}>
            <option value="IN">Bring stock into {store.name}</option>
            <option value="OUT">Send stock from {store.name}</option>
          </NativeSelect>
        </div>
        <div className="grid gap-1.5">
          <Label htmlFor="tr-other">{direction === 'IN' ? 'From store' : 'To store'}</Label>
          <NativeSelect id="tr-other" value={otherId} onChange={(e) => { setOtherId(e.target.value); setLines([]) }}>
            <option value="">Choose…</option>
            {others.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.code}){s.type === 'WAREHOUSE' ? ' · warehouse' : ''}</option>)}
          </NativeSelect>
        </div>
        <div className="grid gap-1.5">
          <Label htmlFor="tr-note">Note (optional)</Label>
          <Input id="tr-note" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
        </div>
      </div>

      {otherId ? (
        // The catalog is searched through this store (a manager may not see the other store's stock);
        // the sending store's stock is checked when it dispatches.
        <ItemPicker storeId={store.id} exclude={lines.map((l) => l.variantId)}
          placeholder={direction === 'IN' ? 'Add an item (stock shown is this store\'s)…' : 'Add an item…'}
          onPick={(r) => setLines((ls) => [...ls, { variantId: r.variantId, name: `${r.productName} ${r.variantName}`, sku: r.sku,
            sourceOnHand: direction === 'OUT' ? (r.stocked ? r.available : 0) : null, qty: '1' }])} />
      ) : <p className="text-sm text-muted-foreground">Pick the other store first.</p>}

      <Card>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Item</TableHead>
                <TableHead className="text-right">{direction === 'OUT' ? 'Available here' : ''}</TableHead>
                <TableHead className="w-28 text-right">Qty</TableHead>
                <TableHead className="w-10"><span className="sr-only">Remove</span></TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {lines.map((l) => (
                <TableRow key={l.variantId}>
                  <TableCell><div className="font-medium">{l.name}</div><div className="text-xs text-muted-foreground">{l.sku}</div></TableCell>
                  <TableCell className={`text-right tabular-nums ${l.sourceOnHand != null && Number(l.qty) > l.sourceOnHand ? 'text-destructive' : ''}`}>{l.sourceOnHand ?? ''}</TableCell>
                  <TableCell><Input aria-label={`Quantity of ${l.name}`} inputMode="numeric" className="h-7 text-right" value={l.qty}
                    onChange={(e) => setLines((ls) => ls.map((x) => (x.variantId === l.variantId ? { ...x, qty: e.target.value } : x)))} /></TableCell>
                  <TableCell><Button variant="ghost" size="icon-xs" aria-label={`Remove ${l.name}`} onClick={() => setLines((ls) => ls.filter((x) => x.variantId !== l.variantId))}><Trash2 /></Button></TableCell>
                </TableRow>
              ))}
              {lines.length === 0 && <TableRow><TableCell colSpan={4} className="py-8 text-center text-muted-foreground">No items yet.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
      <div className="flex justify-end"><Button disabled={create.isPending} onClick={submit}>Request transfer</Button></div>
    </section>
  )
}
