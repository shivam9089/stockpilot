import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { useSession } from '@/features/auth/session'
import type { AuthResponse } from './types'

/** Shape of every error body from the API (RFC 9457 Problem Details + code/requestId). */
export interface ApiProblem {
  status: number
  title?: string
  detail?: string
  code: string
  requestId?: string
  fields?: Record<string, string>
}

export const api = axios.create({
  baseURL: import.meta.env.VITE_API_URL ?? '/api/v1',
  timeout: 15_000,
  withCredentials: true, // the refresh cookie (needed when the API is on another origin)
})

export function toProblem(err: unknown): ApiProblem {
  if (err instanceof AxiosError && err.response?.data && typeof err.response.data === 'object') {
    return err.response.data as ApiProblem
  }
  return { status: 0, code: 'NETWORK_ERROR', detail: 'Cannot reach the server' }
}

// Auth endpoints don't take the access token (except /auth/me), and never trigger a refresh.
const isAuthCall = (url = '') => url.startsWith('/auth/') && url !== '/auth/me'

api.interceptors.request.use((config) => {
  const token = useSession.getState().accessToken
  if (token && !isAuthCall(config.url)) config.headers.Authorization = `Bearer ${token}`
  return config
})

let refreshing: Promise<boolean> | null = null

/**
 * Exchanges the httpOnly refresh cookie for a new access token. Concurrent callers share one
 * request (single flight). REFRESH_RACE = another tab just rotated the cookie: retry once.
 */
export function refreshSession(): Promise<boolean> {
  refreshing ??= (async () => {
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const { data } = await api.post<AuthResponse>('/auth/refresh')
        useSession.getState().signIn(data)
        return true
      } catch (err) {
        if (toProblem(err).code === 'REFRESH_RACE' && attempt === 0) {
          await new Promise((r) => setTimeout(r, 300))
          continue
        }
        useSession.getState().signOut()
        return false
      }
    }
    return false
  })().finally(() => {
    refreshing = null
  })
  return refreshing
}

type RetriableConfig = InternalAxiosRequestConfig & { _retried?: boolean }

api.interceptors.response.use(undefined, async (error: AxiosError) => {
  const config = error.config as RetriableConfig | undefined
  if (error.response?.status === 401 && config && !config._retried && !isAuthCall(config.url)) {
    config._retried = true
    if (await refreshSession()) return api(config)
  }
  return Promise.reject(error)
})
