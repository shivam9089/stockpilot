import { useQueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'
import { Pagination } from '@/components/Pagination'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useSession } from '@/features/auth/session'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { day, when } from '@/lib/format'
import type { AlertType } from '@/lib/types'
import { useSearchState } from '@/lib/useSearchState'
import { cn } from '@/lib/utils'
import { ALERT_LABEL, ALERT_TONE, useAlertSummary, useAlerts, useJobRuns, useResolveAlert, useRunJob, type JobName } from './api'

const TYPES: AlertType[] = ['LOW_STOCK', 'NEAR_EXPIRY', 'EXPIRED', 'LEDGER_MISMATCH']

export function AlertsPage() {
  useDocumentTitle('Alerts')
  const { store } = useCurrentStore()
  const isOwner = useSession((s) => s.user?.role === 'OWNER')
  const { values, page, set } = useSearchState(['type', 'status'] as const)
  const status = values.status === 'RESOLVED' ? 'RESOLVED' : 'OPEN'
  const alerts = useAlerts(store?.id, { status, type: values.type as AlertType | '', page })
  const summary = useAlertSummary(store?.id, true)
  const resolve = useResolveAlert()
  if (!store) return null
  const s = summary.data
  const count: Record<AlertType, number | undefined> = {
    LOW_STOCK: s?.lowStock, NEAR_EXPIRY: s?.nearExpiry, EXPIRED: s?.expired, LEDGER_MISMATCH: s?.ledgerMismatch,
  }

  return (
    <section className="space-y-4">
      <div>
        <h1 className="text-2xl font-semibold">Alerts <span className="text-muted-foreground">· {store.name}</span></h1>
        <p className="text-sm text-muted-foreground">
          Low stock is checked after every sale or delivery; expiry and the ledger check run every night.
          Alerts close by themselves when the problem goes away.
        </p>
      </div>

      <div className="flex flex-wrap items-center gap-2" role="tablist" aria-label="Alert type">
        <Button size="sm" variant={!values.type ? 'default' : 'outline'} onClick={() => set({ type: '' })}>All open {s ? `(${s.open})` : ''}</Button>
        {TYPES.map((t) => (
          <Button key={t} size="sm" variant={values.type === t ? 'default' : 'outline'} onClick={() => set({ type: t })}>
            {ALERT_LABEL[t]}{count[t] ? ` (${count[t]})` : ''}
          </Button>
        ))}
        <Button size="sm" variant="ghost" className="ml-auto" onClick={() => set({ status: status === 'OPEN' ? 'RESOLVED' : '' })}>
          {status === 'OPEN' ? 'Show resolved' : 'Show open'}
        </Button>
      </div>

      <Card className={alerts.isPlaceholderData ? 'opacity-60' : undefined}>
        <CardContent className="p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Type</TableHead>
                <TableHead>Item</TableHead>
                <TableHead>Details</TableHead>
                <TableHead>Raised</TableHead>
                <TableHead className="w-28"><span className="sr-only">Actions</span></TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {alerts.data?.items.map((a) => (
                <TableRow key={a.id}>
                  <TableCell><Badge className={ALERT_TONE[a.type]}>{ALERT_LABEL[a.type]}</Badge></TableCell>
                  <TableCell>
                    <Link to={`/inventory/${a.variantId}?store=${store.id}`} className="font-medium hover:underline">{a.productName} {a.variantName}</Link>
                    <div className="text-xs text-muted-foreground">{a.sku}{a.batchNo && <> · batch {a.batchNo}{a.expiryDate && ` (exp ${day(a.expiryDate)})`}</>}</div>
                  </TableCell>
                  <TableCell className="text-sm">
                    {a.message}
                    {a.status === 'RESOLVED' && <div className="text-xs text-muted-foreground">{a.resolution}{a.resolvedByName ? ` · ${a.resolvedByName}` : ' · automatically'}{a.resolvedAt && ` · ${when(a.resolvedAt)}`}</div>}
                  </TableCell>
                  <TableCell className="whitespace-nowrap text-muted-foreground">{when(a.createdAt)}</TableCell>
                  <TableCell>
                    {a.status === 'OPEN' && (
                      <div className="flex gap-1">
                        {a.type === 'LOW_STOCK' && <Button size="xs" variant="outline" render={<Link to={`/purchase-orders/new?store=${store.id}`} />}>Order</Button>}
                        <Button size="xs" variant="ghost" disabled={resolve.isPending}
                          onClick={() => resolve.mutateAsync({ id: a.id }).then(() => toast.success('Resolved'), (err) => toast.error(toProblem(err).detail ?? 'Could not resolve'))}>
                          Resolve
                        </Button>
                      </div>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {alerts.data?.items.length === 0 && (
                <TableRow><TableCell colSpan={5} className="py-8 text-center text-muted-foreground">{status === 'OPEN' ? 'Nothing needs attention.' : 'No resolved alerts yet.'}</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
      {alerts.data && <Pagination {...alerts.data} onPage={(p) => set({ page: p })} />}

      {isOwner && <NightlyJobs />}
    </section>
  )
}

const JOBS: { name: JobName; title: string; what: string }[] = [
  { name: 'expiry-scan', title: 'Expiry check', what: 'Alerts for batches expiring within 30 days or already expired; one email per store.' },
  { name: 'reorder', title: 'Reorder', what: 'Draft purchase orders for items at or below their reorder level (preferred supplier).' },
  { name: 'ledger-reconcile', title: 'Ledger check', what: 'Confirms stock on hand matches the batches and the ledger.' },
]

/** Owners can run the nightly jobs now for their organization (they also run every night). */
function NightlyJobs() {
  return (
    <Card>
      <CardHeader><CardTitle className="text-base">Nightly jobs</CardTitle></CardHeader>
      <CardContent className="grid gap-3 md:grid-cols-3">
        {JOBS.map((j) => <JobCard key={j.name} {...j} />)}
      </CardContent>
    </Card>
  )
}

function JobCard({ name, title, what }: { name: JobName; title: string; what: string }) {
  const runs = useJobRuns(name, true)
  const run = useRunJob()
  const qc = useQueryClient()
  const last = runs.data?.[0]
  const running = !!last && ['STARTING', 'STARTED'].includes(last.status)
  // When a run finishes, the alerts (and purchase orders) it produced should show up.
  useEffect(() => {
    if (last && !running) void qc.invalidateQueries({ queryKey: ['alerts'] })
  }, [last, running, qc])
  return (
    <div className="rounded-lg border p-3 text-sm">
      <div className="flex items-center justify-between gap-2">
        <strong>{title}</strong>
        <Button size="xs" variant="outline" disabled={running || run.isPending}
          onClick={() => run.mutateAsync(name).catch((err) => toast.error(toProblem(err).detail ?? 'Could not start'))}>
          {running ? 'Running…' : 'Run now'}
        </Button>
      </div>
      <p className="mt-1 text-xs text-muted-foreground">{what}</p>
      {last && (
        <p className={cn('mt-2 text-xs', last.status === 'FAILED' && 'text-destructive')}>
          Last run {when(last.createdAt)}: {last.status.toLowerCase()}{last.summary ? ` · ${last.summary}` : ''}
          {name === 'reorder' && last.status === 'COMPLETED' && <> · <Link to="/purchase-orders?status=DRAFT" className="underline">drafts</Link></>}
        </p>
      )}
    </div>
  )
}
