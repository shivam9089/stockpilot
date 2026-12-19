import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { authApi } from './api'
import { AuthCard } from './AuthCard'
import { email } from './schemas'
import { useSession } from './session'

const schema = z.object({ email, password: z.string().min(1, 'Password is required') })
type Values = z.infer<typeof schema>

export function LoginPage() {
  useDocumentTitle('Sign in')
  const navigate = useNavigate()
  const location = useLocation()
  const signIn = useSession((s) => s.signIn)
  const [error, setError] = useState<string | null>(null)
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { email: '', password: '' } })
  const { errors, isSubmitting } = form.formState

  const onSubmit = form.handleSubmit(async (values) => {
    setError(null)
    try {
      signIn(await authApi.login(values))
      const from = (location.state as { from?: string } | null)?.from
      navigate(from ?? '/', { replace: true })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <AuthCard
      title="Sign in"
      description="Welcome back"
      footer={
        <>
          New to StockPilot? <Link to="/register" className="font-medium text-foreground underline">Create an account</Link>
        </>
      }
    >
      <form onSubmit={onSubmit} className="grid gap-4" noValidate>
        <FormError message={error} />
        <TextField id="email" label="Email" type="email" autoComplete="email" autoFocus error={errors.email?.message} {...form.register('email')} />
        <TextField id="password" label="Password" type="password" autoComplete="current-password" error={errors.password?.message} {...form.register('password')} />
        <div className="text-right text-sm">
          <Link to="/forgot-password" className="text-muted-foreground underline">Forgot password?</Link>
        </div>
        <Button type="submit" disabled={isSubmitting}>{isSubmitting ? 'Signing in…' : 'Sign in'}</Button>
      </form>
    </AuthCard>
  )
}
