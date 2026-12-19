import axios, { AxiosError } from 'axios'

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
})

export function toProblem(err: unknown): ApiProblem {
  if (err instanceof AxiosError && err.response?.data && typeof err.response.data === 'object') {
    return err.response.data as ApiProblem
  }
  return { status: 0, code: 'NETWORK_ERROR', detail: 'Cannot reach the server' }
}
