import { Badge } from '@/components/ui/badge'
import type { OrderStatus } from '@/lib/types'
import { STATUS_LABEL } from './api'

const TONE: Record<OrderStatus, string> = {
  DRAFT: 'bg-muted text-muted-foreground',
  RESERVED: 'bg-amber-100 dark:bg-amber-950/60 text-amber-900 dark:text-amber-200',
  PAID: 'bg-emerald-100 dark:bg-emerald-950/60 text-emerald-900 dark:text-emerald-200',
  PARTIALLY_RETURNED: 'bg-sky-100 dark:bg-sky-950/60 text-sky-900 dark:text-sky-200',
  RETURNED: 'bg-sky-100 dark:bg-sky-950/60 text-sky-900 dark:text-sky-200',
  CANCELLED: 'bg-red-100 dark:bg-red-950/60 text-red-900 dark:text-red-200',
}

export function StatusBadge({ status }: { status: OrderStatus }) {
  return <Badge className={TONE[status]}>{STATUS_LABEL[status]}</Badge>
}
