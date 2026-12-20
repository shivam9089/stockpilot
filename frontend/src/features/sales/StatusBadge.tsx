import { Badge } from '@/components/ui/badge'
import type { OrderStatus } from '@/lib/types'
import { STATUS_LABEL } from './api'

const TONE: Record<OrderStatus, string> = {
  DRAFT: 'bg-muted text-muted-foreground',
  RESERVED: 'bg-amber-100 text-amber-900',
  PAID: 'bg-emerald-100 text-emerald-900',
  PARTIALLY_RETURNED: 'bg-sky-100 text-sky-900',
  RETURNED: 'bg-sky-100 text-sky-900',
  CANCELLED: 'bg-red-100 text-red-900',
}

export function StatusBadge({ status }: { status: OrderStatus }) {
  return <Badge className={TONE[status]}>{STATUS_LABEL[status]}</Badge>
}
