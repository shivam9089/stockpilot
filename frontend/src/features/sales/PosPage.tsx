import { useQuery } from '@tanstack/react-query'
import { Minus, Plus, ScanBarcode, Trash2 } from 'lucide-react'
import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDebounced } from '@/hooks/useDebounced'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { api, toProblem } from '@/lib/api'
import { money, when } from '@/lib/format'
import type { OrderDetail, Page, StockRow, VariantLookup } from '@/lib/types'
import { cn } from '@/lib/utils'
import { openInvoice, useCheckout, useHoldOrder, useSalesSummary } from './api'
import { cartTotals, lineTotal, useCart, type CartLine } from './cart'
import { PaymentFields } from './PaymentFields'
import { EMPTY_TENDER, tenderState, toPayments, type Tender } from './tender'

/**
 * Keyboard-first counter. Scan or type a barcode/SKU and press Enter, or type a name and pick with
 * ↑/↓ + Enter. F2 = search, F4 = hold bill, F8 (or Ctrl+Enter) = charge.
 */
export function PosPage() {
  useDocumentTitle('POS')
  const { store } = useCurrentStore()
  if (!store) return <p className="text-muted-foreground">You are not assigned to any store yet.</p>
  return <Pos key={store.id} storeId={store.id} storeName={store.name} />
}

