import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { api } from '@/lib/api'
import type { AdjustmentReason, MovementRow, MovementType, Page, StockDetail, StockRow, StockSummary } from '@/lib/types'

export interface StockQuery { q?: string; categoryId?: string; lowStock?: string; expiringWithinDays?: string; sort?: string; page: number }
export interface LedgerQuery { variantId?: string; type?: MovementType | ''; page: number }

export interface AdjustmentLineInput {
  variantId: number; qtyDelta: number; batchId?: number; batchNo?: string; expiryDate?: string; unitCost?: number
}

const clean = (o: object) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v != null))

export function useStock(storeId: number | undefined, query: StockQuery) {
  return useQuery({
    queryKey: ['stock', storeId, query],
    queryFn: () => api.get<Page<StockRow>>(`/stores/${storeId}/stock`, { params: clean(query) }).then((r) => r.data),
    enabled: !!storeId,
    placeholderData: keepPreviousData,
  })
}

export function useStockSummary(storeId: number | undefined) {
  return useQuery({
    queryKey: ['stock', storeId, 'summary'],
    queryFn: () => api.get<StockSummary>(`/stores/${storeId}/stock/summary`).then((r) => r.data),
    enabled: !!storeId,
  })
}

export function useStockDetail(storeId: number | undefined, variantId: number) {
  return useQuery({
    queryKey: ['stock', storeId, 'item', variantId],
    queryFn: () => api.get<StockDetail>(`/stores/${storeId}/stock/${variantId}`).then((r) => r.data),
    enabled: !!storeId,
  })
}

export function useLedger(storeId: number | undefined, query: LedgerQuery) {
  return useQuery({
    queryKey: ['ledger', storeId, query],
    queryFn: () => api.get<Page<MovementRow>>(`/stores/${storeId}/movements`, { params: clean(query) }).then((r) => r.data),
    enabled: !!storeId,
    placeholderData: keepPreviousData,
  })
}

export function useAdjustStock(storeId: number | undefined) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: { reason: AdjustmentReason; note?: string; lines: AdjustmentLineInput[] }) =>
      api.post(`/stores/${storeId}/adjustments`, body).then((r) => r.data),
    onSuccess: () => {
      toast.success('Stock updated')
      return Promise.all([
        qc.invalidateQueries({ queryKey: ['stock', storeId] }),
        qc.invalidateQueries({ queryKey: ['ledger', storeId] }),
        qc.invalidateQueries({ queryKey: ['variant-stock'] }),
      ])
    },
  })
}

export const MOVEMENT_LABEL: Record<MovementType, string> = {
  OPENING: 'Opening stock', ADJUSTMENT: 'Adjustment', SALE: 'Sale', RETURN: 'Return',
  PURCHASE_RECEIPT: 'Purchase receipt', TRANSFER_OUT: 'Transfer out', TRANSFER_IN: 'Transfer in', EXPIRY_WRITE_OFF: 'Expiry write-off',
}

export const REASON_LABEL: Record<AdjustmentReason, string> = {
  OPENING_STOCK: 'Opening stock', COUNT_CORRECTION: 'Stock count correction', DAMAGE: 'Damaged',
  THEFT: 'Theft / missing', EXPIRED: 'Expired, written off', OTHER: 'Other',
}
