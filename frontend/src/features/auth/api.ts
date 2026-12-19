import { api } from '@/lib/api'
import type { AuthResponse, InvitePreview, Me } from '@/lib/types'

export const authApi = {
  login: (body: { email: string; password: string }) => api.post<AuthResponse>('/auth/login', body).then((r) => r.data),
  register: (body: { organizationName: string; storeName: string; name: string; email: string; password: string }) =>
    api.post<AuthResponse>('/auth/register', body).then((r) => r.data),
  logout: () => api.post('/auth/logout'),
  me: () => api.get<Me>('/auth/me').then((r) => r.data),
  forgotPassword: (email: string) => api.post('/auth/forgot-password', { email }),
  resetPassword: (token: string, password: string) => api.post('/auth/reset-password', { token, password }),
  previewInvite: (token: string) => api.post<InvitePreview>('/auth/invites/preview', { token }).then((r) => r.data),
  acceptInvite: (body: { token: string; name: string; password: string }) =>
    api.post<AuthResponse>('/auth/invites/accept', body).then((r) => r.data),
}
