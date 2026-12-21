import { zodResolver } from '@hookform/resolvers/zod'
import { UserPlus } from 'lucide-react'
import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { z } from 'zod'
import { Field, FormError, NativeSelect, TextField } from '@/components/forms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useSession } from '@/features/auth/session'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'
import { applyServerErrors } from '@/lib/forms'
import type { Role, User } from '@/lib/types'
import { useCreateInvite, useInvites, useRevokeInvite, useStores, useUpdateUser, useUsers } from './api'
import { StorePicker } from './StorePicker'

const ROLE_LABEL: Record<Role, string> = { OWNER: 'Owner', MANAGER: 'Manager', CASHIER: 'Cashier' }

export function TeamPage() {
  useDocumentTitle('Team')
  const me = useSession((s) => s.user)!
  const users = useUsers()
  const invites = useInvites()
  const update = useUpdateUser()
  const revoke = useRevokeInvite()
  const [inviteOpen, setInviteOpen] = useState(false)
  const [editing, setEditing] = useState<User | null>(null)

  return (
    <div className="space-y-8">
      <div className="space-y-3">
        <div className="flex items-center justify-between">
          <h2 className="text-lg font-medium">People</h2>
          <Button onClick={() => setInviteOpen(true)}><UserPlus className="size-4" aria-hidden /> Invite</Button>
        </div>
        <div className="rounded-lg border bg-background">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Name</TableHead>
                <TableHead>Role</TableHead>
                <TableHead>Stores</TableHead>
                <TableHead>Status</TableHead>
                <TableHead className="text-right"><span className="sr-only">Actions</span></TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {users.isPending && <TableRow><TableCell colSpan={5}>Loading…</TableCell></TableRow>}
              {users.data?.map((u) => {
                const self = u.id === me.id
                return (
                  <TableRow key={u.id}>
                    <TableCell>
                      <div className="font-medium">{u.name}{self && <span className="text-muted-foreground"> (you)</span>}</div>
                      <div className="text-xs text-muted-foreground">{u.email}</div>
                    </TableCell>
                    <TableCell>
                      <NativeSelect aria-label={`Role for ${u.name}`} value={u.role} disabled={self || update.isPending}
                        onChange={(e) => update.mutate({ id: u.id, role: e.target.value as Role })}>
                        {Object.entries(ROLE_LABEL).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
                      </NativeSelect>
                    </TableCell>
                    <TableCell className="max-w-56 text-sm">
                      {u.role === 'OWNER' ? <span className="text-muted-foreground">All stores</span>
                        : u.stores.length ? u.stores.map((s) => s.name).join(', ')
                        : <span className="text-destructive">None</span>}
                    </TableCell>
                    <TableCell>{u.active ? <Badge variant="secondary">Active</Badge> : <Badge variant="outline">Deactivated</Badge>}</TableCell>
                    <TableCell className="space-x-1 text-right whitespace-nowrap">
                      {u.role !== 'OWNER' && <Button variant="ghost" size="sm" onClick={() => setEditing(u)}>Stores</Button>}
                      {!self && (
                        <Button variant="ghost" size="sm" disabled={update.isPending}
                          onClick={() => update.mutate({ id: u.id, active: !u.active })}>
                          {u.active ? 'Deactivate' : 'Reactivate'}
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </div>
      </div>

      <div className="space-y-3">
        <h2 className="text-lg font-medium">Pending invites</h2>
        {invites.data?.length === 0 && <p className="text-sm text-muted-foreground">No pending invites.</p>}
        {!!invites.data?.length && (
          <div className="rounded-lg border bg-background">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Email</TableHead>
                  <TableHead>Role</TableHead>
                  <TableHead>Stores</TableHead>
                  <TableHead>Expires</TableHead>
                  <TableHead className="text-right"><span className="sr-only">Actions</span></TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {invites.data.map((i) => (
                  <TableRow key={i.id}>
                    <TableCell>{i.email}</TableCell>
                    <TableCell>{ROLE_LABEL[i.role]}</TableCell>
                    <TableCell className="text-sm">{i.stores.map((s) => s.name).join(', ')}</TableCell>
                    <TableCell className="text-sm text-muted-foreground">{new Date(i.expiresAt).toLocaleDateString()}</TableCell>
                    <TableCell className="text-right">
                      <Button variant="ghost" size="sm" disabled={revoke.isPending} onClick={() => revoke.mutate(i.id)}>Revoke</Button>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </div>

      <InviteDialog open={inviteOpen} onOpenChange={setInviteOpen} />
      {editing && <EditStoresDialog user={editing} onClose={() => setEditing(null)} />}
    </div>
  )
}

const inviteSchema = z.object({
  email: z.email('Enter a valid email'),
  role: z.enum(['MANAGER', 'CASHIER']),
  storeIds: z.array(z.number()).min(1, 'Pick at least one store'),
})
type InviteValues = z.infer<typeof inviteSchema>

function InviteDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (o: boolean) => void }) {
  const stores = useStores()
  const create = useCreateInvite()
  const [error, setError] = useState<string | null>(null)
  const form = useForm<InviteValues>({
    resolver: zodResolver(inviteSchema),
    defaultValues: { email: '', role: 'CASHIER', storeIds: [] },
  })
  const { errors, isSubmitting } = form.formState

  const close = (o: boolean) => {
    if (!o) { form.reset(); setError(null) }
    onOpenChange(o)
  }
  const onSubmit = form.handleSubmit(async (v) => {
    setError(null)
    try {
      await create.mutateAsync(v)
      close(false)
    } catch (err) {
      setError(applyServerErrors(err, form.setError))
    }
  })

  return (
    <Dialog open={open} onOpenChange={close}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Invite a team member</DialogTitle>
          <DialogDescription>They'll get an email link to set their password. It works for 7 days.</DialogDescription>
        </DialogHeader>
        <form onSubmit={onSubmit} className="grid gap-3" noValidate>
          <FormError message={error} />
          <TextField id="invite-email" label="Email" type="email" error={errors.email?.message} {...form.register('email')} />
          <Field id="invite-role" label="Role" hint="Managers run catalog, purchasing and reports. Cashiers sell.">
            <NativeSelect id="invite-role" {...form.register('role')}>
              <option value="CASHIER">Cashier</option>
              <option value="MANAGER">Manager</option>
            </NativeSelect>
          </Field>
          <Field id="invite-stores" label="Stores" error={errors.storeIds?.message}>
            <Controller control={form.control} name="storeIds" render={({ field }) => (
              <StorePicker idPrefix="invite-store" stores={stores.data ?? []} value={field.value} onChange={field.onChange} />
            )} />
          </Field>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => close(false)}>Cancel</Button>
            <Button type="submit" disabled={isSubmitting}>Send invite</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}

function EditStoresDialog({ user, onClose }: { user: User; onClose: () => void }) {
  const stores = useStores()
  const update = useUpdateUser()
  const [ids, setIds] = useState(user.stores.map((s) => s.id))

  const save = async () => {
    await update.mutateAsync({ id: user.id, storeIds: ids })
    onClose()
  }
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Stores for {user.name}</DialogTitle>
          <DialogDescription>{ROLE_LABEL[user.role]}s can only work in the stores ticked here.</DialogDescription>
        </DialogHeader>
        <StorePicker idPrefix="edit-store" stores={stores.data ?? []} value={ids} onChange={setIds} />
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>Cancel</Button>
          <Button onClick={save} disabled={update.isPending}>Save</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
