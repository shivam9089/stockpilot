import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { api } from '@/lib/api'
import type { ReportDashboard, SalesTrend, SlowMovers, StockValuation, StoreComparison, TopProducts } from '@/lib/types'

// Reports are cached by the API (X-Cache) and change only when stock moves, so a minute of
// client-side freshness is plenty; the dashboard refreshes itself every minute.
const STALE = 60_000

function useReport<T>(key: unknown[], url: string, params: Record<string, unknown>, enabled: boolean) {
  return useQuery({
    queryKey: ['reports', ...key, params],
    queryFn: () => api.get<T>(url, {
      params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== '' && v != null)),
    }).then((r) => r.data),
    enabled,
    staleTime: STALE,
    placeholderData: keepPreviousData,
  })
}

export function useDashboardReport(storeId: number | undefined, days: number, enabled = true) {
  return useQuery({
    queryKey: ['reports', storeId, 'dashboard', days],
    queryFn: () => api.get<ReportDashboard>(`/stores/${storeId}/reports/dashboard`, { params: { days } }).then((r) => r.data),
    enabled: !!storeId && enabled,
    staleTime: STALE,
    refetchInterval: STALE,
    placeholderData: keepPreviousData,
  })
}

export type DateRange = { from?: string; to?: string }

export const useSalesTrend = (storeId: number | undefined, range: DateRange) =>
  useReport<SalesTrend>([storeId, 'trend'], `/stores/${storeId}/reports/sales-trend`, range, !!storeId)

export const useTopProducts = (storeId: number | undefined, range: DateRange, limit = 100) =>
  useReport<TopProducts>([storeId, 'top'], `/stores/${storeId}/reports/top-products`, { ...range, limit }, !!storeId)

export const useSlowMovers = (storeId: number | undefined, q: { windowDays: number; minCoverDays: number }) =>
  useReport<SlowMovers>([storeId, 'slow'], `/stores/${storeId}/reports/slow-movers`, { ...q, limit: 200 }, !!storeId)

export const useStockValuation = (storeId: number | undefined) =>
  useReport<StockValuation>([storeId, 'valuation'], `/stores/${storeId}/reports/stock-valuation`, {}, !!storeId)

export const useStoreComparison = (range: DateRange, enabled: boolean) =>
  useReport<StoreComparison>(['stores'], '/reports/stores', range, enabled)
