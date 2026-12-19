import { useQuery } from '@tanstack/react-query'
import { api, toProblem } from '@/lib/api'

interface Meta {
  name: string
  version: string
  serverTime: string
}

export function HomePage() {
  const meta = useQuery({
    queryKey: ['meta'],
    queryFn: async () => (await api.get<Meta>('/meta')).data,
  })

  return (
    <section className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Welcome to StockPilot</h1>
        <p className="mt-1 text-slate-600">
          Week 1 scaffold. Sign-in, stores and inventory arrive in the next weeks (see PLAN.md).
        </p>
      </div>

      <div className="max-w-md rounded-lg border border-slate-200 bg-white p-4">
        <h2 className="text-sm font-medium text-slate-500">API status</h2>
        {meta.isPending && <p className="mt-2">Checking…</p>}
        {meta.isError && (
          <p className="mt-2 text-red-700" role="alert">
            Down: {toProblem(meta.error).detail}
          </p>
        )}
        {meta.isSuccess && (
          <dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
            <dt className="text-slate-500">Status</dt>
            <dd className="font-medium text-emerald-700">Connected</dd>
            <dt className="text-slate-500">Version</dt>
            <dd>{meta.data.version}</dd>
            <dt className="text-slate-500">Server time</dt>
            <dd>{new Date(meta.data.serverTime).toLocaleString()}</dd>
          </dl>
        )}
      </div>
    </section>
  )
}
