import { z } from 'zod'

// Mirrors the backend's bean validation (bcrypt caps passwords at 72 bytes).
export const password = z.string().min(8, 'At least 8 characters').max(72, 'At most 72 characters')
export const email = z.email('Enter a valid email')
export const required = (label: string) => z.string().trim().min(1, `${label} is required`).max(120)
