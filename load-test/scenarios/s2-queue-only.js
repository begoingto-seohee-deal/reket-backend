// S2 접속 대기열만 (5.7.8, #129)
// 주문 없이 줄 서기 → 3초마다 순번 조회 → 입장 → 둘러보기(SHOP_SEC) → 자리 반납만 반복해 대기열 자체의 부하를 잰다.
// 일부(DROP_RATE)는 줄을 선 뒤 탭을 닫은 사용자로, 순번 조회를 멈추고 반납도 하지 않는다. 서버가 90초 뒤 이탈로 보고 건너뛰는지 본다.
// 입장 인원이 최대값을 넘지 않는지는 lt.sh가 실행 중 Redis를 1초마다 세어 results/*-redis.csv로 남긴다.
import http from 'k6/http'
import { check, sleep } from 'k6'
import { Counter, Trend } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://caddy'
const seed = JSON.parse(open('/results/seed.json'))

const USERS = Number(__ENV.USERS || seed.users)
const PASSWORD = __ENV.PASSWORD
// 미리 로그인할 때 한 번에 보내는 수. 서버의 로그인 동시 실행 제한(reket.auth.login.max-concurrent)에 맞춘다.
const PRELOGIN_BATCH = Number(__ENV.PRELOGIN_BATCH || 4)
// 줄 서기를 이 시간 동안 흩는다. 0이면 모두 같은 순간에 줄을 선다.
const ENTER_SPREAD_SEC = Number(__ENV.ENTER_SPREAD_SEC || 0)
const POLL_INTERVAL_SEC = Number(__ENV.POLL_INTERVAL_SEC || 3)
// 입장한 뒤 구매 화면에 머무는 시간. 그다음 자리를 반납한다.
const SHOP_SEC = Number(__ENV.SHOP_SEC || 10)
const DROP_RATE = Number(__ENV.DROP_RATE || 0.1)
const MAX_WAIT_SEC = Number(__ENV.MAX_WAIT_SEC || 600)

export const options = {
  scenarios: {
    queue_only: {
      executor: 'per-vu-iterations',
      vus: USERS,
      iterations: 1,
      maxDuration: `${ENTER_SPREAD_SEC + MAX_WAIT_SEC + SHOP_SEC + 60}s`,
    },
  },
  setupTimeout: '15m',
  thresholds: {
    'http_req_duration{name:queue_enter}': ['p(95)<300'],
    'http_req_duration{name:queue_poll}': ['p(95)<200'],
    'http_req_failed{name:queue_poll}': ['rate<0.01'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

const admitted = new Counter('queue_admitted')
const dropped = new Counter('queue_dropped_tab')
const gaveUp = new Counter('queue_gave_up')
const admissionWaitMs = new Trend('admission_wait_ms', true)

function body(res) {
  try {
    return res.json()
  } catch {
    return null
  }
}

function loginRequest(vu) {
  return {
    method: 'POST',
    url: `${BASE_URL}/api/v1/auth/login`,
    body: JSON.stringify({ email: `load-user-${String(vu).padStart(4, '0')}@example.com`, password: PASSWORD }),
    params: { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } },
  }
}

export function setup() {
  if (!PASSWORD) throw new Error('PASSWORD가 없습니다. lt.sh가 load.env의 LOAD_USER_PASSWORD를 넘깁니다.')
  if (USERS > seed.users) throw new Error(`USERS(${USERS})가 시드 사용자 수(${seed.users})보다 많습니다.`)
  const tokens = []
  for (let first = 1; first <= USERS; first += PRELOGIN_BATCH) {
    const vus = []
    for (let vu = first; vu < first + PRELOGIN_BATCH && vu <= USERS; vu++) vus.push(vu)
    http.batch(vus.map(loginRequest)).forEach((res, i) => {
      tokens[vus[i]] = res.status === 200 ? body(res).data.accessToken : null
    })
  }
  return { tokens, openAt: Date.now() + 5000 }
}

export default function (data) {
  const token = data.tokens[__VU]
  if (!check(token, { 'login 200': (t) => !!t })) return
  const headers = { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }
  const queueUrl = `${BASE_URL}/api/v1/events/${seed.eventId}/queue`

  const untilOpen = data.openAt - Date.now()
  if (untilOpen > 0) sleep(untilOpen / 1000)
  if (ENTER_SPREAD_SEC > 0) sleep(Math.random() * ENTER_SPREAD_SEC)
  const startedAt = Date.now()

  let res = http.post(queueUrl, null, { headers, tags: { name: 'queue_enter' } })
  if (!check(res, { 'queue enter 200': (r) => r.status === 200 })) return
  let status = body(res).data.status

  // 탭을 닫은 사용자: 더 묻지도 반납하지도 않는다
  if (status !== 'ADMITTED' && Math.random() < DROP_RATE) {
    dropped.add(1)
    return
  }

  while (status !== 'ADMITTED') {
    if (Date.now() - startedAt > MAX_WAIT_SEC * 1000) {
      gaveUp.add(1)
      http.del(`${queueUrl}/me`, null, { headers, tags: { name: 'queue_leave' } })
      return
    }
    sleep(POLL_INTERVAL_SEC)
    res = http.get(`${queueUrl}/me`, { headers, tags: { name: 'queue_poll' } })
    check(res, { 'queue poll 200': (r) => r.status === 200 })
    if (res.status === 200) status = body(res).data.status
  }
  admitted.add(1)
  admissionWaitMs.add(Date.now() - startedAt)

  sleep(SHOP_SEC)
  res = http.del(`${queueUrl}/me`, null, { headers, tags: { name: 'queue_leave' } })
  check(res, { 'queue leave 204': (r) => r.status === 204 })
}