function Pos({ storeId, storeName }: { storeId: number; storeName: string }) {
  const cart = useCart((s) => s.carts[storeId]) ?? { lines: [], customer: { name: '', phone: '', gstin: '' }, idempotencyKey: null }
  const { add, update, remove, setCustomer, keyFor, clear } = useCart.getState()
  const checkout = useCheckout(storeId)
  const hold = useHoldOrder(storeId)
  const summary = useSalesSummary(storeId)
  const [tender, setTender] = useState<Tender>(EMPTY_TENDER)
  const [problems, setProblems] = useState<Record<number, string>>({})
  const [receipt, setReceipt] = useState<OrderDetail | null>(null)
  const [showCustomer, setShowCustomer] = useState(false)
  const searchRef = useRef<HTMLInputElement>(null)
  const totals = cartTotals(cart.lines)
  const tenderInfo = tenderState(totals.grand, tender)
  const busy = checkout.isPending || hold.isPending

  const customer = () => {
    const c = cart.customer
    const out = { name: c.name.trim(), phone: c.phone.trim(), gstin: c.gstin.trim().toUpperCase() }
    return out.name || out.phone || out.gstin ? Object.fromEntries(Object.entries(out).filter(([, v]) => v)) : undefined
  }
  const lines = () => cart.lines.map((l) => ({ variantId: l.variantId, qty: l.qty, ...(l.discount > 0 ? { discount: l.discount } : {}) }))

  const showProblem = (err: unknown) => {
    const p = toProblem(err)
    const variantId = (p as unknown as { variantId?: number }).variantId
    if (variantId) setProblems((m) => ({ ...m, [variantId]: p.detail ?? p.code }))
    if (p.code === 'CONCURRENT_UPDATE') toast.error('The counter is busy. Press Charge again: you won\'t be billed twice.')
    else if (p.code === 'NETWORK_ERROR') toast.error('No connection. Press Charge again when it\'s back: the sale won\'t be duplicated.')
    else toast.error(p.detail ?? 'Could not complete the sale')
  }

  const charge = async () => {
    if (busy || cart.lines.length === 0) return
    if (!tenderInfo.ok) {
      toast.error(tenderInfo.error ?? `Still due: ${money(tenderInfo.due)}`)
      return
    }
    setProblems({})
    try {
      const order = await checkout.mutateAsync({ key: keyFor(storeId), customer: customer(), lines: lines(), payments: toPayments(tender) })
      clear(storeId)
      setTender(EMPTY_TENDER)
      setShowCustomer(false)
      setReceipt(order)
    } catch (err) {
      showProblem(err)
    }
  }

  const holdBill = async () => {
    if (busy || cart.lines.length === 0) return
    setProblems({})
    try {
      const order = await hold.mutateAsync({ customer: customer(), lines: lines() })
      clear(storeId)
      setTender(EMPTY_TENDER)
      toast.success(`Bill #${order.id} held until ${order.reservedUntil ? when(order.reservedUntil) : 'later'}`, {
        description: 'Stock is set aside. Take payment from Orders → Held.',
      })
      searchRef.current?.focus()
    } catch (err) {
      showProblem(err)
    }
  }

  // Global shortcuts while the POS is open (the receipt dialog handles its own keys).
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (receipt) return
      if (e.key === 'F2') { e.preventDefault(); searchRef.current?.focus() }
      else if (e.key === 'F4') { e.preventDefault(); void holdBill() }
      else if (e.key === 'F8' || (e.key === 'Enter' && (e.ctrlKey || e.metaKey))) { e.preventDefault(); void charge() }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  })

  return (
    <section className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
      <div className="min-w-0 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h1 className="text-2xl font-semibold">Point of sale</h1>
            <p className="text-sm text-muted-foreground">{storeName}{summary.data && <> · today {summary.data.orders} bills, {money(summary.data.net)}</>}</p>
          </div>
          <div className="flex gap-2">
            <Button variant="outline" size="sm" render={<Link to={`/orders?store=${storeId}&status=RESERVED`} />}>
              Held bills{summary.data && summary.data.heldOrders > 0 ? ` (${summary.data.heldOrders})` : ''}
            </Button>
            <Button variant="outline" size="sm" render={<Link to={`/orders?store=${storeId}`} />}>Orders</Button>
          </div>
        </div>

        <ItemSearch storeId={storeId} inputRef={searchRef} onPick={(l) => {
          setProblems((m) => ({ ...m, [l.variantId]: '' }))
          add(storeId, l)
        }} />

        <Card>
          <CardContent className="p-0">
            {cart.lines.length === 0 ? (
              <p className="p-8 text-center text-muted-foreground">Scan a barcode or search for an item to start a bill.</p>
            ) : (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Item</TableHead>
                    <TableHead className="text-right">Price</TableHead>
                    <TableHead className="w-32 text-center">Qty</TableHead>
                    <TableHead className="w-24 text-right">Discount ₹</TableHead>
                    <TableHead className="text-right">Amount</TableHead>
                    <TableHead className="w-10"><span className="sr-only">Remove</span></TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {cart.lines.map((l) => (
                    <CartRow key={l.variantId} line={l} problem={problems[l.variantId]}
                      onChange={(patch) => { setProblems((m) => ({ ...m, [l.variantId]: '' })); update(storeId, l.variantId, patch) }}
                      onRemove={() => remove(storeId, l.variantId)} />
                  ))}
                </TableBody>
              </Table>
            )}
          </CardContent>
        </Card>
        <p className="text-xs text-muted-foreground">
          <kbd>F2</kbd> search · <kbd>Enter</kbd> add · <kbd>F4</kbd> hold bill · <kbd>F8</kbd> or <kbd>Ctrl</kbd>+<kbd>Enter</kbd> charge
        </p>
      </div>

      <aside className="space-y-4">
        <Card>
          <CardHeader className="flex-row items-center justify-between">
            <CardTitle className="text-base">Customer</CardTitle>
            <Button variant="ghost" size="sm" onClick={() => setShowCustomer((v) => !v)}>
              {showCustomer ? 'Hide' : cart.customer.name || cart.customer.phone ? 'Edit' : 'Add (optional)'}
            </Button>
          </CardHeader>
          {(showCustomer || cart.customer.name || cart.customer.phone || cart.customer.gstin) && (
            <CardContent className="grid gap-2">
              {showCustomer ? (
                <>
                  <Input aria-label="Customer name" placeholder="Name" value={cart.customer.name} onChange={(e) => setCustomer(storeId, { name: e.target.value })} />
                  <Input aria-label="Customer phone" placeholder="Phone" inputMode="tel" value={cart.customer.phone} onChange={(e) => setCustomer(storeId, { phone: e.target.value })} />
                  <Input aria-label="Customer GSTIN" placeholder="GSTIN (business customers)" value={cart.customer.gstin}
                    onChange={(e) => setCustomer(storeId, { gstin: e.target.value.toUpperCase() })} />
                </>
              ) : (
                <p className="text-sm">{[cart.customer.name, cart.customer.phone, cart.customer.gstin].filter(Boolean).join(' · ')}</p>
              )}
            </CardContent>
          )}
        </Card>

        <Card>
          <CardHeader><CardTitle className="text-base">Bill</CardTitle></CardHeader>
          <CardContent className="grid gap-3">
            <dl className="grid grid-cols-2 gap-y-1 text-sm">
              <dt className="text-muted-foreground">Items ({totals.units} {totals.units === 1 ? 'unit' : 'units'})</dt><dd className="text-right tabular-nums">{money(totals.items)}</dd>
              <dt className="text-muted-foreground">Round off</dt><dd className="text-right tabular-nums">{money(totals.roundOff)}</dd>
              <dt className="text-base font-semibold">Total</dt><dd className="text-right text-2xl font-semibold tabular-nums">{money(totals.grand)}</dd>
            </dl>
            <p className="text-xs text-muted-foreground">Prices include GST. The tax split is on the invoice.</p>
            <PaymentFields total={totals.grand} value={tender} onChange={setTender} />
            <div className="grid grid-cols-[auto_1fr] gap-2">
              <Button variant="outline" disabled={busy || cart.lines.length === 0} onClick={holdBill}>Hold <kbd className="ml-1 text-xs opacity-70">F4</kbd></Button>
              <Button size="lg" disabled={busy || cart.lines.length === 0} onClick={charge}>
                {checkout.isPending ? 'Charging…' : `Charge ${money(totals.grand)}`} <kbd className="ml-1 text-xs opacity-70">F8</kbd>
              </Button>
            </div>
            {cart.lines.length > 0 && (
              <Button variant="ghost" size="sm" className="justify-self-start text-muted-foreground" onClick={() => { clear(storeId); setTender(EMPTY_TENDER) }}>
                Clear bill
              </Button>
            )}
          </CardContent>
        </Card>
      </aside>

      {receipt && <ReceiptDialog order={receipt} onClose={() => { setReceipt(null); setTimeout(() => searchRef.current?.focus(), 0) }} />}
    </section>
  )
}

