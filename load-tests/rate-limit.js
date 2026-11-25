// Checks the protection, not the capacity: with the rate limiter ON (the default), a client that
// floods the API must start getting 429 Too Many Requests, with a Retry-After header, instead of
// slowing the server down for everyone.
import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080'
const limited = new Counter('rate_limited_responses')
const served = new Counter('served_responses')

export const options = {
  scenarios: {
    flood: {
      executor: 'constant-arrival-rate',
      rate: 20, // 20 requests per second = 1200/minute from one IP, 4x the 300/minute API limit
      timeUnit: '1s',
      duration: '40s',
      preAllocatedVUs: 20,
    },
  },
  thresholds: {
    // Some requests must be refused...
    rate_limited_responses: ['count>0'],
    // ...and refusing must stay cheap
    'http_req_duration{status:429}': ['p(95)<100'],
  },
}

export default function () {
  const res = http.get(`${BASE_URL}/api/categories`)
  if (res.status === 429) {
    limited.add(1)
    check(res, { 'has Retry-After': (r) => r.headers['Retry-After'] !== undefined })
  } else {
    served.add(1)
    check(res, { 'served 200': (r) => r.status === 200 })
  }
}
