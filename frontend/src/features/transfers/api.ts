import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '@/lib/api'
import type { Page, StoreDirectoryEntry, TransferDetail, TransferRow, TransferStatus } from '@/lib/types'

export function useTransfers(storeId: number | undefined) {
  return useQuery({
    queryKey: ['transfers', storeId],
    queryFn: () => api.get<Page<TransferRow>>(`/stores/${storeId}/transfers`, { params: { size: 100 } }).then((r) => r.data),
    enabled: !!storeId,
  })
}

export function useTransfer(id: number) {
  return useQuery({ queryKey: ['transfer', id], queryFn: () => api.get<TransferDetail>(`/transfers/${id}`).then((r) => r.data) })
}

export function useStoreDirectory() {
  return useQuery({
    queryKey: ['store-directory'],
    queryFn: () => api.get<StoreDirectoryEntry[]>('/stores/directory').then((r) => r.data),
    staleTime: 5 * 60_000,
  })
}

function useDone() {
  const qc = useQueryClient()
  return (t: TransferDetail) => {
    qc.setQueryData(['transfer', t.id], t)
    return Promise.all([
      qc.invalidateQueries({ queryKey: ['transfers'] }),
      qc.invalidateQueries({ queryKey: ['stock'] }),
      qc.invalidateQueries({ queryKey: ['ledger'] }),
    ])
  }
}

export function useCreateTransfer() {
  const done = useDone()
  return useMutation({
    mutationFn: (body: { fromStoreId: number; toStoreId: number; note?: string; lines: { variantId: number; qty: number }[] }) =>
      api.post<TransferDetail>('/transfers', body).then((r) => r.data),
    onSuccess: done,
  })
}

export function useTransferAction(id: number) {
  const done = useDone()
  return useMutation({
    mutationFn: ({ action, body }: { action: 'approve' | 'reject' | 'cancel' | 'dispatch' | 'receive'; body?: object }) =>
      api.post<TransferDetail>(`/transfers/${id}/${action}`, body ?? {}).then((r) => r.data),
    onSuccess: done,
  })
}

export const TRANSFER_LABEL: Record<TransferStatus, string> = {
  REQUESTED: 'Requested', APPROVED: 'Approved', IN_TRANSIT: 'In transit', RECEIVED: 'Received', REJECTED: 'Rejected', CANCELLED: 'Cancelled',
}

export const TRANSFER_TONE: Record<TransferStatus, string> = {
  REQUESTED: 'bg-amber-100 text-amber-900', APPROVED: 'bg-sky-100 text-sky-900', IN_TRANSIT: 'bg-violet-100 text-violet-900',
  RECEIVED: 'bg-emerald-100 text-emerald-900', REJECTED: 'bg-red-100 text-red-900', CANCELLED: 'bg-muted text-muted-foreground',
}
