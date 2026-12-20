import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { when } from '@/lib/format'
import type { ActivityEntry } from '@/lib/types'

const LABEL: Record<string, string> = {
  CREATED: 'Created', EDITED: 'Edited', SENT: 'Sent', RECEIVED: 'Received', CLOSED: 'Closed short', CANCELLED: 'Cancelled',
  REQUESTED: 'Requested', APPROVED: 'Approved', REJECTED: 'Rejected', DISPATCHED: 'Dispatched',
  SOLD: 'Sold', HELD: 'Held', PAID: 'Paid', RETURNED: 'Return', EXPIRED: 'Hold expired',
}

/** Who did what to a document, oldest first. */
export function ActivityTimeline({ entries }: { entries: ActivityEntry[] }) {
  return (
    <Card>
      <CardHeader><CardTitle className="text-base">Activity</CardTitle></CardHeader>
      <CardContent>
        {entries.length === 0 ? <p className="text-sm text-muted-foreground">Nothing yet.</p> : (
          <ol className="relative space-y-3 border-l pl-4">
            {entries.map((e) => (
              <li key={e.id} className="text-sm">
                <span className="absolute -left-[5px] mt-1.5 size-2.5 rounded-full border bg-background" aria-hidden />
                <div><strong>{LABEL[e.action] ?? e.action}</strong>{e.detail && <span className="text-muted-foreground"> · {e.detail}</span>}</div>
                <div className="text-xs text-muted-foreground">{when(e.at)}{e.userName ? ` · ${e.userName}` : ' · system'}</div>
              </li>
            ))}
          </ol>
        )}
      </CardContent>
    </Card>
  )
}
