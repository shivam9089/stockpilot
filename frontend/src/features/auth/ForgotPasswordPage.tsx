import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { authApi } from './api'
import { AuthCard } from './AuthCard'
import { email } from './schemas'

const schema = z.object({ email })

export function ForgotPasswordPage() {
  useDocumentTitle('Forgot password')
  const [sent, setSent] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const form = useForm<{ email: string }>({ resolver: zodResolver(schema), defaultValues: { email: '' } })

  const onSubmit = form.handleSubmit(async ({ email }) => {
    setError(null)
    try {
      await authApi.forgotPassword(email)
      setSent(true)
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <AuthCard
      title="Reset your password"
      description={sent ? undefined : "We'll email you a link to set a new password."}
      footer={<Link to="/login" className="underline">Back to sign in</Link>}
    >
      {sent ? (
        <p role="status">If an account exists for that email, a reset link is on its way. It works for one hour.</p>
      ) : (
        <form onSubmit={onSubmit} className="grid gap-4" noValidate>
          <FormError message={error} />
          <TextField id="email" label="Email" type="email" autoComplete="email" autoFocus error={form.formState.errors.email?.message} {...form.register('email')} />
          <Button type="submit" disabled={form.formState.isSubmitting}>Send reset link</Button>
        </form>
      )}
    </AuthCard>
  )
}
