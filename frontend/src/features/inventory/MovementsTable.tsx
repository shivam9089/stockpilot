import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { day, when } from '@/lib/format'
import type { MovementRow } from '@/lib/types'
import { MOVEMENT_LABEL } from './api'

export function MovementsTable({ rows, showItem }: { rows: MovementRow[]; showItem: boolean }) {
  return (
    <div className="rounded-lg border bg-background">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>When</TableHead>
            <TableHead>Type</TableHead>
            {showItem && <TableHead>Item</TableHead>}
            <TableHead>Batch</TableHead>
            <TableHead className="text-right">Change</TableHead>
            <TableHead className="text-right">Balance</TableHead>
            <TableHead>By</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows.length === 0 && <TableRow><TableCell colSpan={7} className="text-muted-foreground">No movements yet.</TableCell></TableRow>}
          {rows.map((m) => (
            <TableRow key={m.id}>
              <TableCell className="whitespace-nowrap text-sm">{when(m.createdAt)}</TableCell>
              <TableCell className="text-sm">{MOVEMENT_LABEL[m.type]}</TableCell>
              {showItem && (
                <TableCell className="text-sm">{m.productName}<div className="text-xs text-muted-foreground">{m.variantName} · {m.sku}</div></TableCell>
              )}
              <TableCell className="font-mono text-xs">{m.batchNo}{m.expiryDate && <div className="text-muted-foreground">exp {day(m.expiryDate)}</div>}</TableCell>
              <TableCell className={`text-right font-medium tabular-nums ${m.qtyDelta < 0 ? 'text-destructive' : 'text-emerald-700 dark:text-emerald-400'}`}>
                {m.qtyDelta > 0 ? `+${m.qtyDelta}` : m.qtyDelta}
              </TableCell>
              <TableCell className="text-right tabular-nums">{m.balanceAfter}</TableCell>
              <TableCell className="text-sm text-muted-foreground">{m.createdByName ?? 'System'}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  )
}
