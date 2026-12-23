// S1 오픈 몰림 (#116)
// 판매가 열리는 순간 구매자 N명이 동시에 들어와 줄 서기 → 입장 → 주문 → 구매 확정까지 가는 흐름을 잰다.
// 프론트(useAdmissionQueue)와 같게 3초마다 순번을 조회하고, 주문한 뒤에는 입장을 반납하지 않는다.
// 정합성(초과 판매 0건 등)은 k6가 아니라 실행 뒤 verify.sql로 확인한다. (agents/testing-convention.md)
import http from 'k6/http'
import { check, sleep } from 'k6'
import { Counter, Trend } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://caddy'
const seed = JSON.parse(open('/results/seed.json'))

const USERS = Number(__ENV.USERS || seed.users)
const PASSWORD = __ENV.PASSWORD
const QUANTITY = Number(__ENV.QUANTITY || 1)
// 로그인은 오픈 전에 이 시간 동안 나눠서 한다. 오픈 순간에는 로그인 부하가 섞이지 않게 한다.
const LOGIN_SPREAD_SEC = Number(__ENV.LOGIN_SPREAD_SEC || 30)
// 프론트 대기열 화면과 같은 조회 간격
const POLL_INTERVAL_SEC = Number(__ENV.POLL_INTERVAL_SEC || 3)
// 이만큼 기다려도 입장하지 못하면 포기한(이탈한) 사용자로 세고 대기열에서 나간다.
const MAX_WAIT_SEC = Number(__ENV.MAX_WAIT_SEC || 360)

export const options = {
  scenarios: {
    open_rush: {
      executor: 'per-vu-iterations',
      vus: USERS,
      iterations: 1,
      maxDuration: `${LOGIN_SPREAD_SEC + MAX_WAIT_SEC + 120}s`,
    },
  },
  // 첫 기준값. 첫 측정 뒤 조정한다.
  thresholds: {
    'http_req_failed{name:order_create}': ['rate<0.01'],
    'http_req_duration{name:queue_enter}': ['p(95)<300'],
    'http_req_duration{name:order_create}': ['p(95)<500'],
    'http_req_duration{name:order_confirm}': ['p(95)<500'],
    checks: ['rate>0.99'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

// 품절(orderId 없음)과 포기는 오류가 아니라 예상된 결과라 따로 센다.
const ordersReserved = new Counter('orders_reserved')
const ordersSoldOut = new Counter('orders_sold_out')
const ordersConfirmed = new Counter('orders_confirmed')
const queueGaveUp = new Counter('queue_gave_up')
const admissionWaitMs = new Trend('admission_wait_ms', true)
const journeyMs = new Trend('journey_ms', true)

export function setup() {
  if (!PASSWORD) throw new Error('PASSWORD가 없습니다. lt.sh s1이 load.env의 LOAD_USER_PASSWORD를 넘깁니다.')
  // 모든 사용자가 로그인을 마친 뒤 같은 순간에 몰리게 한다.
  return { openAt: Date.now() + (LOGIN_SPREAD_SEC + 5) * 1000 }
}

function body(res) {
  try {
    return res.json()
  } catch {
    return null
  }
}

export default function (data) {
  const email = `load-user-${String(__VU).padStart(4, '0')}@example.com`
  const json = { 'Content-Type': 'application/json' }

  sleep(Math.random() * LOGIN_SPREAD_SEC)
  const login = http.post(`${BASE_URL}/api/v1/auth/login`, JSON.stringify({ email, password: PASSWORD }), {
    headers: json,
    tags: { name: 'login' },
  })
  if (!check(login, { 'login 200': (r) => r.status === 200 })) return
  const headers = { ...json, Authorization: `Bearer ${body(login).data.accessToken}` }

  const untilOpen = data.openAt - Date.now()
  if (untilOpen > 0) sleep(untilOpen / 1000)
  const startedAt = Date.now()

  // 줄 서기 → 입장할 때까지 순번 조회
  const queueUrl = `${BASE_URL}/api/v1/events/${seed.eventId}/queue`
  let res = http.post(queueUrl, null, { headers, tags: { name: 'queue_enter' } })
  if (!check(res, { 'queue enter 200': (r) => r.status === 200 })) return
  let status = body(res).data.status
  while (status !== 'ADMITTED') {
    if (Date.now() - startedAt > MAX_WAIT_SEC * 1000) {
      queueGaveUp.add(1)
      http.del(`${queueUrl}/me`, null, { headers, tags: { name: 'queue_leave' } })
      return
    }
    sleep(POLL_INTERVAL_SEC)
    res = http.get(`${queueUrl}/me`, { headers, tags: { name: 'queue_poll' } })
    if (res.status === 200) status = body(res).data.status
  }
  admissionWaitMs.add(Date.now() - startedAt)

  // 주문 → 구매 확정. 확보하지 못하면(품절) 200에 orderId가 없다.
  res = http.post(
    `${BASE_URL}/api/v1/events/${seed.eventId}/orders`,
    JSON.stringify({ items: [{ productId: seed.productId, quantity: QUANTITY }] }),
    { headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() }, tags: { name: 'order_create' } },
  )
  if (!check(res, { 'order create 2xx': (r) => r.status >= 200 && r.status < 300 })) return
  const order = body(res).data
  if (!order.orderId) {
    ordersSoldOut.add(1)
    journeyMs.add(Date.now() - startedAt)
    return
  }
  ordersReserved.add(1)

  res = http.post(`${BASE_URL}/api/v1/orders/${order.orderId}/confirm`, null, {
    headers,
    tags: { name: 'order_confirm' },
  })
  if (check(res, { 'order confirm 200': (r) => r.status === 200 })) ordersConfirmed.add(1)
  journeyMs.add(Date.now() - startedAt)
}
