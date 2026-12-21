import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { api, toProblem } from '@/lib/api'
import type { Category, HistoryEntry, Page, ProductDetail, ProductListItem, StoreStock, Supplier, Variant } from '@/lib/types'

export const catalogKeys = {
  products: (params: object) => ['products', params] as const,
  product: (id: number) => ['product', id] as const,
  history: (id: number) => ['product', id, 'history'] as const,
  categories: ['categories'] as const,
  suppliers: ['suppliers'] as const,
  variantStock: (id: number) => ['variant-stock', id] as const,
}

export interface ProductQuery { q?: string; categoryId?: string; active?: string; page: number; size?: number; sort?: string }

export interface VariantInput {
  sku: string; barcode?: string; name: string; mrp: number; sellPrice: number; costPrice: number
  reorderLevel?: number; reorderQty?: number
}
export interface ProductInput {
  name: string; brand?: string; categoryId?: number; supplierId?: number; hsnCode?: string; gstRate: number
  unit?: string; tracksExpiry: boolean; variants: VariantInput[]
}
export type ProductPatch = Partial<Omit<ProductInput, 'variants'>> & {
  version: number; active?: boolean; clearCategory?: boolean; clearSupplier?: boolean
}
export type VariantPatch = Partial<VariantInput> & { version: number; active?: boolean }

const clean = (o: object) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v != null))

export function useProducts(query: ProductQuery) {
  return useQuery({
    queryKey: catalogKeys.products(query),
    queryFn: () => api.get<Page<ProductListItem>>('/products', { params: clean(query) }).then((r) => r.data),
    placeholderData: keepPreviousData, // keep the old page on screen while the next one loads
  })
}

export function useProduct(id: number) {
  return useQuery({ queryKey: catalogKeys.product(id), queryFn: () => api.get<ProductDetail>(`/products/${id}`).then((r) => r.data) })
}

export function useProductHistory(id: number, enabled: boolean) {
  return useQuery({
    queryKey: catalogKeys.history(id),
    queryFn: () => api.get<HistoryEntry[]>(`/products/${id}/history`).then((r) => r.data),
    enabled,
  })
}

export function useVariantStock(variantId: number) {
  return useQuery({
    queryKey: catalogKeys.variantStock(variantId),
    queryFn: () => api.get<StoreStock[]>(`/variants/${variantId}/stock`).then((r) => r.data),
  })
}

export function useCategories() {
  return useQuery({ queryKey: catalogKeys.categories, queryFn: () => api.get<Category[]>('/categories').then((r) => r.data), staleTime: 5 * 60_000 })
}

export function useSuppliers(enabled = true) {
  return useQuery({ queryKey: catalogKeys.suppliers, queryFn: () => api.get<Supplier[]>('/suppliers').then((r) => r.data), enabled, staleTime: 5 * 60_000 })
}

function useInvalidateProduct() {
  const qc = useQueryClient()
  return (id?: number) =>
    Promise.all([
      qc.invalidateQueries({ queryKey: ['products'] }),
      id ? qc.invalidateQueries({ queryKey: catalogKeys.product(id) }) : null,
    ])
}

export function useCreateProduct() {
  const invalidate = useInvalidateProduct()
  return useMutation({
    mutationFn: (body: ProductInput) => api.post<ProductDetail>('/products', body).then((r) => r.data),
    onSuccess: (p) => { toast.success(`${p.name} created`); return invalidate() },
  })
}

export function useUpdateProduct(id: number) {
  const qc = useQueryClient()
  const invalidate = useInvalidateProduct()
  return useMutation({
    mutationFn: (body: ProductPatch) => api.patch<ProductDetail>(`/products/${id}`, body).then((r) => r.data),
    onSuccess: (p) => { qc.setQueryData(catalogKeys.product(id), p); toast.success('Saved'); return invalidate() },
    onError: (err) => {
      // Someone else saved first: reload so the form shows their version.
      if (toProblem(err).code === 'CONCURRENT_UPDATE') void qc.invalidateQueries({ queryKey: catalogKeys.product(id) })
    },
  })
}

export function useAddVariant(productId: number) {
  const invalidate = useInvalidateProduct()
  return useMutation({
    mutationFn: (body: VariantInput) => api.post<Variant>(`/products/${productId}/variants`, body).then((r) => r.data),
    onSuccess: () => { toast.success('Variant added'); return invalidate(productId) },
  })
}

export function useUpdateVariant(productId: number) {
  const qc = useQueryClient()
  const invalidate = useInvalidateProduct()
  return useMutation({
    mutationFn: ({ id, ...body }: VariantPatch & { id: number }) => api.patch<Variant>(`/variants/${id}`, body).then((r) => r.data),
    onSuccess: () => { toast.success('Variant saved'); return invalidate(productId) },
    onError: (err) => {
      if (toProblem(err).code === 'CONCURRENT_UPDATE') void qc.invalidateQueries({ queryKey: catalogKeys.product(productId) })
    },
  })
}

export function useCreateCategory() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: { name: string; parentId?: number }) => api.post<Category>('/categories', body).then((r) => r.data),
    onSuccess: (c) => { toast.success(`Category ${c.name} added`); return qc.invalidateQueries({ queryKey: catalogKeys.categories }) },
  })
}

export interface SupplierInput { name: string; gstin?: string; phone?: string; email?: string; address?: string; leadTimeDays?: number }

export function useSaveSupplier() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, ...body }: SupplierInput & { id?: number; active?: boolean }) =>
      (id ? api.patch<Supplier>(`/suppliers/${id}`, clean(body)) : api.post<Supplier>('/suppliers', clean(body))).then((r) => r.data),
    onSuccess: (s) => { toast.success(`${s.name} saved`); return qc.invalidateQueries({ queryKey: catalogKeys.suppliers }) },
  })
}
