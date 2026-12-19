import type { components } from './api-types'

type S = components['schemas']

export type Role = S['MeResponse']['role']
export type Me = S['MeResponse']
export type MeStore = S['MeStore']
export type AuthResponse = S['AuthResponse']
export type Store = S['StoreResponse']
export type StoreType = Store['type']
export type User = S['UserResponse']
export type Invite = S['InviteResponse']
export type InvitePreview = S['InvitePreview']
export type Org = S['OrgResponse']
