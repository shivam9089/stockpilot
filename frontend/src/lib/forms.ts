import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { toProblem } from './api'

/** Puts server-side validation errors on the matching form fields; returns the general message. */
export function applyServerErrors<T extends FieldValues>(err: unknown, setError: UseFormSetError<T>): string {
  const problem = toProblem(err)
  for (const [field, message] of Object.entries(problem.fields ?? {})) {
    setError(field as Path<T>, { message })
  }
  return problem.detail ?? 'Something went wrong'
}

/** Reads `#token=...` from the URL. Tokens live in the fragment so they never reach server logs. */
export function tokenFromHash(hash: string): string {
  return new URLSearchParams(hash.replace(/^#/, '')).get('token') ?? ''
}
