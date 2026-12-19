import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { toast } from 'sonner'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors, tokenFromHash } from '@/lib/forms'
import { authApi } from './api'
import { AuthCard } from './AuthCard'
import { password } from './schemas'

const schema = z
  .object({ password, confirm: z.string() })
  .refine((v) => v.password === v.confirm, { path: ['confirm'], message: "Passwords don't match" })
type Values = z.infer<typeof schema>

export function ResetPasswordPage() {
  useDocumentTitle('Set a new password')
  const { hash } = useLocation()
  const navigate = useNavigate()
  const token = tokenFromHash(hash)
  const [error, setError] = useState<string | null>(token ? null : 'This reset link is incomplete.')
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { password: '', confirm: '' } })
  const { errors, isSubmitting } = form.formState

  const onSubmit = form.handleSubmit(async (values) => {
    setError(null)
    try {
      await authApi.resetPassword(token, values.password)
      toast.success('Password changed. Sign in with your new password.')
      navigate('/login', { replace: true })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <AuthCard title="Set a new password" footer={<Link to="/forgot-password" className="underline">Need a new link?</Link>}>
      <form onSubmit={onSubmit} className="grid gap-4" noValidate>
        <FormError message={error} />
        <TextField id="password" label="New password" type="password" autoComplete="new-password" autoFocus error={errors.password?.message} {...form.register('password')} />
        <TextField id="confirm" label="Confirm password" type="password" autoComplete="new-password" error={errors.confirm?.message} {...form.register('confirm')} />
        <Button type="submit" disabled={isSubmitting || !token}>Change password</Button>
      </form>
    </AuthCard>
  )
}
