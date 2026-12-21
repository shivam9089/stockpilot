import { zodResolver } from '@hookform/resolvers/zod'
import { Plus } from 'lucide-react'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { useCreateStore, useStores, useUpdateStore } from './api'

const schema = z.object({
  code: z.string().regex(/^[A-Za-z0-9-]{2,20}$/, '2-20 letters, digits or dashes'),
  name: z.string().trim().min(1, 'Name is required').max(120),
  type: z.enum(['OUTLET', 'WAREHOUSE']),
  address: z.string().max(500),
  gstin: z.union([z.literal(''), z.string().regex(/^[0-9A-Z]{15}$/, 'GSTIN is 15 capital letters/digits')]),
})
type Values = z.infer<typeof schema>

export function StoresPage() {
  useDocumentTitle('Stores')
  const stores = useStores()
  const update = useUpdateStore()
  const [open, setOpen] = useState(false)

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <p className="text-muted-foreground">Outlets sell; warehouses hold stock and supply outlets.</p>
        <Button onClick={() => setOpen(true)}><Plus className="size-4" aria-hidden /> Add store</Button>
      </div>
      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Code</TableHead>
              <TableHead>Name</TableHead>
              <TableHead>Type</TableHead>
              <TableHead>GSTIN</TableHead>
              <TableHead>Status</TableHead>
              <TableHead className="text-right"><span className="sr-only">Actions</span></TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {stores.isPending && <TableRow><TableCell colSpan={6}>Loading…</TableCell></TableRow>}
            {stores.data?.map((s) => (
              <TableRow key={s.id}>
                <TableCell className="font-mono text-xs">{s.code}</TableCell>
                <TableCell className="font-medium">{s.name}</TableCell>
                <TableCell>{s.type === 'OUTLET' ? 'Outlet' : 'Warehouse'}</TableCell>
                <TableCell className="text-muted-foreground">{s.gstin ?? '—'}</TableCell>
                <TableCell>{s.active ? <Badge variant="secondary">Active</Badge> : <Badge variant="outline">Inactive</Badge>}</TableCell>
                <TableCell className="text-right">
                  <Button variant="ghost" size="sm" disabled={update.isPending}
                    onClick={() => update.mutate({ id: s.id, active: !s.active })}>
                    {s.active ? 'Deactivate' : 'Activate'}
                  </Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      <CreateStoreDialog open={open} onOpenChange={setOpen} />
    </div>
  )
}

function CreateStoreDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (o: boolean) => void }) {
  const create = useCreateStore()
  const [error, setError] = useState<string | null>(null)
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { code: '', name: '', type: 'OUTLET', address: '', gstin: '' },
  })
  const { errors, isSubmitting } = form.formState

  const close = (o: boolean) => {
    if (!o) { form.reset(); setError(null) }
    onOpenChange(o)
  }

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      await create.mutateAsync({ ...v, address: v.address || undefined, gstin: v.gstin || undefined })
      close(false)
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <Dialog open={open} onOpenChange={close}>
      <DialogContent>
        <DialogHeader><DialogTitle>Add store</DialogTitle></DialogHeader>
        <form onSubmit={onSubmit} className="grid gap-3" noValidate>
          <FormError message={error} />
          <TextField id="store-code" label="Code" placeholder="BR-02" hint="Short id used on invoices" error={errors.code?.message} {...form.register('code')} />
          <TextField id="store-name" label="Name" error={errors.name?.message} {...form.register('name')} />
          <Field id="store-type" label="Type">
            <NativeSelect id="store-type" {...form.register('type')}>
              <option value="OUTLET">Outlet</option>
              <option value="WAREHOUSE">Warehouse</option>
            </NativeSelect>
          </Field>
          <TextField id="store-address" label="Address (optional)" error={errors.address?.message} {...form.register('address')} />
          <TextField id="store-gstin" label="GSTIN (optional)" error={errors.gstin?.message} {...form.register('gstin')} />
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => close(false)}>Cancel</Button>
            <Button type="submit" disabled={isSubmitting}>Create store</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
