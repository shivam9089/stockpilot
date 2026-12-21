import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Download, Upload } from 'lucide-react'
import { useRef, useState } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { api, toProblem } from '@/lib/api'
import { when } from '@/lib/format'
import type { ImportError, JobRun } from '@/lib/types'

const HEADER = 'sku,product,variant,brand,category,gst_rate,hsn,mrp,sell_price,cost_price,barcode,reorder_level,reorder_qty,tracks_expiry,unit'
const SAMPLE = `${HEADER}\nPCM-500-10,Paracetamol 500mg,Strip of 10,Cipla,Pain relief,12,3004,30,28,18,8901234567001,20,100,true,STRIP\n`
const running = (r?: JobRun) => !!r && ['STARTING', 'STARTED'].includes(r.status)

async function download(path: string, fileName: string) {
  const { data } = await api.get<Blob>(path, { responseType: 'blob' })
  const url = URL.createObjectURL(data)
  const a = Object.assign(document.createElement('a'), { href: url, download: fileName })
  a.click()
  URL.revokeObjectURL(url)
}

/** Bulk-load the catalog from a CSV. The import runs in the background; bad rows are skipped and listed. */
export function ImportPage() {
  useDocumentTitle('Import products')
  const qc = useQueryClient()
  const input = useRef<HTMLInputElement>(null)
  const [selected, setSelected] = useState<number | null>(null)
  const runs = useQuery({
    queryKey: ['imports'],
    queryFn: () => api.get<JobRun[]>('/imports/products').then((r) => r.data),
    refetchInterval: (q) => (q.state.data?.some(running) ? 1000 : false),
  })
  const current = runs.data?.find((r) => r.executionId === selected) ?? runs.data?.[0]
  const errors = useQuery({
    queryKey: ['imports', current?.executionId, 'errors', current?.skipped],
    queryFn: () => api.get<ImportError[]>(`/imports/products/${current!.executionId}/errors`).then((r) => r.data),
    enabled: !!current && current.skipped > 0,
  })
  const upload = useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.append('file', file)
      return api.post<JobRun>('/imports/products', form).then((r) => r.data)
    },
    onSuccess: (run) => {
      setSelected(run.executionId)
      void qc.invalidateQueries({ queryKey: ['imports'] })
      void qc.invalidateQueries({ queryKey: ['products'] })
    },
  })
  const restart = useMutation({
    mutationFn: (id: number) => api.post<JobRun>(`/imports/products/${id}/restart`).then((r) => r.data),
    onSuccess: (run) => { setSelected(run.executionId); void qc.invalidateQueries({ queryKey: ['imports'] }) },
  })

  return (
    <section className="space-y-4">
      <div>
        <Link to="/products" className="text-sm text-muted-foreground hover:underline">← Products</Link>
        <h1 className="mt-2 text-2xl font-semibold">Import products from CSV</h1>
        <p className="text-sm text-muted-foreground">
          One row per pack size. Rows with the same product name and brand become variants of one product; categories are created as needed.
          Rows with problems are skipped and listed below, the rest are imported.
        </p>
      </div>
      <Card>
        <CardContent className="flex flex-wrap items-center gap-3 pt-6">
          <input ref={input} type="file" accept=".csv,text/csv" className="sr-only" aria-label="CSV file"
            onChange={(e) => {
              const f = e.target.files?.[0]
              if (f) upload.mutateAsync(f).catch((err) => toast.error(toProblem(err).detail ?? 'Upload failed'))
              e.target.value = ''
            }} />
          <Button disabled={upload.isPending || running(runs.data?.[0])} onClick={() => input.current?.click()}>
            <Upload className="size-4" aria-hidden /> {upload.isPending ? 'Uploading…' : 'Choose CSV file'}
          </Button>
          <Button variant="outline" onClick={() => {
            const url = URL.createObjectURL(new Blob([SAMPLE], { type: 'text/csv' }))
            Object.assign(document.createElement('a'), { href: url, download: 'products-template.csv' }).click()
            URL.revokeObjectURL(url)
          }}><Download className="size-4" aria-hidden /> Template</Button>
          <code className="w-full overflow-x-auto text-xs text-muted-foreground">{HEADER}</code>
        </CardContent>
      </Card>

      {current && (
        <Card>
          <CardHeader className="flex-row items-center justify-between">
            <CardTitle className="text-base">{current.fileName ?? 'Import'} · {when(current.createdAt)}</CardTitle>
            <Badge className={current.status === 'COMPLETED' ? 'bg-emerald-100 dark:bg-emerald-950/60 text-emerald-900 dark:text-emerald-200' : current.status === 'FAILED' ? 'bg-red-100 dark:bg-red-950/60 text-red-900 dark:text-red-200' : 'bg-sky-100 dark:bg-sky-950/60 text-sky-900 dark:text-sky-200'}>
              {current.status.toLowerCase()}
            </Badge>
          </CardHeader>
          <CardContent className="space-y-3 text-sm">
            <div aria-live="polite">
              {running(current) ? `Working… ${current.read} rows read, ${current.written} imported so far` :
                `${current.read} rows read · ${current.written} imported · ${current.skipped} skipped`}
            </div>
            {current.status === 'FAILED' && (
              <div className="flex flex-wrap items-center gap-2 text-destructive">
                {current.summary}
                <Button size="sm" variant="outline" disabled={restart.isPending}
                  onClick={() => restart.mutateAsync(current.executionId).catch((err) => toast.error(toProblem(err).detail ?? 'Could not restart'))}>
                  Retry from where it stopped
                </Button>
              </div>
            )}
            {current.skipped > 0 && (
              <>
                <div className="flex items-center justify-between">
                  <strong>Skipped rows</strong>
                  <Button size="sm" variant="outline" onClick={() => download(`/imports/products/${current.executionId}/errors.csv`, `import-${current.executionId}-errors.csv`)
                    .catch(() => toast.error('Download failed'))}>
                    <Download className="size-4" aria-hidden /> Error report (CSV)
                  </Button>
                </div>
                <Table>
                  <TableHeader><TableRow><TableHead className="w-20">Line</TableHead><TableHead>SKU</TableHead><TableHead>Problem</TableHead></TableRow></TableHeader>
                  <TableBody>
                    {errors.data?.slice(0, 100).map((e) => (
                      <TableRow key={`${e.lineNo}-${e.message}`}><TableCell>{e.lineNo}</TableCell><TableCell>{e.sku ?? '—'}</TableCell><TableCell>{e.message}</TableCell></TableRow>
                    ))}
                  </TableBody>
                </Table>
                {(errors.data?.length ?? 0) > 100 && <p className="text-xs text-muted-foreground">Showing 100; the CSV has all of them.</p>}
              </>
            )}
          </CardContent>
        </Card>
      )}

      {(runs.data?.length ?? 0) > 1 && (
        <Card>
          <CardHeader><CardTitle className="text-base">Earlier imports</CardTitle></CardHeader>
          <CardContent className="p-0">
            <Table>
              <TableBody>
                {runs.data!.map((r) => (
                  <TableRow key={r.executionId} className="cursor-pointer" onClick={() => setSelected(r.executionId)}>
                    <TableCell>{r.fileName}</TableCell>
                    <TableCell className="text-muted-foreground">{when(r.createdAt)}</TableCell>
                    <TableCell>{r.status.toLowerCase()}</TableCell>
                    <TableCell className="text-right tabular-nums">{r.written} imported · {r.skipped} skipped</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      )}
    </section>
  )
}
