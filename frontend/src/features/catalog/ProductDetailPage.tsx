import { zodResolver } from '@hookform/resolvers/zod'
import { Pencil, Plus } from 'lucide-react'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link, useParams } from 'react-router'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { usePermissions } from '@/hooks/usePermissions'
import { toProblem } from '@/lib/api'
import { money, when } from '@/lib/format'
import { applyServerErrors } from '@/lib/forms'
import type { HistoryEntry, ProductDetail, Variant } from '@/lib/types'
import { useAddVariant, useCategories, useProduct, useProductHistory, useSuppliers, useUpdateProduct, useUpdateVariant, useVariantStock } from './api'
import { GST_RATES, emptyVariant, variantBody, variantSchema, type VariantValues } from './productSchema'
import { VariantFields } from './VariantFields'

export function ProductDetailPage() {
  const id = Number(useParams().id)
  const product = useProduct(id)
  const { editCatalog } = usePermissions()
  useDocumentTitle(product.data?.name ?? 'Product')

  if (product.isError) {
    return <p role="alert">{toProblem(product.error).status === 404 ? 'Product not found.' : toProblem(product.error).detail}</p>
  }
  if (!product.data) return <p className="text-muted-foreground">Loading…</p>
  const p = product.data

  return (
    <section className="space-y-8">
      <div>
        <Link to="/products" className="text-sm text-muted-foreground hover:underline">← Products</Link>
        <ProductHeader product={p} canEdit={editCatalog} />
      </div>
      <Variants product={p} canEdit={editCatalog} />
      <StockByStore variants={p.variants} />
      {editCatalog && <History productId={p.id} />}
    </section>
  )
}

const productSchema = z.object({
  name: z.string().trim().min(1, 'Name is required').max(200),
  brand: z.string().max(120),
  categoryId: z.string(),
  supplierId: z.string(),
  hsnCode: z.union([z.literal(''), z.string().regex(/^[0-9]{4,8}$/, '4-8 digits')]),
  gstRate: z.coerce.number<number>(),
  tracksExpiry: z.boolean(),
})
type ProductValues = z.infer<typeof productSchema>

function ProductHeader({ product: p, canEdit }: { product: ProductDetail; canEdit: boolean }) {
  const [editing, setEditing] = useState(false)
  const update = useUpdateProduct(p.id)

  return (
    <div className="mt-2 space-y-3">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">{p.name}</h1>
          <p className="mt-1 text-sm text-muted-foreground">
            {[p.brand, p.category?.name, p.supplier && `Supplier: ${p.supplier.name}`, p.hsnCode && `HSN ${p.hsnCode}`, `GST ${p.gstRate}%`]
              .filter(Boolean).join(' · ')}
          </p>
          <div className="mt-2 flex gap-2">
            {!p.active && <Badge variant="outline">Archived</Badge>}
            {p.tracksExpiry && <Badge variant="secondary">Batches & expiry tracked</Badge>}
          </div>
        </div>
        {canEdit && !editing && (
          <div className="flex gap-2">
            <Button variant="outline" onClick={() => setEditing(true)}><Pencil className="size-4" aria-hidden /> Edit</Button>
            <Button variant="ghost" disabled={update.isPending}
              onClick={() => update.mutate({ version: p.version, active: !p.active })}>
              {p.active ? 'Archive' : 'Restore'}
            </Button>
          </div>
        )}
      </div>
      {editing && <ProductEditForm product={p} onDone={() => setEditing(false)} />}
    </div>
  )
}

