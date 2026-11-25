// Public browsing: what most visitors do (home page search, filters, item detail, categories).
// Run with the rate limiter OFF (RATE_LIMIT_ENABLED=false), otherwise one test machine = one IP
// and the 300 requests/minute API limit answers 429 long before the server is busy. See README.md.
import http from 'k6/http'
import { check, group, sleep } from 'k6'
import { Rate } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080'
const failed = new Rate('failed_requests')

export const options = {
  scenarios: {
    browsing: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '30s', target: 20 }, // warm up
        { duration: '1m', target: 50 }, // a busy evening: ~50 students browsing at once
        { duration: '1m', target: 100 }, // peak (e.g. start of semester)
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<500', 'p(99)<1000'],
    'http_req_duration{name:search}': ['p(95)<500'],
    'http_req_duration{name:detail}': ['p(95)<300'],
    failed_requests: ['rate<0.01'],
  },
}

const KEYWORDS = ['', 'giáo trình', 'laptop', 'xe đạp', 'quạt', 'áo', 'sách', 'tai nghe']
const SORTS = ['NEWEST', 'PRICE_ASC', 'PRICE_DESC']

export function setup() {
  const categories = http.get(`${BASE_URL}/api/categories`).json()
  const items = http.get(`${BASE_URL}/api/items?size=50`).json('content') || []
  if (items.length === 0) {
    throw new Error('No listings found: seed some items first (see README.md)')
  }
  return { categoryIds: categories.map((c) => c.id), itemIds: items.map((i) => i.id) }
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)]
}

export default function (data) {
  group('home page', () => {
    const keyword = encodeURIComponent(pick(KEYWORDS))
    const res = http.get(`${BASE_URL}/api/items?keyword=${keyword}&sort=${pick(SORTS)}&size=20`, { tags: { name: 'search' } })
    failed.add(!check(res, { 'search 200': (r) => r.status === 200 }))
  })
  sleep(Math.random() * 2 + 1)

  group('filter by category', () => {
    const res = http.get(`${BASE_URL}/api/items?categoryId=${pick(data.categoryIds)}&size=20`, { tags: { name: 'search' } })
    failed.add(!check(res, { 'category 200': (r) => r.status === 200 }))
  })
  sleep(Math.random() * 2 + 1)

  group('item detail', () => {
    const id = pick(data.itemIds)
    const detail = http.get(`${BASE_URL}/api/items/${id}`, { tags: { name: 'detail' } })
    failed.add(!check(detail, { 'detail 200': (r) => r.status === 200 }))
    const comments = http.get(`${BASE_URL}/api/items/${id}/comments`, { tags: { name: 'comments' } })
    failed.add(!check(comments, { 'comments 200': (r) => r.status === 200 }))
  })
  sleep(Math.random() * 3 + 2)
}
