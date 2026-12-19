import { zodResolver } from '@hookform/resolvers/zod'
import { Plus } from 'lucide-react'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { RequireRole } from '@/features/auth/guards'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { applyServerErrors } from '@/lib/forms'
import type { Supplier } from '@/lib/types'
import { useCategories, useCreateCategory, useSaveSupplier, useSuppliers } from './api'

export function CatalogSetupPage() {
  useDocumentTitle('Suppliers & categories')
  return (
    <RequireRole roles={['OWNER', 'MANAGER']}>
      <section className="space-y-10">
        <h1 className="text-2xl font-semibold">Suppliers &amp; categories</h1>
        <Suppliers />
        <Categories />
      </section>
    </RequireRole>
  )
}

function Categories() {
  const categories = useCategories()
  const create = useCreateCategory()
  const [name, setName] = useState('')
  const [error, setError] = useState<string | null>(null)

  const add = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!name.trim()) return
    setError(null)
    try {
      await create.mutateAsync({ name: name.trim() })
      setName('')
    } catch (err) {
      setError(toProblem(err).detail ?? 'Could not add')
    }
  }

  return (
    <div className="space-y-3">
      <h2 className="text-lg font-medium">Categories</h2>
      <form onSubmit={add} className="flex max-w-md gap-2">
        <Input aria-label="New category name" placeholder="New category" value={name} onChange={(e) => setName(e.target.value)} />
        <Button type="submit" disabled={create.isPending}>Add</Button>
      </form>
      <FormError message={error} />
      <ul className="flex flex-wrap gap-2">
        {categories.data?.map((c) => (
          <li key={c.id}><Badge variant="secondary">{c.name} · {c.productCount}</Badge></li>
        ))}
      </ul>
    </div>
  )
}

function Suppliers() {
  const suppliers = useSuppliers()
  const save = useSaveSupplier()
  const [editing, setEditing] = useState<Supplier | 'new' | null>(null)
  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between">
        <h2 className="text-lg font-medium">Suppliers</h2>
        <Button onClick={() => setEditing('new')}><Plus className="size-4" aria-hidden /> Add supplier</Button>
      </div>
      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              <TableHead>Contact</TableHead>
              <TableHead className="text-right">Lead time</TableHead>
              <TableHead>Status</TableHead>
              <TableHead><span className="sr-only">Actions</span></TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {suppliers.data?.length === 0 && <TableRow><TableCell colSpan={5} className="text-muted-foreground">No suppliers yet.</TableCell></TableRow>}
            {suppliers.data?.map((s) => (
              <TableRow key={s.id}>
                <TableCell className="font-medium">{s.name}<div className="text-xs text-muted-foreground">{s.gstin ?? ''}</div></TableCell>
                <TableCell className="text-sm">{[s.phone, s.email].filter(Boolean).join(' · ') || '—'}</TableCell>
                <TableCell className="text-right tabular-nums">{s.leadTimeDays} days</TableCell>
                <TableCell>{s.active ? <Badge variant="secondary">Active</Badge> : <Badge variant="outline">Inactive</Badge>}</TableCell>
                <TableCell className="space-x-1 text-right whitespace-nowrap">
                  <Button variant="ghost" size="sm" onClick={() => setEditing(s)}>Edit</Button>
                  <Button variant="ghost" size="sm" disabled={save.isPending} onClick={() => save.mutate({ id: s.id, name: s.name, active: !s.active })}>
                    {s.active ? 'Deactivate' : 'Activate'}
                  </Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {editing && <SupplierDialog supplier={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </div>
  )
}

const supplierSchema = z.object({
  name: z.string().trim().min(1, 'Name is required').max(120),
  gstin: z.union([z.literal(''), z.string().regex(/^[0-9A-Z]{15}$/, 'GSTIN is 15 capital letters/digits')]),
  phone: z.string().max(20),
  email: z.union([z.literal(''), z.email('Enter a valid email')]),
  address: z.string().max(500),
  leadTimeDays: z.coerce.number<number>().int().min(0).max(365),
})
type SupplierValues = z.infer<typeof supplierSchema>

function SupplierDialog({ supplier, onClose }: { supplier: Supplier | null; onClose: () => void }) {
  const save = useSaveSupplier()
  const [error, setError] = useState<string | null>(null)
  const form = useForm<SupplierValues>({
    resolver: zodResolver(supplierSchema),
    defaultValues: {
      name: supplier?.name ?? '', gstin: supplier?.gstin ?? '', phone: supplier?.phone ?? '', email: supplier?.email ?? '',
      address: supplier?.address ?? '', leadTimeDays: supplier?.leadTimeDays ?? 7,
    },
  })
  const { errors, isSubmitting } = form.formState
  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      await save.mutateAsync({ ...v, ...(supplier ? { id: supplier.id } : {}) })
      onClose()
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader><DialogTitle>{supplier ? `Edit ${supplier.name}` : 'Add supplier'}</DialogTitle></DialogHeader>
        <form onSubmit={onSubmit} className="grid gap-3" noValidate>
          <FormError message={error} />
          <TextField id="s-name" label="Name" error={errors.name?.message} {...form.register('name')} />
          <TextField id="s-gstin" label="GSTIN (optional)" error={errors.gstin?.message} {...form.register('gstin')} />
          <TextField id="s-phone" label="Phone (optional)" error={errors.phone?.message} {...form.register('phone')} />
          <TextField id="s-email" label="Order email (optional)" type="email" error={errors.email?.message} {...form.register('email')} />
          <TextField id="s-address" label="Address (optional)" {...form.register('address')} />
          <TextField id="s-lead" label="Lead time (days)" type="number" min="0" max="365" error={errors.leadTimeDays?.message} {...form.register('leadTimeDays')} />
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={isSubmitting}>Save</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
