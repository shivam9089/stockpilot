import { Bar, BarChart, CartesianGrid, ComposedChart, LabelList, Line, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import type { TrendPoint } from '@/lib/types'
import { count, day, money, moneyShort, parseDay } from '@/lib/format'

// Marks follow the dataviz spec: bars ≤ 24px with 4px rounded data-ends, 2px lines, hairline solid
// grid, recessive axes. Colours are CSS variables (index.css) so dark mode swaps them in one place.
const axis = { stroke: 'var(--muted-foreground)', fontSize: 12, tickLine: false, axisLine: false } as const
const shortDay = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' })

function TooltipBox({ title, rows }: { title: string; rows: { label: string; value: string; swatch?: string; line?: boolean }[] }) {
  return (
    <div className="rounded-md border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-md">
      <div className="mb-1 font-medium">{title}</div>
      {rows.map((r) => (
        <div key={r.label} className="flex items-center justify-between gap-4">
          <span className="flex items-center gap-1.5 text-muted-foreground">
            {r.swatch && <Swatch color={r.swatch} line={r.line} />}
            {r.label}
          </span>
          <span className="tabular-nums">{r.value}</span>
        </div>
      ))}
    </div>
  )
}

export function Swatch({ color, line }: { color: string; line?: boolean }) {
  return line
    ? <span aria-hidden className="inline-block h-0.5 w-3 rounded" style={{ background: color }} />
    : <span aria-hidden className="inline-block size-2.5 rounded-sm" style={{ background: color }} />
}

export function Legend({ items }: { items: { label: string; color: string; line?: boolean }[] }) {
  return (
    <div className="flex flex-wrap gap-4 text-xs text-muted-foreground">
      {items.map((i) => (
        <span key={i.label} className="flex items-center gap-1.5"><Swatch color={i.color} line={i.line} />{i.label}</span>
      ))}
    </div>
  )
}

/** Daily net sales (columns) with the trailing 7-day average (line): one measure, one axis. */
export function SalesTrendChart({ points, height = 260 }: { points: TrendPoint[]; height?: number }) {
  return (
    <div className="space-y-2">
      <Legend items={[{ label: 'Net sales per day', color: 'var(--series-1)' }, { label: '7-day average', color: 'var(--series-2)', line: true }]} />
      <div style={{ height }} role="img" aria-label={`Daily net sales, ${points.length} days, with a 7-day average`}>
        <ResponsiveContainer width="100%" height="100%">
          <ComposedChart data={points} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} barCategoryGap="20%">
            <CartesianGrid vertical={false} stroke="var(--chart-grid)" />
            <XAxis dataKey="day" {...axis} minTickGap={24} tickFormatter={(d: string) => shortDay.format(parseDay(d))} />
            <YAxis {...axis} width={64} tickFormatter={(v: number) => moneyShort(v)} />
            <Tooltip
              cursor={{ fill: 'var(--muted)', opacity: 0.6 }}
              content={({ active, payload }) => {
                const p = active && payload?.[0]?.payload as TrendPoint | undefined
                if (!p) return null
                return <TooltipBox title={day(p.day)} rows={[
                  { label: 'Net sales', value: money(Number(p.netSales)), swatch: 'var(--series-1)' },
                  { label: '7-day average', value: money(Number(p.netSales7dAvg)), swatch: 'var(--series-2)', line: true },
                  { label: 'Bills', value: count(p.orders) },
                  { label: 'Units', value: count(p.units) },
                  { label: 'Gross profit', value: money(Number(p.grossProfit)) },
                ]} />
              }}
            />
            <Bar dataKey="netSales" fill="var(--series-1)" radius={[4, 4, 0, 0]} maxBarSize={24} isAnimationActive={false} />
            <Line dataKey="netSales7dAvg" stroke="var(--series-2)" strokeWidth={2} dot={false} activeDot={{ r: 4 }}
              strokeLinecap="round" strokeLinejoin="round" isAnimationActive={false} />
          </ComposedChart>
        </ResponsiveContainer>
      </div>
    </div>
  )
}

export type BarRow = { label: string; value: number; detail?: string }

/** Horizontal bars, one series, value at the tip. For category and store breakdowns. */
export function HBarChart({ rows, format, label }: { rows: BarRow[]; format: (v: number) => string; label: string }) {
  const height = Math.max(120, rows.length * 32 + 16)
  return (
    <div style={{ height }} role="img" aria-label={label}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={rows} layout="vertical" margin={{ top: 0, right: 72, bottom: 0, left: 0 }}>
          <CartesianGrid horizontal={false} stroke="var(--chart-grid)" />
          <XAxis type="number" {...axis} tickFormatter={(v: number) => format(v)} />
          <YAxis type="category" dataKey="label" {...axis} width={140} tick={{ fill: 'var(--foreground)', fontSize: 12 }} />
          <Tooltip
            cursor={{ fill: 'var(--muted)', opacity: 0.6 }}
            content={({ active, payload }) => {
              const r = active && payload?.[0]?.payload as BarRow | undefined
              if (!r) return null
              return <TooltipBox title={r.label} rows={[{ label: 'Value', value: format(r.value), swatch: 'var(--series-1)' },
                ...(r.detail ? [{ label: 'Share', value: r.detail }] : [])]} />
            }}
          />
          <Bar dataKey="value" fill="var(--series-1)" radius={[0, 4, 4, 0]} barSize={16} isAnimationActive={false}>
            <LabelList dataKey="value" position="right" formatter={(v: unknown) => format(Number(v))}
              style={{ fill: 'var(--foreground)', fontSize: 12 }} />
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </div>
  )
}