function ProductEditForm({ product: p, onDone }: { product: ProductDetail; onDone: () => void }) {
  const categories = useCategories()
  const suppliers = useSuppliers()
  const update = useUpdateProduct(p.id)
  const [error, setError] = useState<string | null>(null)
  const form = useForm<ProductValues>({
    resolver: zodResolver(productSchema),
    defaultValues: {
      name: p.name, brand: p.brand ?? '', categoryId: p.category ? String(p.category.id) : '',
      supplierId: p.supplier ? String(p.supplier.id) : '', hsnCode: p.hsnCode ?? '', gstRate: p.gstRate, tracksExpiry: p.tracksExpiry,
    },
  })
  const { errors, isSubmitting } = form.formState
  const tracksExpiry = useWatch({ control: form.control, name: 'tracksExpiry' })

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      await update.mutateAsync({
        version: p.version, name: v.name, brand: v.brand, hsnCode: v.hsnCode, gstRate: v.gstRate, tracksExpiry: v.tracksExpiry,
        ...(v.categoryId ? { categoryId: Number(v.categoryId) } : { clearCategory: true }),
        ...(v.supplierId ? { supplierId: Number(v.supplierId) } : { clearSupplier: true }),
      })
      onDone()
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <form onSubmit={onSubmit} className="grid gap-4 rounded-lg border bg-background p-4 sm:grid-cols-2" noValidate>
      <div className="sm:col-span-2"><FormError message={error} /></div>
      <TextField id="e-name" label="Name" error={errors.name?.message} {...form.register('name')} />
      <TextField id="e-brand" label="Brand" {...form.register('brand')} />
      <Field id="e-category" label="Category">
        <NativeSelect id="e-category" {...form.register('categoryId')}>
          <option value="">None</option>
          {categories.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </NativeSelect>
      </Field>
      <Field id="e-supplier" label="Preferred supplier">
        <NativeSelect id="e-supplier" {...form.register('supplierId')}>
          <option value="">None</option>
          {suppliers.data?.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
        </NativeSelect>
      </Field>
      <TextField id="e-hsn" label="HSN code" error={errors.hsnCode?.message} {...form.register('hsnCode')} />
      <Field id="e-gst" label="GST rate">
        <NativeSelect id="e-gst" {...form.register('gstRate')}>
          {GST_RATES.map((r) => <option key={r} value={r}>{r}%</option>)}
        </NativeSelect>
      </Field>
      <label className="flex items-center gap-2 text-sm sm:col-span-2">
        <Checkbox checked={tracksExpiry} onCheckedChange={(on) => form.setValue('tracksExpiry', on, { shouldDirty: true })} />
        Track batches and expiry dates
      </label>
      <div className="flex gap-2 sm:col-span-2">
        <Button type="submit" disabled={isSubmitting}>Save</Button>
        <Button type="button" variant="outline" onClick={onDone}>Cancel</Button>
      </div>
    </form>
  )
}

function Variants({ product: p, canEdit }: { product: ProductDetail; canEdit: boolean }) {
  const [editing, setEditing] = useState<Variant | 'new' | null>(null)
  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between">
        <h2 className="text-lg font-medium">Pack sizes</h2>
        {canEdit && <Button variant="outline" onClick={() => setEditing('new')}><Plus className="size-4" aria-hidden /> Add pack size</Button>}
      </div>
      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Pack</TableHead>
              <TableHead>SKU / barcode</TableHead>
              <TableHead className="text-right">MRP</TableHead>
              <TableHead className="text-right">Price</TableHead>
              <TableHead className="text-right">Cost</TableHead>
              <TableHead className="text-right">Reorder at</TableHead>
              {canEdit && <TableHead><span className="sr-only">Actions</span></TableHead>}
            </TableRow>
          </TableHeader>
          <TableBody>
            {p.variants.map((v) => (
              <TableRow key={v.id} className={v.active ? undefined : 'text-muted-foreground'}>
                <TableCell className="font-medium">{v.name} {!v.active && <Badge variant="outline">Inactive</Badge>}</TableCell>
                <TableCell className="font-mono text-xs">{v.sku}<br />{v.barcode ?? '—'}</TableCell>
                <TableCell className="text-right tabular-nums">{money(v.mrp)}</TableCell>
                <TableCell className="text-right tabular-nums">{money(v.sellPrice)}</TableCell>
                <TableCell className="text-right tabular-nums">{money(v.costPrice)}</TableCell>
                <TableCell className="text-right tabular-nums">{v.reorderLevel || '—'}</TableCell>
                {canEdit && (
                  <TableCell className="text-right">
                    <Button variant="ghost" size="sm" onClick={() => setEditing(v)}>Edit</Button>
                  </TableCell>
                )}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {editing && <VariantDialog productId={p.id} variant={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </div>
  )
}

const variantFormSchema = variantSchema.and(z.object({ active: z.boolean() }))
type VariantFormValues = VariantValues & { active: boolean }

function VariantDialog({ productId, variant, onClose }: { productId: number; variant: Variant | null; onClose: () => void }) {
  const add = useAddVariant(productId)
  const update = useUpdateVariant(productId)
  const [error, setError] = useState<string | null>(null)
  const form = useForm<VariantFormValues>({
    resolver: zodResolver(variantFormSchema),
    defaultValues: variant
      ? { sku: variant.sku, barcode: variant.barcode ?? '', name: variant.name, mrp: variant.mrp, sellPrice: variant.sellPrice,
          costPrice: variant.costPrice, reorderLevel: variant.reorderLevel, reorderQty: variant.reorderQty, active: variant.active }
      : { ...emptyVariant, active: true },
  })
  const active = useWatch({ control: form.control, name: 'active' })

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      if (variant) await update.mutateAsync({ id: variant.id, version: variant.version, ...variantBody(v), barcode: v.barcode, active: v.active })
      else await add.mutateAsync(variantBody(v))
      onClose()
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="sm:max-w-3xl">
        <DialogHeader><DialogTitle>{variant ? `Edit ${variant.name}` : 'Add pack size'}</DialogTitle></DialogHeader>
        <form onSubmit={onSubmit} className="grid gap-4" noValidate>
          <FormError message={error} />
          <VariantFields prefix="" idPrefix="vd" register={form.register} errors={form.formState.errors} />
          {variant && (
            <label className="flex items-center gap-2 text-sm">
              <Checkbox checked={active} onCheckedChange={(on) => form.setValue('active', on)} /> Active (can be stocked and sold)
            </label>
          )}
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={form.formState.isSubmitting}>Save</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}

function StockByStore({ variants }: { variants: Variant[] }) {
  const [picked, setVariantId] = useState(variants[0]?.id)
  // Derived, not synced in an effect: falls back to the first pack if the picked one is gone.
  const variantId = variants.some((v) => v.id === picked) ? picked : variants[0]?.id
  const stock = useVariantStock(variantId ?? 0)
  if (!variantId) return null
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-3">
        <h2 className="text-lg font-medium">Stock by store</h2>
        {variants.length > 1 && (
          <NativeSelect aria-label="Pack size" value={variantId} onChange={(e) => setVariantId(Number(e.target.value))}>
            {variants.map((v) => <option key={v.id} value={v.id}>{v.name}</option>)}
          </NativeSelect>
        )}
      </div>
      {stock.data?.length === 0 && <p className="text-sm text-muted-foreground">Not stocked in any of your stores yet.</p>}
      {!!stock.data?.length && (
        <div className="rounded-lg border bg-background">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Store</TableHead>
                <TableHead className="text-right">On hand</TableHead>
                <TableHead className="text-right">Reserved</TableHead>
                <TableHead className="text-right">Available</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {stock.data.map((s) => (
                <TableRow key={s.storeId}>
                  <TableCell>
                    <Link className="hover:underline" to={`/inventory/${variantId}?store=${s.storeId}`}>{s.storeName}</Link>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{s.onHand}</TableCell>
                  <TableCell className="text-right tabular-nums">{s.reserved}</TableCell>
                  <TableCell className="text-right font-medium tabular-nums">{s.available}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  )
}

const FIELD_LABEL: Record<string, string> = {
  name: 'Name', brand: 'Brand', category: 'Category', supplier: 'Supplier', hsnCode: 'HSN', gstRate: 'GST %', unit: 'Unit',
  tracksExpiry: 'Tracks expiry', active: 'Active', sku: 'SKU', barcode: 'Barcode', mrp: 'MRP', sellPrice: 'Price',
  costPrice: 'Cost', reorderLevel: 'Reorder at', reorderQty: 'Reorder qty',
}

const show = (v: unknown) => (v === null || v === undefined || v === '' ? '—' : typeof v === 'boolean' ? (v ? 'yes' : 'no') : String(v))

function History({ productId }: { productId: number }) {
  const [open, setOpen] = useState(false)
  const history = useProductHistory(productId, open)
  return (
    <div className="space-y-3">
      <div className="flex items-center gap-3">
        <h2 className="text-lg font-medium">Change history</h2>
        <Button variant="outline" size="sm" onClick={() => setOpen((o) => !o)} aria-expanded={open}>{open ? 'Hide' : 'Show'}</Button>
      </div>
      {open && history.isPending && <p className="text-muted-foreground">Loading…</p>}
      {open && history.data && (
        <ol className="space-y-3 border-l pl-4">
          {history.data.map((h: HistoryEntry) => (
            <li key={`${h.revision}-${h.entity}-${h.entityId}`} className="text-sm">
              <div>
                <span className="font-medium">{h.userName ?? 'System'}</span>{' '}
                <span className="text-muted-foreground">
                  {h.action.toLowerCase()} {h.entity === 'PRODUCT' ? 'the product' : h.entityLabel} · {when(h.at)}
                </span>
              </div>
              {h.action === 'UPDATED' && (
                <ul className="mt-1 text-muted-foreground">
                  {Object.entries(h.changes).map(([field, [was, now]]) => (
                    <li key={field}>{FIELD_LABEL[field] ?? field}: <s>{show(was)}</s> → <span className="text-foreground">{show(now)}</span></li>
                  ))}
                </ul>
              )}
            </li>
          ))}
        </ol>
      )}
    </div>
  )
}
