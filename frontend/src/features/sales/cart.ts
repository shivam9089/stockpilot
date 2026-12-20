import { create } from 'zustand'
import { persist } from 'zustand/middleware'

export interface CartLine {
  variantId: number
  sku: string
  name: string
  unitPrice: number
  qty: number
  discount: number
  /** What the shelf had when added; the server has the final say. */
  available: number | null
}

export interface Cart {
  lines: CartLine[]
  customer: { name: string; phone: string; gstin: string }
  /** Reused while the bill is unchanged, so retrying a failed or timed-out payment can't charge twice. */
  idempotencyKey: string | null
}

const EMPTY: Cart = { lines: [], customer: { name: '', phone: '', gstin: '' }, idempotencyKey: null }

interface CartState {
  carts: Record<number, Cart>
  get: (storeId: number) => Cart
  add: (storeId: number, line: Omit<CartLine, 'qty' | 'discount'>, qty?: number) => void
  update: (storeId: number, variantId: number, patch: Partial<Pick<CartLine, 'qty' | 'discount'>>) => void
  remove: (storeId: number, variantId: number) => void
  setCustomer: (storeId: number, customer: Partial<Cart['customer']>) => void
  keyFor: (storeId: number) => string
  clear: (storeId: number) => void
}

/**
 * One open bill per store, kept in localStorage so a refresh or a crashed tab doesn't lose it.
 * Any change to the bill drops the idempotency key: a different bill is a different sale.
 */
export const useCart = create<CartState>()(
  persist(
    (set, get) => {
      const edit = (storeId: number, fn: (c: Cart) => Cart) =>
        set((s) => ({ carts: { ...s.carts, [storeId]: { ...fn(s.carts[storeId] ?? EMPTY), idempotencyKey: null } } }))
      return {
        carts: {},
        get: (storeId) => get().carts[storeId] ?? EMPTY,
        add: (storeId, line, qty = 1) =>
          edit(storeId, (c) => {
            const existing = c.lines.find((l) => l.variantId === line.variantId)
            const lines = existing
              ? c.lines.map((l) => (l.variantId === line.variantId ? { ...l, qty: l.qty + qty, available: line.available } : l))
              : [...c.lines, { ...line, qty, discount: 0 }]
            return { ...c, lines }
          }),
        update: (storeId, variantId, patch) =>
          edit(storeId, (c) => ({ ...c, lines: c.lines.map((l) => (l.variantId === variantId ? { ...l, ...patch } : l)) })),
        remove: (storeId, variantId) => edit(storeId, (c) => ({ ...c, lines: c.lines.filter((l) => l.variantId !== variantId) })),
        setCustomer: (storeId, customer) => edit(storeId, (c) => ({ ...c, customer: { ...c.customer, ...customer } })),
        keyFor: (storeId) => {
          const cart = get().carts[storeId] ?? EMPTY
          if (cart.idempotencyKey) return cart.idempotencyKey
          const key = crypto.randomUUID()
          set((s) => ({ carts: { ...s.carts, [storeId]: { ...cart, idempotencyKey: key } } }))
          return key
        },
        clear: (storeId) => set((s) => ({ carts: { ...s.carts, [storeId]: EMPTY } })),
      }
    },
    { name: 'stockpilot-pos-cart', version: 1 },
  ),
)

export const lineTotal = (l: CartLine) => Math.max(0, Math.round((l.unitPrice * l.qty - l.discount) * 100) / 100)

/** Prices include GST; the bill is rounded to the rupee, as the server does. */
export function cartTotals(lines: CartLine[]) {
  const items = Math.round(lines.reduce((s, l) => s + lineTotal(l), 0) * 100) / 100
  const grand = Math.round(items)
  return { items, grand, roundOff: Math.round((grand - items) * 100) / 100, units: lines.reduce((s, l) => s + l.qty, 0) }
}
