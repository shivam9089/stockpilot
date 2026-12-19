import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { authApi } from '@/features/auth/api'
import { useSession } from '@/features/auth/session'
import { api, toProblem } from '@/lib/api'
import type { Invite, Org, Role, Store, StoreType, User } from '@/lib/types'

export const keys = {
  stores: ['stores'] as const,
  users: ['users'] as const,
  invites: ['invites'] as const,
  org: ['org'] as const,
}

export interface StoreInput { code: string; name: string; type: StoreType; address?: string; gstin?: string }
export interface StorePatch { name?: string; type?: StoreType; address?: string; gstin?: string; active?: boolean }
export interface UserPatch { role?: Role; storeIds?: number[]; active?: boolean }
export interface InviteInput { email: string; role: Role; storeIds: number[] }
export interface OrgPatch { name?: string; gstin?: string; timezone?: string }

const onError = (err: unknown) => toast.error(toProblem(err).detail ?? 'Something went wrong')

/** Store/org changes alter the header's store list and org name, which come from /auth/me. */
async function refreshMe() {
  useSession.getState().setUser(await authApi.me())
}

export function useStores() {
  return useQuery({ queryKey: keys.stores, queryFn: () => api.get<Store[]>('/stores').then((r) => r.data) })
}

export function useCreateStore() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: StoreInput) => api.post<Store>('/stores', body).then((r) => r.data),
    onSuccess: async (store) => {
      toast.success(`Store ${store.name} created`)
      await Promise.all([qc.invalidateQueries({ queryKey: keys.stores }), refreshMe()])
    },
  })
}

export function useUpdateStore() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, ...body }: StorePatch & { id: number }) => api.patch<Store>(`/stores/${id}`, body).then((r) => r.data),
    onSuccess: async () => {
      await Promise.all([qc.invalidateQueries({ queryKey: keys.stores }), refreshMe()])
    },
    onError,
  })
}

export function useUsers() {
  return useQuery({ queryKey: keys.users, queryFn: () => api.get<User[]>('/users').then((r) => r.data) })
}

export function useUpdateUser() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, ...body }: UserPatch & { id: number }) => api.patch<User>(`/users/${id}`, body).then((r) => r.data),
    onSuccess: (user) => {
      qc.setQueryData<User[]>(keys.users, (list) => list?.map((u) => (u.id === user.id ? user : u)))
      toast.success(`${user.name} updated`)
    },
    onError,
  })
}

export function useInvites() {
  return useQuery({ queryKey: keys.invites, queryFn: () => api.get<Invite[]>('/invites').then((r) => r.data) })
}

export function useCreateInvite() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: InviteInput) => api.post<Invite>('/invites', body).then((r) => r.data),
    onSuccess: (invite) => {
      toast.success(`Invite sent to ${invite.email}`)
      return qc.invalidateQueries({ queryKey: keys.invites })
    },
  })
}

export function useRevokeInvite() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) => api.delete(`/invites/${id}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.invites }),
    onError,
  })
}

export function useOrg() {
  return useQuery({ queryKey: keys.org, queryFn: () => api.get<Org>('/org').then((r) => r.data) })
}

export function useUpdateOrg() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: OrgPatch) => api.patch<Org>('/org', body).then((r) => r.data),
    onSuccess: async (org) => {
      qc.setQueryData(keys.org, org)
      toast.success('Organization saved')
      await refreshMe()
    },
  })
}
