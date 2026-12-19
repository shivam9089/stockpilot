import { Badge } from '@/components/ui/badge'
import { day, expiryTone } from '@/lib/format'

export function ExpiryBadge({ expiry, today }: { expiry: string | null | undefined; today: string }) {
  const tone = expiryTone(expiry, today)
  if (tone === 'none') return <span className="text-muted-foreground">—</span>
  if (tone === 'expired') return <Badge variant="destructive">Expired {day(expiry)}</Badge>
  if (tone === 'soon') return <Badge className="bg-amber-100 text-amber-900">{day(expiry)}</Badge>
  return <span>{day(expiry)}</span>
}
