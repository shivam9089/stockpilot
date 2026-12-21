import { Checkbox } from '@/components/ui/checkbox'
import type { Store } from '@/lib/types'

/** Checkbox list of stores; used for invites and for editing a user's store access. */
export function StorePicker({ stores, value, onChange, idPrefix }: {
  stores: Store[]
  value: number[]
  onChange: (ids: number[]) => void
  idPrefix: string
}) {
  const toggle = (id: number, on: boolean) => onChange(on ? [...value, id] : value.filter((v) => v !== id))
  return (
    <fieldset className="grid max-h-48 gap-2 overflow-y-auto rounded-md border p-3">
      <legend className="sr-only">Stores</legend>
      {stores.filter((s) => s.active).map((s) => (
        <label key={s.id} htmlFor={`${idPrefix}-${s.id}`} className="flex items-center gap-2 text-sm">
          <Checkbox id={`${idPrefix}-${s.id}`} checked={value.includes(s.id)} onCheckedChange={(on) => toggle(s.id, on)} />
          {s.name} <span className="font-mono text-xs text-muted-foreground">{s.code}</span>
        </label>
      ))}
    </fieldset>
  )
}
