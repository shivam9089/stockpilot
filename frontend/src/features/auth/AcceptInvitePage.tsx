import { zodResolver } from '@hookform/resolvers/zod'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { z } from 'zod'
import { FormError, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { toProblem } from '@/lib/api'
import { applyServerErrors, tokenFromHash } from '@/lib/forms'
import { authApi } from './api'
import { AuthCard } from './AuthCard'
import { password, required } from './schemas'
import { useSession } from './session'

const schema = z.object({ name: required('Your name'), password })
type Values = z.infer<typeof schema>

export function AcceptInvitePage() {
  useDocumentTitle('Accept invite')
  const { hash } = useLocation()
  const token = tokenFromHash(hash)
  const navigate = useNavigate()
  const signIn = useSession((s) => s.signIn)
  const [error, setError] = useState<string | null>(null)
  const preview = useQuery({
    queryKey: ['invite-preview', token],
    queryFn: () => authApi.previewInvite(token),
    enabled: !!token,
    retry: false,
  })
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { name: '', password: '' } })
  const { errors, isSubmitting } = form.formState

  const onSubmit = form.handleSubmit(async (values) => {
    setError(null)
    try {
      signIn(await authApi.acceptInvite({ token, ...values }))
      navigate('/', { replace: true })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  if (!token || preview.isError) {
    return (
      <AuthCard title="Invite not valid" footer={<Link to="/login" className="underline">Go to sign in</Link>}>
        <p>{token ? toProblem(preview.error).detail : 'This invite link is incomplete.'} Ask your manager for a new invite.</p>
      </AuthCard>
    )
  }
  if (!preview.data) return <AuthCard title="Checking your invite…"><p className="text-muted-foreground">One moment.</p></AuthCard>

  const { organizationName, email, role } = preview.data
  return (
    <AuthCard
      title={`Join ${organizationName}`}
      description={<>You were invited as a <strong>{role.toLowerCase()}</strong> with <strong>{email}</strong>.</>}
    >
      <form onSubmit={onSubmit} className="grid gap-4" noValidate>
        <FormError message={error} />
        <TextField id="name" label="Your name" autoComplete="name" autoFocus error={errors.name?.message} {...form.register('name')} />
        <TextField id="password" label="Choose a password" type="password" autoComplete="new-password" hint="At least 8 characters" error={errors.password?.message} {...form.register('password')} />
        <Button type="submit" disabled={isSubmitting}>{isSubmitting ? 'Joining…' : 'Join and sign in'}</Button>
      </form>
    </AuthCard>
  )
}
