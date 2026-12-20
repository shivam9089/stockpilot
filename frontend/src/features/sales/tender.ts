import type { PaymentInput } from './api'

export interface Tender { cash: string; upi: string; card: string; upiRef: string; cardRef: string }
export const EMPTY_TENDER: Tender = { cash: '', upi: '', card: '', upiRef: '', cardRef: '' }

export const amount = (v: string) => (v.trim() === '' ? 0 : Number(v))
export const round2 = (v: number) => Math.round(v * 100) / 100

/** What the cashier entered, checked the way the server checks it: enough in total, change only from cash. */
export function tenderState(total: number, t: Tender) {
  const cash = amount(t.cash), upi = amount(t.upi), card = amount(t.card)
  const invalid = [cash, upi, card].some((v) => Number.isNaN(v) || v < 0)
  const paid = round2(cash + upi + card)
  const nonCash = round2(upi + card)
  const due = round2(Math.max(0, total - paid))
  const change = round2(Math.max(0, paid - total))
  const error = invalid ? 'Amounts must be positive numbers'
    : nonCash > total ? 'UPI and card together can\'t be more than the bill'
    : null
  return { paid, due, change, error, ok: !error && due === 0 }
}

export function toPayments(t: Tender): PaymentInput[] {
  const out: PaymentInput[] = []
  if (amount(t.upi) > 0) out.push({ method: 'UPI', amount: amount(t.upi), ...(t.upiRef.trim() ? { reference: t.upiRef.trim() } : {}) })
  if (amount(t.card) > 0) out.push({ method: 'CARD', amount: amount(t.card), ...(t.cardRef.trim() ? { reference: t.cardRef.trim() } : {}) })
  if (amount(t.cash) > 0) out.push({ method: 'CASH', amount: amount(t.cash) })
  return out
}
