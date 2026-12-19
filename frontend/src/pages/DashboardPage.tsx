import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { useSession } from '@/features/auth/session'
import { useCurrentStore } from '@/hooks/useCurrentStore'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'

export function DashboardPage() {
  useDocumentTitle('Dashboard')
  const user = useSession((s) => s.user)!
  const { store } = useCurrentStore()

  return (
    <section className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Hi {user.name.split(' ')[0]}</h1>
        <p className="mt-1 text-muted-foreground">
          {store ? <>Working in <strong className="text-foreground">{store.name}</strong> ({store.code}).</> : 'You are not assigned to any store yet. Ask an owner to add you.'}
        </p>
      </div>
      <div className="grid gap-4 sm:grid-cols-3">
        {['Products', 'Stock value', 'Sales today'].map((label) => (
          <Card key={label}>
            <CardHeader>
              <CardTitle className="text-sm font-medium text-muted-foreground">{label}</CardTitle>
            </CardHeader>
            <CardContent className="text-2xl font-semibold">—</CardContent>
          </Card>
        ))}
      </div>
      <p className="text-sm text-muted-foreground">Catalog and inventory arrive next (Week 3).</p>
    </section>
  )
}
