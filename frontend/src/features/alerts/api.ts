import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '@/lib/api'
import type { AlertRow, AlertSummary, AlertType, JobRun, Page } from '@/lib/types'

export function useAlerts(storeId: number | undefined, query: { status: 'OPEN' | 'RESOLVED'; type?: AlertType | ''; page: number }) {
  return useQuery({
    queryKey: ['alerts', storeId, query],
    queryFn: () => api.get<Page<AlertRow>>(`/stores/${storeId}/alerts`, {
      params: Object.fromEntries(Object.entries(query).filter(([, v]) => v !== '' && v != null)),
    }).then((r) => r.data),
    enabled: !!storeId,
    placeholderData: keepPreviousData,
  })
}

/** Open counts for the header badge: refreshed every minute and whenever the window regains focus. */
export function useAlertSummary(storeId: number | undefined, enabled: boolean) {
  return useQuery({
    queryKey: ['alerts', storeId, 'summary'],
    queryFn: () => api.get<AlertSummary>(`/stores/${storeId}/alerts/summary`).then((r) => r.data),
    enabled: !!storeId && enabled,
    refetchInterval: 60_000,
  })
}

export function useResolveAlert() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, reason }: { id: number; reason?: string }) => api.post<AlertRow>(`/alerts/${id}/resolve`, { reason }).then((r) => r.data),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['alerts'] }),
  })
}

export type JobName = 'expiry-scan' | 'reorder' | 'ledger-reconcile'

export function useJobRuns(name: JobName, enabled: boolean) {
  return useQuery({
    queryKey: ['job-runs', name],
    queryFn: () => api.get<JobRun[]>(`/jobs/${name}/runs`).then((r) => r.data),
    enabled,
    // keep polling while the latest run is still going
    refetchInterval: (q) => (q.state.data?.[0] && ['STARTING', 'STARTED'].includes(q.state.data[0].status) ? 1000 : false),
  })
}

export function useRunJob() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (name: JobName) => api.post<JobRun>(`/jobs/${name}/run`).then((r) => r.data),
    onSuccess: (_, name) => qc.invalidateQueries({ queryKey: ['job-runs', name] }),
  })
}

export const ALERT_LABEL: Record<AlertType, string> = {
  LOW_STOCK: 'Low stock', NEAR_EXPIRY: 'Expiring soon', EXPIRED: 'Expired', LEDGER_MISMATCH: 'Ledger mismatch',
}

export const ALERT_TONE: Record<AlertType, string> = {
  LOW_STOCK: 'bg-amber-100 dark:bg-amber-950/60 text-amber-900 dark:text-amber-200', NEAR_EXPIRY: 'bg-orange-100 dark:bg-orange-950/60 text-orange-900 dark:text-orange-200',
  EXPIRED: 'bg-red-100 dark:bg-red-950/60 text-red-900 dark:text-red-200', LEDGER_MISMATCH: 'bg-violet-100 dark:bg-violet-950/60 text-violet-900 dark:text-violet-200',
}
