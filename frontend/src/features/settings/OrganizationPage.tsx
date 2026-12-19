import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Button } from '@/components/ui/button'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import { useOrg, useUpdateOrg } from './api'

const TIMEZONES = Intl.supportedValuesOf('timeZone')

const schema = z.object({
  name: z.string().trim().min(2, 'At least 2 characters').max(120),
  gstin: z.union([z.literal(''), z.string().regex(/^[0-9A-Z]{15}$/, 'GSTIN is 15 capital letters/digits')]),
  timezone: z.string().min(1),
})
type Values = z.infer<typeof schema>

export function OrganizationPage() {
  useDocumentTitle('Organization')
  const org = useOrg()
  const save = useUpdateOrg()
  const [error, setError] = useState<string | null>(null)
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { name: '', gstin: '', timezone: 'Asia/Kolkata' } })
  const { errors, isSubmitting, isDirty } = form.formState

  useEffect(() => {
    if (org.data) form.reset({ name: org.data.name, gstin: org.data.gstin ?? '', timezone: org.data.timezone })
  }, [org.data, form])

  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      await save.mutateAsync({ name: v.name, timezone: v.timezone, ...(v.gstin ? { gstin: v.gstin } : {}) })
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <form onSubmit={onSubmit} className="grid max-w-md gap-4" noValidate>
      <FormError message={error} />
      <TextField id="org-name" label="Business name" error={errors.name?.message} {...form.register('name')} />
      <TextField id="org-gstin" label="GSTIN" hint="Printed on invoices" error={errors.gstin?.message} {...form.register('gstin')} />
      <Field id="org-tz" label="Timezone" hint="Used for daily reports and nightly jobs">
        <NativeSelect id="org-tz" {...form.register('timezone')}>
          {TIMEZONES.map((tz) => <option key={tz} value={tz}>{tz}</option>)}
        </NativeSelect>
      </Field>
      <div><Button type="submit" disabled={isSubmitting || !isDirty}>Save</Button></div>
    </form>
  )
}