function CartRow({ line, problem, onChange, onRemove }: {
  line: CartLine
  problem?: string
  onChange: (patch: Partial<Pick<CartLine, 'qty' | 'discount'>>) => void
  onRemove: () => void
}) {
  const over = line.available != null && line.qty > line.available
  return (
    <TableRow className={cn(problem && 'bg-destructive/5')}>
      <TableCell>
        <div className="font-medium">{line.name}</div>
        <div className="text-xs text-muted-foreground">{line.sku}{line.available != null && <> · {line.available} in stock</>}</div>
        {(problem || over) && <div className="text-xs text-destructive" role="alert">{problem || `Only ${line.available} in stock`}</div>}
      </TableCell>
      <TableCell className="text-right tabular-nums">{money(line.unitPrice)}</TableCell>
      <TableCell>
        <div className="flex items-center justify-center gap-1">
          <Button variant="outline" size="icon-xs" aria-label="One less" disabled={line.qty <= 1} onClick={() => onChange({ qty: line.qty - 1 })}><Minus /></Button>
          <Input aria-label={`Quantity of ${line.name}`} inputMode="numeric" className="h-7 w-14 text-center tabular-nums" value={line.qty}
            onChange={(e) => {
              const q = Number.parseInt(e.target.value, 10)
              if (!Number.isNaN(q) && q >= 1 && q <= 10_000) onChange({ qty: q })
            }} />
          <Button variant="outline" size="icon-xs" aria-label="One more" onClick={() => onChange({ qty: line.qty + 1 })}><Plus /></Button>
        </div>
      </TableCell>
      <TableCell>
        <Input aria-label={`Discount on ${line.name}`} inputMode="decimal" className="h-7 text-right tabular-nums" placeholder="0"
          defaultValue={line.discount || ''}
          onBlur={(e) => {
            const d = e.target.value.trim() === '' ? 0 : Number(e.target.value)
            const max = line.unitPrice * line.qty
            if (Number.isNaN(d) || d < 0 || d > max) {
              toast.error(`Discount must be between 0 and ${money(max)}`)
              e.target.value = line.discount ? String(line.discount) : ''
              return
            }
            onChange({ discount: Math.round(d * 100) / 100 })
          }} />
      </TableCell>
      <TableCell className="text-right font-medium tabular-nums">{money(lineTotal(line))}</TableCell>
      <TableCell>
        <Button variant="ghost" size="icon-xs" aria-label={`Remove ${line.name}`} onClick={onRemove}><Trash2 /></Button>
      </TableCell>
    </TableRow>
  )
}

type Picked = Omit<CartLine, 'qty' | 'discount'>

/**
 * One box for scanners and people. A scanner types the code and Enter faster than the debounce,
 * so Enter with nothing highlighted asks for an exact SKU/barcode match first.
 */
