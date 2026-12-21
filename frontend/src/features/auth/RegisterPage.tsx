import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate } from 'react-router'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { authApi } from './api'
import { AuthCard } from './AuthCard'
import { email, password, required } from './schemas'
import { useSession } from './session'

const schema = z.object({
  organizationName: required('Business name'),
  storeName: required('Store name'),
  name: required('Your name'),
  email,
  password,
})
type Values = z.infer<typeof schema>

export function RegisterPage() {
  useDocumentTitle('Create account')
  const navigate = useNavigate()
  const signIn = useSession((s) => s.signIn)
  const [error, setError] = useState<string | null>(null)
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { organizationName: '', storeName: '', name: '', email: '', password: '' },
  })
  const { errors, isSubmitting } = form.formState

  const onSubmit = form.handleSubmit(async (values) => {
    setError(null)
    try {
      signIn(await authApi.register(values))
      navigate('/', { replace: true })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <AuthCard
      title="Create your account"
      description="Set up your business and first store. You can add more stores later."
      footer={<>Already have an account? <Link to="/login" className="font-medium text-foreground underline">Sign in</Link></>}
    >
      <form onSubmit={onSubmit} className="grid gap-4" noValidate>
        <FormError message={error} />
        <TextField id="organizationName" label="Business name" placeholder="Sharma Medicals" autoFocus error={errors.organizationName?.message} {...form.register('organizationName')} />
        <TextField id="storeName" label="First store" placeholder="MG Road branch" error={errors.storeName?.message} {...form.register('storeName')} />
        <TextField id="name" label="Your name" autoComplete="name" error={errors.name?.message} {...form.register('name')} />
        <TextField id="email" label="Email" type="email" autoComplete="email" error={errors.email?.message} {...form.register('email')} />
        <TextField id="password" label="Password" type="password" autoComplete="new-password" hint="At least 8 characters" error={errors.password?.message} {...form.register('password')} />
        <Button type="submit" disabled={isSubmitting}>{isSubmitting ? 'Creating…' : 'Create account'}</Button>
      </form>
    </AuthCard>
  )
}
