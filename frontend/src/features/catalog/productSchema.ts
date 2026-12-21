import { z } from 'zod'

const money = z.coerce.number<number>({ error: 'Enter an amount' }).min(0, "Can't be negative")
const optionalInt = z.union([z.literal(''), z.coerce.number<number>().int().min(0)])

export const variantSchema = z
  .object({
    sku: z.string().regex(/^[A-Za-z0-9._-]{2,40}$/, '2-40 letters, digits, . _ -'),
    barcode: z.union([z.literal(''), z.string().regex(/^[0-9A-Za-z-]{4,32}$/, '4-32 letters/digits')]),
    name: z.string().trim().min(1, 'Pack name is required').max(120),
    mrp: money,
    sellPrice: money,
    costPrice: money,
    reorderLevel: optionalInt,
    reorderQty: optionalInt,
  })
  .refine((v) => v.sellPrice <= v.mrp, { path: ['sellPrice'], message: "Can't be above MRP" })

export type VariantValues = z.infer<typeof variantSchema>

export const emptyVariant: VariantValues = {
  sku: '', barcode: '', name: '', mrp: 0, sellPrice: 0, costPrice: 0, reorderLevel: '', reorderQty: '',
}

/** Form values → API body: empty optional fields are left out instead of sent as "". */
export function variantBody(v: VariantValues) {
  return {
    sku: v.sku,
    name: v.name,
    mrp: v.mrp,
    sellPrice: v.sellPrice,
    costPrice: v.costPrice,
    ...(v.barcode ? { barcode: v.barcode } : {}),
    ...(v.reorderLevel !== '' ? { reorderLevel: v.reorderLevel } : {}),
    ...(v.reorderQty !== '' ? { reorderQty: v.reorderQty } : {}),
  }
}

export const GST_RATES = [0, 5, 12, 18, 28, 40]