function ItemSearch({ storeId, inputRef, onPick }: {
  storeId: number
  inputRef: React.RefObject<HTMLInputElement | null>
  onPick: (line: Picked) => void
}) {
  const [text, setText] = useState('')
  const [active, setActive] = useState(-1)
  const q = useDebounced(text.trim(), 200)
  const results = useQuery({
    queryKey: ['pos-search', storeId, q],
    queryFn: () => api.get<Page<StockRow>>(`/stores/${storeId}/stock`, { params: { q, size: 8 } }).then((r) => r.data.items),
    enabled: q.length >= 2,
    staleTime: 10_000,
  })
  const items = q.length >= 2 && q === text.trim() ? results.data ?? [] : []

  const pickRow = (r: StockRow) => {
    onPick({ variantId: r.variantId, sku: r.sku, name: `${r.productName} ${r.variantName}`, unitPrice: r.sellPrice, available: r.available })
    setText('')
    setActive(-1)
  }

  const lookup = async (code: string) => {
    try {
      const { data } = await api.get<VariantLookup[]>('/variants/lookup', { params: { code, storeId } })
      const hit = data.find((v) => v.active)
      if (!hit) {
        toast.error(data.length ? `${data[0].productName} is no longer sold` : `No item with code "${code}"`)
        return
      }
      onPick({ variantId: hit.variantId, sku: hit.sku, name: `${hit.productName} ${hit.variantName}`, unitPrice: hit.sellPrice, available: hit.available })
      setText('')
    } catch (err) {
      toast.error(toProblem(err).detail ?? 'Lookup failed')
    }
  }

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => Math.min(items.length - 1, a + 1)) }
    else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((a) => Math.max(-1, a - 1)) }
    else if (e.key === 'Escape') { setText(''); setActive(-1) }
    else if (e.key === 'Enter' && !e.ctrlKey && !e.metaKey) {
      e.preventDefault()
      if (active >= 0 && items[active]) pickRow(items[active])
      else if (text.trim()) void lookup(text.trim())
    }
  }

  return (
    <div className="relative">
      <Label htmlFor="pos-search" className="sr-only">Scan or search items</Label>
      <ScanBarcode className="pointer-events-none absolute top-1/2 left-3 size-5 -translate-y-1/2 text-muted-foreground" aria-hidden />
      <Input id="pos-search" ref={inputRef} autoFocus autoComplete="off" role="combobox" aria-expanded={items.length > 0}
        aria-controls="pos-results" aria-activedescendant={active >= 0 ? `pos-result-${active}` : undefined}
        className="h-11 pl-10 text-base" placeholder="Scan barcode, or type SKU / name…" value={text}
        onChange={(e) => { setText(e.target.value); setActive(-1) }} onKeyDown={onKeyDown} />
      {items.length > 0 && (
        <ul id="pos-results" role="listbox" className="absolute z-20 mt-1 w-full overflow-hidden rounded-lg border bg-popover shadow-lg">
          {items.map((r, i) => (
            <li key={r.variantId} id={`pos-result-${i}`} role="option" aria-selected={i === active}
              className={cn('flex cursor-pointer items-center justify-between gap-3 px-3 py-2 text-sm', i === active ? 'bg-muted' : 'hover:bg-muted/60')}
              onMouseDown={(e) => { e.preventDefault(); pickRow(r) }}>
              <span>
                <span className="font-medium">{r.productName}</span> {r.variantName}
                <span className="ml-2 text-xs text-muted-foreground">{r.sku}</span>
              </span>
              <span className="flex shrink-0 items-center gap-3 tabular-nums">
                <span className={cn('text-xs', r.available <= 0 ? 'text-destructive' : 'text-muted-foreground')}>
                  {r.available <= 0 ? 'Out of stock' : `${r.available} in stock`}
                </span>
                {money(r.sellPrice)}
              </span>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

function ReceiptDialog({ order, onClose }: { order: OrderDetail; onClose: () => void }) {
  const print = () => openInvoice(order.id).catch((err) => toast.error(toProblem(err).detail ?? 'Could not open the invoice'))
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent onKeyDown={(e) => { if (e.key.toLowerCase() === 'p' && !e.ctrlKey && !e.metaKey) { e.preventDefault(); void print() } }}>
        <DialogHeader>
          <DialogTitle>Paid · {money(order.grandTotal)}</DialogTitle>
          <DialogDescription>Invoice {order.invoiceNo}</DialogDescription>
        </DialogHeader>
        {order.changeDue > 0 ? (
          <p className="rounded-lg bg-muted p-4 text-center">
            Change to give<br /><span className="text-3xl font-semibold tabular-nums">{money(order.changeDue)}</span>
          </p>
        ) : (
          <p className="text-sm text-muted-foreground">{order.payments.map((p) => `${p.method} ${money(p.amount)}`).join(' · ')}</p>
        )}
        <DialogFooter>
          <Button variant="outline" onClick={print}>Print invoice <kbd className="ml-1 text-xs opacity-70">P</kbd></Button>
          <Button variant="outline" render={<Link to={`/orders/${order.id}`} />}>View order</Button>
          <Button autoFocus onClick={onClose}>New sale <kbd className="ml-1 text-xs opacity-70">Enter</kbd></Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
