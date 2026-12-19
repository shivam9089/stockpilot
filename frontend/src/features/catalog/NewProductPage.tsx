import { zodResolver } from '@hookform/resolvers/zod'
import { Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { useFieldArray, useForm, useWatch } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { RequireRole } from '@/features/auth/guards'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { useCategories, useCreateProduct, useSuppliers } from './api'
import { GST_RATES, emptyVariant, variantBody, variantSchema } from './productSchema'
import { VariantFields } from './VariantFields'

const schema = z.object({
  name: z.string().trim().min(1, 'Name is required').max(200),
  brand: z.string().max(120),
  categoryId: z.string(),
  supplierId: z.string(),
  hsnCode: z.union([z.literal(''), z.string().regex(/^[0-9]{4,8}$/, '4-8 digits')]),
  gstRate: z.coerce.number<number>(),
  tracksExpiry: z.boolean(),
  variants: z.array(variantSchema).min(1, 'Add at least one pack size'),
})
type Values = z.infer<typeof schema>

export function NewProductPage() {
  return <RequireRole roles={['OWNER', 'MANAGER']}><NewProductForm /></RequireRole>
}

function NewProductForm() {
  useDocumentTitle('New product')
  const navigate = useNavigate()
  const categories = useCategories()
  const suppliers = useSuppliers()
  const create = useCreateProduct()
  const [error, setError] = useState<string | null>(null)
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { name: '', brand: '', categoryId: '', supplierId: '', hsnCode: '', gstRate: 12, tracksExpiry: true, variants: [emptyVariant] },
  })
  const variants = useFieldArray({ control: form.control, name: 'variants' })
  const { errors, isSubmitting } = form.formState
  const tracksExpiry = useWatch({ control: form.control, name: 'tracksExpiry' })

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      const p = await create.mutateAsync({
        name: v.name, gstRate: v.gstRate, tracksExpiry: v.tracksExpiry, variants: v.variants.map(variantBody),
        ...(v.brand ? { brand: v.brand } : {}), ...(v.hsnCode ? { hsnCode: v.hsnCode } : {}),
        ...(v.categoryId ? { categoryId: Number(v.categoryId) } : {}), ...(v.supplierId ? { supplierId: Number(v.supplierId) } : {}),
      })
      navigate(`/products/${p.id}`, { replace: true })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <form onSubmit={onSubmit} className="max-w-4xl space-y-6" noValidate>
      <h1 className="text-2xl font-semibold">New product</h1>
      <FormError message={error} />
      <fieldset className="grid gap-4 rounded-lg border bg-background p-4 sm:grid-cols-2">
        <legend className="px-1 text-sm font-medium">Product</legend>
        <TextField id="p-name" label="Name" placeholder="Paracetamol 500mg Tablets" autoFocus error={errors.name?.message} {...form.register('name')} />
        <TextField id="p-brand" label="Brand (optional)" error={errors.brand?.message} {...form.register('brand')} />
        <Field id="p-category" label="Category">
          <NativeSelect id="p-category" {...form.register('categoryId')}>
            <option value="">None</option>
            {categories.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </NativeSelect>
        </Field>
        <Field id="p-supplier" label="Preferred supplier" hint="Used for automatic reorders later">
          <NativeSelect id="p-supplier" {...form.register('supplierId')}>
            <option value="">None</option>
            {suppliers.data?.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </NativeSelect>
        </Field>
        <TextField id="p-hsn" label="HSN code (optional)" error={errors.hsnCode?.message} {...form.register('hsnCode')} />
        <Field id="p-gst" label="GST rate">
          <NativeSelect id="p-gst" {...form.register('gstRate')}>
            {GST_RATES.map((r) => <option key={r} value={r}>{r}%</option>)}
          </NativeSelect>
        </Field>
        <label className="flex items-center gap-2 text-sm sm:col-span-2">
          <Checkbox checked={tracksExpiry} onCheckedChange={(on) => form.setValue('tracksExpiry', on)} />
          Track batches and expiry dates (medicines, food)
        </label>
      </fieldset>

      <fieldset className="space-y-4">
        <legend className="text-sm font-medium">Pack sizes</legend>
        {errors.variants?.root?.message && <p className="text-sm text-destructive">{errors.variants.root.message}</p>}
        {variants.fields.map((field, i) => (
          <div key={field.id} className="relative rounded-lg border bg-background p-4">
            {variants.fields.length > 1 && (
              <Button type="button" variant="ghost" size="icon-sm" className="absolute top-2 right-2" aria-label={`Remove pack ${i + 1}`}
                onClick={() => variants.remove(i)}>
                <Trash2 className="size-4" aria-hidden />
              </Button>
            )}
            <VariantFields prefix={`variants.${i}.`} idPrefix={`v${i}`} register={form.register} errors={errors.variants?.[i]} />
          </div>
        ))}
        <Button type="button" variant="outline" onClick={() => variants.append(emptyVariant)}>
          <Plus className="size-4" aria-hidden /> Add pack size
        </Button>
      </fieldset>

      <div className="flex gap-2">
        <Button type="submit" disabled={isSubmitting}>{isSubmitting ? 'Saving…' : 'Create product'}</Button>
        <Button type="button" variant="outline" onClick={() => navigate(-1)}>Cancel</Button>
      </div>
    </form>
  )
}
