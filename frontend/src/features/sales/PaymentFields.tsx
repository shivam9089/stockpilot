import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { money } from '@/lib/format'
import { amount, round2, tenderState, type Tender } from './tender'

/**
 * Split payments as three amount boxes. "Rest" puts whatever is still due into that method,
 * which covers the common case (one method, exact amount) in one click.
 */
export function PaymentFields({ total, value, onChange, idPrefix = 'pay' }: {
  total: number
  value: Tender
  onChange: (t: Tender) => void
  idPrefix?: string
}) {
  const state = tenderState(total, value)
  const rest = (field: 'cash' | 'upi' | 'card') => {
    const others = state.paid - amount(value[field])
    onChange({ ...value, [field]: String(round2(Math.max(0, total - others))) })
  }
  const row = (field: 'cash' | 'upi' | 'card', label: string, refField?: 'upiRef' | 'cardRef') => (
    <div className="grid grid-cols-[4rem_1fr_auto] items-center gap-2">
      <Label htmlFor={`${idPrefix}-${field}`}>{label}</Label>
      <Input id={`${idPrefix}-${field}`} inputMode="decimal" placeholder="0" value={value[field]} className="text-right tabular-nums"
        onChange={(e) => onChange({ ...value, [field]: e.target.value })} />
      <Button type="button" variant="outline" size="sm" onClick={() => rest(field)}>Rest</Button>
      {refField && amount(value[field]) > 0 && (
        <Input aria-label={`${label} reference`} placeholder="Reference (optional)" className="col-start-2 col-span-2 h-7 text-xs"
          value={value[refField]} onChange={(e) => onChange({ ...value, [refField]: e.target.value })} />
      )}
    </div>
  )
  return (
    <div className="grid gap-2">
      {row('cash', 'Cash')}
      {row('upi', 'UPI', 'upiRef')}
      {row('card', 'Card', 'cardRef')}
      <div className="mt-1 flex justify-between text-sm" aria-live="polite">
        {state.error ? <span className="text-destructive">{state.error}</span>
          : state.due > 0 ? <span className="text-muted-foreground">Due <strong className="text-foreground tabular-nums">{money(state.due)}</strong></span>
          : state.change > 0 ? <span>Change to give <strong className="text-lg tabular-nums">{money(state.change)}</strong></span>
          : total > 0 ? <span className="text-muted-foreground">Paid in full</span> : null}
      </div>
    </div>
  )
}
