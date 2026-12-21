// Load test: counter checkouts, the stock list and the dashboard report, at the same time.
// Local only: setup() adds stock to the demo store so checkouts don't run dry.
//
//   docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < docs/perf/k6-load.js
//
// Env: BASE_URL, EMAIL / PASSWORD (demo owner), STORE (store code, default MAIN),
//      CHECKOUT_RPS (peak, default 150), DURATION_S (hold time at peak, default 60).
import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'

const BASE = (__ENV.BASE_URL || 'http://localhost:8080') + '/api/v1'
const PEAK = Number(__ENV.CHECKOUT_RPS || 150)
const HOLD = Number(__ENV.DURATION_S || 60)
const outOfStock = new Counter('out_of_stock')

export const options = {
  setupTimeout: '120s',
  scenarios: {
    checkout: {
      executor: 'ramping-arrival-rate', exec: 'checkout', startRate: 10, timeUnit: '1s',
      preAllocatedVUs: 50, maxVUs: 300,
      stages: [{ target: PEAK, duration: '30s' }, { target: PEAK, duration: `${HOLD}s` }],
    },
    stock_list: {
      executor: 'constant-arrival-rate', exec: 'stockList', rate: 30, timeUnit: '1s',
      duration: `${30 + HOLD}s`, preAllocatedVUs: 20, maxVUs: 100,
    },
    dashboard: {
      executor: 'constant-arrival-rate', exec: 'dashboard', rate: 10, timeUnit: '1s',
      duration: `${30 + HOLD}s`, preAllocatedVUs: 10, maxVUs: 50,
    },
  },
  thresholds: {
    'http_req_failed{scenario:checkout}': ['rate<0.01'],
    'http_req_duration{scenario:checkout}': ['p(95)<300'],
    'http_req_duration{scenario:stock_list}': ['p(95)<200'],
    'http_req_duration{scenario:dashboard}': ['p(95)<100'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

const json = { 'Content-Type': 'application/json' }

export function setup() {
  const login = http.post(`${BASE}/auth/login`, JSON.stringify({
    email: __ENV.EMAIL || 'owner@stockpilot.demo', password: __ENV.PASSWORD || 'Demo@12345',
  }), { headers: json })
  check(login, { 'logged in': (r) => r.status === 200 }) || fail(`login failed: ${login.status} ${login.body}`)
  const body = login.json()
  const code = __ENV.STORE || 'MAIN'
  const store = body.user.stores.find((s) => s.code === code)
  if (!store) fail(`no store ${code}`)
  const auth = { ...json, Authorization: `Bearer ${body.accessToken}` }

  // 200 items with plenty in stock (top them up by 3000 each: one adjustment, one batch per item).
  const items = []
  for (let page = 0; items.length < 200 && page < 20; page++) {
    const r = http.get(`${BASE}/stores/${store.id}/stock?size=100&page=${page}&sort=name`, { headers: auth })
    for (const row of r.json().items) if (row.stocked && Number(row.sellPrice) > 0) items.push(row)
  }
  const expiry = new Date(Date.now() + 400 * 86400e3).toISOString().slice(0, 10)
  const lines = items.slice(0, 200).map((it) => ({
    variantId: it.variantId, qtyDelta: 3000,
    batchNo: it.tracksExpiry ? `K6-${Date.now() % 1e7}` : null, expiryDate: it.tracksExpiry ? expiry : null,
  }))
  const adj = http.post(`${BASE}/stores/${store.id}/adjustments`, JSON.stringify({
    reason: 'OPENING_STOCK', note: 'k6 load test stock', lines,
  }), { headers: auth })
  check(adj, { 'stock added': (r) => r.status === 201 }) || fail(`adjustment failed: ${adj.status} ${adj.body}`)
  return { token: body.accessToken, storeId: store.id, items: items.slice(0, 200).map((i) => [i.variantId, Number(i.sellPrice)]) }
}

function headers(data, extra = {}) {
  return { headers: { ...json, Authorization: `Bearer ${data.token}`, ...extra } }
}

// The access token lives 15 minutes; the default run is about 2.
export function checkout(data) {
  const n = 1 + Math.floor(Math.random() * 3)
  const picked = new Map()
  while (picked.size < n) {
    // Skewed: low indexes are picked more often, like best sellers.
    const [id, price] = data.items[Math.floor(Math.pow(Math.random(), 2) * data.items.length)]
    picked.set(id, price)
  }
  let total = 0
  const lines = [...picked].map(([variantId, price]) => {
    const qty = Math.random() < 0.8 ? 1 : 2
    total += price * qty
    return { variantId, qty }
  })
  const r = http.post(`${BASE}/stores/${data.storeId}/checkout`, JSON.stringify({
    lines, payments: [{ method: 'CASH', amount: Math.ceil(total / 10) * 10 }],
  }), headers(data, { 'Idempotency-Key': `k6-${__VU}-${__ITER}-${Date.now()}` }))
  if (r.status === 409) outOfStock.add(1)
  check(r, { 'sold': (res) => res.status === 201 })
}

const TERMS = ['', 'tab', 'syrup', 'gel', 'cream', 'vitamin', 'pack']
const SORTS = ['name', 'onHand', '-onHand']

export function stockList(data) {
  const q = TERMS[Math.floor(Math.random() * TERMS.length)]
  const sort = SORTS[Math.floor(Math.random() * SORTS.length)]
  const page = Math.floor(Math.random() * 5)
  const r = http.get(`${BASE}/stores/${data.storeId}/stock?q=${q}&sort=${sort}&page=${page}&size=25`, headers(data))
  check(r, { 'stock 200': (res) => res.status === 200 })
}

export function dashboard(data) {
  const r = http.get(`${BASE}/stores/${data.storeId}/reports/dashboard?days=30`, headers(data))
  check(r, { 'dashboard 200': (res) => res.status === 200 })
}

function fail(msg) {
  throw new Error(msg)
}
