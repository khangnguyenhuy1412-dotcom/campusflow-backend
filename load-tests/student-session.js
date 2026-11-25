// A logged-in student: the requests the web app sends on every page (who am I, unread badges,
// conversations, saved listings) plus browsing. Logs in once in setup() because login is
// rate-limited per account (10 attempts / 15 minutes) by design.
// Run with RATE_LIMIT_ENABLED=false; see README.md.
import http from 'k6/http'
import { check, sleep } from 'k6'
import { Rate } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080'
const EMAIL = __ENV.EMAIL || 'sinhvien@hcmus.edu.vn'
const PASSWORD = __ENV.PASSWORD
const failed = new Rate('failed_requests')

export const options = {
  scenarios: {
    students: {
      executor: 'constant-vus',
      vus: 40,
      duration: '2m',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<400'],
    'http_req_duration{name:me}': ['p(95)<200'],
    'http_req_duration{name:badges}': ['p(95)<200'],
    failed_requests: ['rate<0.01'],
  },
}

export function setup() {
  if (!PASSWORD) {
    throw new Error('Set PASSWORD (and optionally EMAIL) for the test account, e.g. -e PASSWORD=...')
  }
  const res = http.post(`${BASE_URL}/api/auth/login`, JSON.stringify({ email: EMAIL, password: PASSWORD }), {
    headers: { 'Content-Type': 'application/json' },
  })
  check(res, { 'login 200': (r) => r.status === 200 })
  // The access token lives 15 minutes, longer than this test
  return { token: res.json('accessToken') }
}

export default function (data) {
  const auth = { headers: { Authorization: `Bearer ${data.token}` } }
  const ok = (res, name) => failed.add(!check(res, { [`${name} 200`]: (r) => r.status === 200 }))

  ok(http.get(`${BASE_URL}/api/users/me`, { ...auth, tags: { name: 'me' } }), 'me')
  // Header badges, as the layout loads them
  ok(http.get(`${BASE_URL}/api/notifications/unread-count`, { ...auth, tags: { name: 'badges' } }), 'notifications')
  ok(http.get(`${BASE_URL}/api/conversations/unread-count`, { ...auth, tags: { name: 'badges' } }), 'chat badge')
  ok(http.get(`${BASE_URL}/api/users/me/favorites/ids`, { ...auth, tags: { name: 'badges' } }), 'favorite ids')
  sleep(1)

  ok(http.get(`${BASE_URL}/api/items?size=20&sameUniversity=true`, { ...auth, tags: { name: 'search' } }), 'search')
  sleep(Math.random() * 2 + 1)

  ok(http.get(`${BASE_URL}/api/conversations`, { ...auth, tags: { name: 'conversations' } }), 'conversations')
  ok(http.get(`${BASE_URL}/api/exchange-requests/received`, { ...auth, tags: { name: 'exchanges' } }), 'exchanges')
  ok(http.get(`${BASE_URL}/api/users/me/stats`, { ...auth, tags: { name: 'stats' } }), 'stats')
  sleep(Math.random() * 3 + 2)
}
