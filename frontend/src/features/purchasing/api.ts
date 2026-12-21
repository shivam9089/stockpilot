import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '@/lib/api'
import type { Page, PoDetail, PoRow, PoStatus } from '@/lib/types'

export interface PoLineInput { variantId: number; qty: number; unitCost?: number }
export interface PoInput { supplierId: number; expectedDate?: string; note?: string; lines: PoLineInput[] }
export interface ReceiptLineInput { lineId: number; qty: number; batchNo?: string; expiryDate?: string; unitCost?: number }

const clean = (o: object) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v != null && v !== false))

export function usePurchaseOrders(storeId: number | undefined, query: { status?: PoStatus | ''; open?: boolean; page: number }) {
  return useQuery({
    queryKey: ['purchase-orders', storeId, query],
    queryFn: () => api.get<Page<PoRow>>(`/stores/${storeId}/purchase-orders`, { params: clean(query) }).then((r) => r.data),
    enabled: !!storeId,
    placeholderData: keepPreviousData,
  })
}

export function usePurchaseOrder(id: number) {
  return useQuery({ queryKey: ['purchase-order', id], queryFn: () => api.get<PoDetail>(`/purchase-orders/${id}`).then((r) => r.data) })
}

function useDone() {
  const qc = useQueryClient()
  return (po: PoDetail) => {
    qc.setQueryData(['purchase-order', po.id], po)
    return Promise.all([
      qc.invalidateQueries({ queryKey: ['purchase-orders', po.storeId] }),
      qc.invalidateQueries({ queryKey: ['stock', po.storeId] }),
      qc.invalidateQueries({ queryKey: ['ledger', po.storeId] }),
    ])
  }
}

export function useCreatePo(storeId: number | undefined) {
  const done = useDone()
  return useMutation({
    mutationFn: (body: PoInput) => api.post<PoDetail>(`/stores/${storeId}/purchase-orders`, body).then((r) => r.data),
    onSuccess: done,
  })
}

export function usePoAction(id: number) {
  const done = useDone()
  return useMutation({
    mutationFn: ({ action, body }: { action: 'send' | 'cancel' | 'receipts'; body?: object }) =>
      api.post<PoDetail>(`/purchase-orders/${id}/${action}`, body ?? {}).then((r) => r.data),
    onSuccess: done,
  })
}

export const PO_STATUS_LABEL: Record<PoStatus, string> = {
  DRAFT: 'Draft', SENT: 'Sent', PARTIALLY_RECEIVED: 'Part received', RECEIVED: 'Received', CLOSED: 'Closed short', CANCELLED: 'Cancelled',
}

export const PO_TONE: Record<PoStatus, string> = {
  DRAFT: 'bg-muted text-muted-foreground', SENT: 'bg-sky-100 dark:bg-sky-950/60 text-sky-900 dark:text-sky-200', PARTIALLY_RECEIVED: 'bg-amber-100 dark:bg-amber-950/60 text-amber-900 dark:text-amber-200',
  RECEIVED: 'bg-emerald-100 dark:bg-emerald-950/60 text-emerald-900 dark:text-emerald-200', CLOSED: 'bg-slate-200 dark:bg-slate-800 text-slate-800 dark:text-slate-300', CANCELLED: 'bg-red-100 dark:bg-red-950/60 text-red-900 dark:text-red-200',
}
