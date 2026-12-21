const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 })
const inrShort = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', notation: 'compact', maximumFractionDigits: 1 })
const num = new Intl.NumberFormat('en-IN')
const date = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })
const dateTime = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' })

export const money = (v: number | null | undefined) => (v == null ? '—' : inr.format(v))
export const moneyShort = (v: number) => inrShort.format(v)
export const count = (v: number) => num.format(v)
/** API dates are 'YYYY-MM-DD' calendar dates: parse as local, not UTC, or they shift a day. */
export const day = (iso: string | null | undefined) => (iso ? date.format(parseDay(iso)) : '—')
export const when = (iso: string) => dateTime.format(new Date(iso))

export function parseDay(iso: string) {
  const [y, m, d] = iso.split('-').map(Number)
  return new Date(y, m - 1, d)
}

export type ExpiryTone = 'expired' | 'soon' | 'ok' | 'none'

/** How urgent an expiry is, relative to the org's "today" (from the API, not the browser clock). */
export function expiryTone(expiry: string | null | undefined, today: string, soonDays = 30): ExpiryTone {
  if (!expiry) return 'none'
  const days = Math.round((parseDay(expiry).getTime() - parseDay(today).getTime()) / 86_400_000)
  if (days < 0) return 'expired'
  return days <= soonDays ? 'soon' : 'ok'
}

export function todayIso() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
