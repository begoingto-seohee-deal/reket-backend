// S1 오픈 몰림 (#116)
// 판매가 열리는 순간 구매자 N명이 동시에 들어와 줄 서기 → 입장 → 주문 → 구매 확정까지 가는 흐름을 잰다.
// 로그인 방식(LOGIN_MODE, #117 리뷰)
//   rush (기본): 오픈 직전 LOGIN_SPREAD_SEC 동안 로그인이 몰리고 바로 오픈한다. 로그인 제한이 주문을 지켜 주는지 본다.
//   pre: 준비 단계에서 미리 로그인해 둔다(Refresh 토큰 7일이라 실제로 많을 경우). 오픈 순간 대기열·주문 성능만 본다.
// 프론트(useAdmissionQueue)와 같게 3초마다 순번을 조회한다.
// 대기열 옵션(5.7.8, #129)
//   QUEUE=on (기본): 줄 서기 → 입장 → 주문. QUEUE=skip: 줄을 서지 않고 바로 주문한다(앱의 ADMISSION_ENABLED=false와 함께 쓴다).
//   LEAVE=1: 구매 확정이나 품절을 확인하면 화면을 떠나며 자리를 반납한다(합의: 구매를 마치고 떠날 때 반납).
//            LEAVE=0(기본)은 반납하지 않아, 자리가 입장 유효 시간(5분) 동안 묶인다.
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
const LOGIN_MODE = __ENV.LOGIN_MODE || 'rush'
// pre 모드에서 한 번에 보내는 로그인 수. 서버의 로그인 동시 실행 제한(reket.auth.login.max-concurrent)에 맞춘다.
const PRELOGIN_BATCH = Number(__ENV.PRELOGIN_BATCH || 4)
// 프론트 대기열 화면과 같은 조회 간격
const POLL_INTERVAL_SEC = Number(__ENV.POLL_INTERVAL_SEC || 3)
// 이만큼 기다려도 입장하지 못하면 포기한(이탈한) 사용자로 세고 대기열에서 나간다.
const MAX_WAIT_SEC = Number(__ENV.MAX_WAIT_SEC || 360)
const QUEUE = __ENV.QUEUE || 'on'
const LEAVE = __ENV.LEAVE === '1'

export const options = {
  scenarios: {
    open_rush: {
      executor: 'per-vu-iterations',
      vus: USERS,
      iterations: 1,
      maxDuration: `${LOGIN_SPREAD_SEC + MAX_WAIT_SEC + 120}s`,
    },
  },
  setupTimeout: '10m',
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

function emailOf(vu) {
  return `load-user-${String(vu).padStart(4, '0')}@example.com`
}

function loginRequest(vu) {
  return {
    method: 'POST',
    url: `${BASE_URL}/api/v1/auth/login`,
    body: JSON.stringify({ email: emailOf(vu), password: PASSWORD }),
    params: { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } },
  }
}

// pre 모드: 오픈 전에 모두 로그인해 둔다. 실패한 사용자는 토큰이 없어 본 단계에서 로그인 실패로 센다.
function preLogin() {
  const tokens = []
  for (let first = 1; first <= USERS; first += PRELOGIN_BATCH) {
    const vus = []
    for (let vu = first; vu < first + PRELOGIN_BATCH && vu <= USERS; vu++) vus.push(vu)
    http.batch(vus.map(loginRequest)).forEach((res, i) => {
      tokens[vus[i]] = res.status === 200 ? body(res).data.accessToken : null
    })
  }
  return tokens
}

export function setup() {
  if (!PASSWORD) throw new Error('PASSWORD가 없습니다. lt.sh s1이 load.env의 LOAD_USER_PASSWORD를 넘깁니다.')
  if (LOGIN_MODE === 'pre') {
    const tokens = preLogin()
    return { tokens, openAt: Date.now() + 5000 }
  }
  if (LOGIN_MODE !== 'rush') throw new Error(`LOGIN_MODE는 rush 또는 pre입니다: ${LOGIN_MODE}`)
  if (QUEUE !== 'on' && QUEUE !== 'skip') throw new Error(`QUEUE는 on 또는 skip입니다: ${QUEUE}`)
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
  const json = { 'Content-Type': 'application/json' }

  let accessToken
  if (LOGIN_MODE === 'pre') {
    accessToken = data.tokens[__VU]
    if (!check(accessToken, { 'login 200': (t) => !!t })) return
  } else {
    sleep(Math.random() * LOGIN_SPREAD_SEC)
    const { method, url, body: loginBody, params } = loginRequest(__VU)
    const login = http.request(method, url, loginBody, params)
    if (!check(login, { 'login 200': (r) => r.status === 200 })) return
    accessToken = body(login).data.accessToken
  }
  const headers = { ...json, Authorization: `Bearer ${accessToken}` }

  const untilOpen = data.openAt - Date.now()
  if (untilOpen > 0) sleep(untilOpen / 1000)
  const startedAt = Date.now()

  const queueUrl = `${BASE_URL}/api/v1/events/${seed.eventId}/queue`
  const leaveQueue = () => http.del(`${queueUrl}/me`, null, { headers, tags: { name: 'queue_leave' } })
  let res
  if (QUEUE === 'on') {
    // 줄 서기 → 입장할 때까지 순번 조회
    res = http.post(queueUrl, null, { headers, tags: { name: 'queue_enter' } })
    if (!check(res, { 'queue enter 200': (r) => r.status === 200 })) return
    let status = body(res).data.status
    while (status !== 'ADMITTED') {
      if (Date.now() - startedAt > MAX_WAIT_SEC * 1000) {
        queueGaveUp.add(1)
        leaveQueue()
        return
      }
      sleep(POLL_INTERVAL_SEC)
      res = http.get(`${queueUrl}/me`, { headers, tags: { name: 'queue_poll' } })
      if (res.status === 200) status = body(res).data.status
    }
    admissionWaitMs.add(Date.now() - startedAt)
  }
  const finish = () => {
    journeyMs.add(Date.now() - startedAt)
    if (QUEUE === 'on' && LEAVE) leaveQueue()
  }

  // 주문 → 구매 확정. 확보하지 못하면(품절) 200에 orderId가 없다.
  res = http.post(
    `${BASE_URL}/api/v1/events/${seed.eventId}/orders`,
    JSON.stringify({ items: [{ productId: seed.productId, quantity: QUANTITY }] }),
    { headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() }, tags: { name: 'order_create' } },
  )
  if (!check(res, { 'order create 2xx': (r) => r.status >= 200 && r.status < 300 })) {
    if (QUEUE === 'on' && LEAVE) leaveQueue()
    return
  }
  const order = body(res).data
  if (!order.orderId) {
    ordersSoldOut.add(1)
    finish()
    return
  }
  ordersReserved.add(1)

  res = http.post(`${BASE_URL}/api/v1/orders/${order.orderId}/confirm`, null, {
    headers,
    tags: { name: 'order_confirm' },
  })
  if (check(res, { 'order confirm 200': (r) => r.status === 200 })) ordersConfirmed.add(1)
  finish()
}
