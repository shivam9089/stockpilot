import type { FieldErrors, UseFormRegister } from 'react-hook-form'
import { TextField } from '@/components/forms'
import type { VariantValues } from './productSchema'

/** The inputs for one variant; used in the new-product form (as variants.N.*) and the edit dialog. */
export function VariantFields({ prefix, register, errors, idPrefix }: {
  prefix: string
  register: UseFormRegister<any>
  errors?: FieldErrors<VariantValues>
  idPrefix: string
}) {
  const f = (name: keyof VariantValues) => `${prefix}${name}`
  return (
    <div className="grid gap-3 sm:grid-cols-4">
      <TextField id={`${idPrefix}-name`} label="Pack" placeholder="Strip of 10" error={errors?.name?.message} {...register(f('name'))} />
      <TextField id={`${idPrefix}-sku`} label="SKU" className="font-mono" error={errors?.sku?.message} {...register(f('sku'))} />
      <TextField id={`${idPrefix}-barcode`} label="Barcode (optional)" className="font-mono" error={errors?.barcode?.message} {...register(f('barcode'))} />
      <TextField id={`${idPrefix}-mrp`} label="MRP ₹" type="number" step="0.01" min="0" error={errors?.mrp?.message} {...register(f('mrp'))} />
      <TextField id={`${idPrefix}-sell`} label="Selling price ₹" type="number" step="0.01" min="0" error={errors?.sellPrice?.message} {...register(f('sellPrice'))} />
      <TextField id={`${idPrefix}-cost`} label="Cost price ₹" type="number" step="0.01" min="0" error={errors?.costPrice?.message} {...register(f('costPrice'))} />
      <TextField id={`${idPrefix}-reorder`} label="Reorder at" type="number" min="0" hint="Low-stock level" error={errors?.reorderLevel?.message} {...register(f('reorderLevel'))} />
      <TextField id={`${idPrefix}-reorder-qty`} label="Reorder qty" type="number" min="0" error={errors?.reorderQty?.message} {...register(f('reorderQty'))} />
    </div>
  )
}
