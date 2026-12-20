import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '@/lib/api'
import type { OrderDetail, OrderRow, OrderStatus, Page, PaymentMethod, SalesSummary } from '@/lib/types'

export interface PaymentInput { method: PaymentMethod; amount: number; reference?: string }
export interface LineInput { variantId: number; qty: number; discount?: number }
export interface CustomerInput { name?: string; phone?: string; gstin?: string }
export interface OrdersQuery { status?: OrderStatus | ''; q?: string; from?: string; to?: string; page: number }

const clean = (o: object) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v != null))

export function useOrders(storeId: number | undefined, query: OrdersQuery) {
  return useQuery({
    queryKey: ['orders', storeId, query],
    queryFn: () => api.get<Page<OrderRow>>(`/stores/${storeId}/orders`, { params: clean(query) }).then((r) => r.data),
    enabled: !!storeId,
    placeholderData: keepPreviousData,
  })
}

export function useOrder(orderId: number) {
  return useQuery({
    queryKey: ['order', orderId],
    queryFn: () => api.get<OrderDetail>(`/orders/${orderId}`).then((r) => r.data),
  })
}

export function useSalesSummary(storeId: number | undefined) {
  return useQuery({
    queryKey: ['orders', storeId, 'summary'],
    queryFn: () => api.get<SalesSummary>(`/stores/${storeId}/sales/summary`).then((r) => r.data),
    enabled: !!storeId,
  })
}

/** After any sale, stock and order lists are stale. */
function useInvalidateSales() {
  const qc = useQueryClient()
  return (order: OrderDetail) => {
    qc.setQueryData(['order', order.id], order)
    return Promise.all([
      qc.invalidateQueries({ queryKey: ['orders', order.storeId] }),
      qc.invalidateQueries({ queryKey: ['stock', order.storeId] }),
      qc.invalidateQueries({ queryKey: ['ledger', order.storeId] }),
      qc.invalidateQueries({ queryKey: ['variant-stock'] }),
    ])
  }
}

/** The Idempotency-Key makes a retried request (timeout, double tap) return the same sale. */
export function useCheckout(storeId: number | undefined) {
  const done = useInvalidateSales()
  return useMutation({
    mutationFn: ({ key, ...body }: { key: string; customer?: CustomerInput; lines: LineInput[]; payments: PaymentInput[] }) =>
      api.post<OrderDetail>(`/stores/${storeId}/checkout`, body, { headers: { 'Idempotency-Key': key } }).then((r) => r.data),
    onSuccess: done,
  })
}

export function useHoldOrder(storeId: number | undefined) {
  const done = useInvalidateSales()
  return useMutation({
    mutationFn: (body: { customer?: CustomerInput; lines: LineInput[] }) =>
      api.post<OrderDetail>(`/stores/${storeId}/orders`, { ...body, hold: true }).then((r) => r.data),
    onSuccess: done,
  })
}

export function usePayOrder(orderId: number) {
  const done = useInvalidateSales()
  return useMutation({
    mutationFn: (payments: PaymentInput[]) => api.post<OrderDetail>(`/orders/${orderId}/pay`, { payments }).then((r) => r.data),
    onSuccess: done,
  })
}

export function useCancelOrder(orderId: number) {
  const done = useInvalidateSales()
  return useMutation({
    mutationFn: (reason: string) => api.post<OrderDetail>(`/orders/${orderId}/cancel`, { reason: reason || undefined }).then((r) => r.data),
    onSuccess: done,
  })
}

export function useReturnItems(orderId: number) {
  const done = useInvalidateSales()
  return useMutation({
    mutationFn: (body: { lines: { lineId: number; qty: number }[]; refundMethod: PaymentMethod; reason?: string }) =>
      api.post<OrderDetail>(`/orders/${orderId}/returns`, body).then((r) => r.data),
    onSuccess: done,
  })
}

/**
 * The PDF needs the Authorization header, so it can't be a plain link: fetch it as a blob and
 * open it in a new tab, where the browser's viewer prints it. The tab is opened first (inside the
 * click) so pop-up blockers allow it.
 */
export async function openInvoice(orderId: number) {
  const tab = window.open('', '_blank')
  try {
    const { data } = await api.get<Blob>(`/orders/${orderId}/invoice.pdf`, { responseType: 'blob' })
    const url = URL.createObjectURL(data)
    if (tab) tab.location.href = url
    else window.location.href = url
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  } catch (err) {
    tab?.close()
    throw err
  }
}

export const STATUS_LABEL: Record<OrderStatus, string> = {
  DRAFT: 'Draft', RESERVED: 'Held', PAID: 'Paid', PARTIALLY_RETURNED: 'Part returned', RETURNED: 'Returned', CANCELLED: 'Cancelled',
}

export const METHOD_LABEL: Record<PaymentMethod, string> = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card' }
