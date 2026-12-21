import { useQuery } from '@tanstack/react-query'
import { Search } from 'lucide-react'
import { useState, type KeyboardEvent } from 'react'
import { Input } from '@/components/ui/input'
import { useDebounced } from '@/hooks/useDebounced'
import { api } from '@/lib/api'
import { money } from '@/lib/format'
import type { Page, StockRow } from '@/lib/types'
import { cn } from '@/lib/utils'

/**
 * Search the catalog with the stock of one store alongside (on hand, cost), for building purchase
 * orders and transfers. ↑/↓ and Enter pick, like the POS.
 */
export function ItemPicker({ storeId, onPick, placeholder = 'Add an item: type a name or SKU…', exclude = [] }: {
  storeId: number
  onPick: (row: StockRow) => void
  placeholder?: string
  exclude?: number[]
}) {
  const [text, setText] = useState('')
  const [active, setActive] = useState(-1)
  const q = useDebounced(text.trim(), 200)
  const results = useQuery({
    queryKey: ['item-picker', storeId, q],
    queryFn: () => api.get<Page<StockRow>>(`/stores/${storeId}/stock`, { params: { q, size: 8 } }).then((r) => r.data.items),
    enabled: q.length >= 2,
    staleTime: 10_000,
  })
  const items = (q.length >= 2 && q === text.trim() ? results.data ?? [] : []).filter((r) => !exclude.includes(r.variantId))
  const pick = (r: StockRow) => {
    onPick(r)
    setText('')
    setActive(-1)
  }
  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => Math.min(items.length - 1, a + 1)) }
    else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((a) => Math.max(-1, a - 1)) }
    else if (e.key === 'Escape') setText('')
    else if (e.key === 'Enter') {
      e.preventDefault()
      const r = items[Math.max(active, 0)]
      if (r) pick(r)
    }
  }
  return (
    <div className="relative">
      <Search className="pointer-events-none absolute top-2.5 left-2.5 size-4 text-muted-foreground" aria-hidden />
      <Input aria-label="Add an item" role="combobox" aria-expanded={items.length > 0} aria-controls="item-picker-results"
        aria-activedescendant={active >= 0 ? `item-picker-${active}` : undefined} autoComplete="off"
        className="pl-8" placeholder={placeholder} value={text} onKeyDown={onKeyDown}
        onChange={(e) => { setText(e.target.value); setActive(-1) }} />
      {items.length > 0 && (
        <ul id="item-picker-results" role="listbox" className="absolute z-20 mt-1 w-full overflow-hidden rounded-lg border bg-popover shadow-lg">
          {items.map((r, i) => (
            <li key={r.variantId} id={`item-picker-${i}`} role="option" aria-selected={i === active}
              className={cn('flex cursor-pointer justify-between gap-3 px-3 py-2 text-sm', i === active ? 'bg-muted' : 'hover:bg-muted/60')}
              onMouseDown={(e) => { e.preventDefault(); pick(r) }}>
              <span><span className="font-medium">{r.productName}</span> {r.variantName} <span className="text-xs text-muted-foreground">{r.sku}</span></span>
              <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                {r.onHand} on hand{r.lowStock && <span className="text-amber-700 dark:text-amber-400"> · low</span>} · cost {money(r.costPrice)}
              </span>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
