import { ChevronLeft, ChevronRight } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { count } from '@/lib/format'

export function Pagination({ page, totalPages, totalElements, onPage }: {
  page: number
  totalPages: number
  totalElements: number
  onPage: (page: number) => void
}) {
  if (totalElements === 0) return null
  return (
    <nav className="flex items-center justify-between gap-2 text-sm text-muted-foreground" aria-label="Pagination">
      <span>{count(totalElements)} results</span>
      <div className="flex items-center gap-2">
        <Button variant="outline" size="sm" disabled={page === 0} onClick={() => onPage(page - 1)}>
          <ChevronLeft className="size-4" aria-hidden /> Previous
        </Button>
        <span aria-current="page">Page {page + 1} of {Math.max(totalPages, 1)}</span>
        <Button variant="outline" size="sm" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>
          Next <ChevronRight className="size-4" aria-hidden />
        </Button>
      </div>
    </nav>
  )
}
