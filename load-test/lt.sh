#!/usr/bin/env bash
# RE:KET 부하 테스트 도구 (#116). 레포 어디서 불러도 레포 루트 기준으로 동작한다.
#
#   load-test/lt.sh init                          load.env 만들기 (비밀값은 랜덤, 사업자등록번호는 직접 채움)
#   load-test/lt.sh up                            app 이미지 빌드 후 환경 띄우기 (운영 사양 제한 + Prometheus·Grafana)
#   load-test/lt.sh seed [사용자 수] [재고] [1인 한도]   더미 데이터 (기본 1000명, 재고 100, 한도 2)
#   load-test/lt.sh s1 [k6 옵션...]                S1 오픈 몰림 실행 (예: s1 -e USERS=300)
#   load-test/lt.sh s2 [k6 옵션...]                S2 접속 대기열만 실행 (예: s2 -e USERS=2000 -e SHOP_SEC=10)
#                                                 s1·s2 실행 중 Redis의 입장·대기 인원을 1초마다 results/*-redis.csv에 남긴다
#   load-test/lt.sh verify                        정합성 확인 SQL
#   load-test/lt.sh down                          컨테이너만 내림 (데이터 유지)
#   load-test/lt.sh reset                         컨테이너와 부하 테스트 데이터(볼륨) 모두 지움. 다시 seed부터
#
# 운영 서버에는 쓰지 않는다. 프로젝트 이름(reket-load)이 달라 로컬 개발 DB와도 섞이지 않는다.
set -euo pipefail

cd "$(dirname "$0")/.."
ENV_FILE=load-test/load.env
EXAMPLE_FILE=load-test/load.env.example
PROJECT=reket-load
BASE_URL=http://localhost
RESULTS_DIR=load-test/results
SEED_FILE=$RESULTS_DIR/seed.json

compose() {
  docker compose -p "$PROJECT" -f docker-compose-prod.yml -f load-test/docker-compose.load.yml --env-file "$ENV_FILE" "$@"
}

# 표준 입력의 SQL을 부하 테스트 DB에서 실행한다. 비밀번호는 컨테이너 안의 환경변수를 쓴다.
sql() {
  compose exec -T mysql sh -c \
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --table "$MYSQL_DATABASE"'
}

env_value() {
  grep -E "^$1=" "$ENV_FILE" | head -n 1 | cut -d= -f2-
}

require_env() {
  [ -f "$ENV_FILE" ] || { echo "${ENV_FILE}이 없습니다. 먼저 'load-test/lt.sh init'을 실행하세요." >&2; exit 1; }
}

json_field() { # json_field <python 식> : 표준 입력의 JSON에서 값을 꺼낸다. 예: json_field 'd["data"]["accessToken"]'
  python3 -I -c "import sys, json; d = json.load(sys.stdin); print($1)"
}

new_uuid() {
  python3 -I -c 'import uuid; print(uuid.uuid4())'
}

# api <METHOD> <경로> [토큰] [JSON 본문]. 2xx가 아니면 응답을 보여 주고 멈춘다.
api() {
  local method=$1 path=$2 token=${3:-} body=${4:-} response status
  local args=(-s -w '\n%{http_code}' -X "$method" "$BASE_URL$path" -H 'Content-Type: application/json' -H "Idempotency-Key: $(new_uuid)")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-d "$body")
  response=$(curl "${args[@]}")
  status=${response##*$'\n'}
  response=${response%$'\n'*}
  if [ "${status:0:1}" != "2" ]; then
    echo "API 실패: $method $path → $status $response" >&2
    exit 1
  fi
  printf '%s' "$response"
}

login() {
  api POST /api/v1/auth/login "" "{\"email\":\"$1\",\"password\":\"$2\"}" | json_field 'd["data"]["accessToken"]'
}

# 생성 API는 id만 주거나({"data": 1}) 객체를 준다. 둘 다 받는다.
created_id() {
  python3 -I -c 'import sys, json; d = json.load(sys.stdin)["data"]; print(d if isinstance(d, int) else d[sys.argv[1]])' "$1"
}

kst_after_minutes() {
  python3 -I -c "import sys, datetime, zoneinfo; t = datetime.datetime.now(zoneinfo.ZoneInfo('Asia/Seoul')) + datetime.timedelta(minutes=int(sys.argv[1])); print(t.strftime('%Y-%m-%dT%H:%M:00'))" "$1"
}

cmd_init() {
  if [ -f "$ENV_FILE" ]; then
    echo "${ENV_FILE}이 이미 있어 그대로 둡니다."
    return
  fi
  umask 077
  cp "$EXAMPLE_FILE" "$ENV_FILE"
  local key
  for key in DB_PASSWORD MYSQL_ROOT_PASSWORD REDIS_PASSWORD; do
    perl -pi -e "s|^$key=.*|$key=$(openssl rand -hex 16)|" "$ENV_FILE"
  done
  perl -pi -e "s|^JWT_SECRET=.*|JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')|" "$ENV_FILE"
  # 회원가입 비밀번호 규칙(영문·숫자·특수문자, 8~20자)에 맞춘다.
  perl -pi -e "s|^LOAD_USER_PASSWORD=.*|LOAD_USER_PASSWORD=Load$(openssl rand -hex 4)!|" "$ENV_FILE"
  echo "${ENV_FILE}을 만들었습니다. BUSINESS_NUMBER(사업자등록번호, 000-00-00000)를 직접 채워 주세요."
}

cmd_up() {
  require_env
  local app_image
  app_image=$(env_value APP_IMAGE)
  echo "==> app 이미지 빌드: $app_image (지금 체크아웃한 코드)"
  docker build -q -t "$app_image" . > /dev/null
  local frontend_dir
  frontend_dir=$(env_value FRONTEND_DIR)
  if [ -n "$frontend_dir" ]; then
    echo "==> web 이미지 빌드: $(env_value WEB_IMAGE) ($frontend_dir)"
    docker build -q -t "$(env_value WEB_IMAGE)" "$frontend_dir" > /dev/null
  fi
  echo "==> 환경 띄우기"
  compose up -d --wait --wait-timeout 240
  echo
  echo "API      http://localhost/api/v1/time"
  echo "Grafana  http://localhost:3000  (대시보드: RE:KET > RE:KET 부하 테스트)"
  echo "Prometheus http://localhost:9091"
}

cmd_seed() {
  require_env
  local users=${1:-1000} stock=${2:-100} limit=${3:-2}
  local password business_number
  password=$(env_value LOAD_USER_PASSWORD)
  business_number=$(env_value BUSINESS_NUMBER)
  if [ -z "$business_number" ]; then
    echo "${ENV_FILE}의 BUSINESS_NUMBER(사업자등록번호)가 비어 있습니다. 직접 채운 뒤 다시 실행하세요." >&2
    exit 1
  fi
  mkdir -p "$RESULTS_DIR"

  echo "==> 판매자·구매자 템플릿 가입 (API)"
  api POST /api/v1/auth/signup "" "{\"email\":\"load-seller@example.com\",\"password\":\"$password\",\"name\":\"부하판매자\",\"phoneNumber\":\"010-9999-0000\"}" > /dev/null
  api POST /api/v1/auth/signup "" "{\"email\":\"load-user-0001@example.com\",\"password\":\"$password\",\"name\":\"부하1\",\"phoneNumber\":\"010-0000-0001\"}" > /dev/null

  # 회원가입 API로 수천 명을 만들면 BCrypt 때문에 오래 걸린다. 템플릿 사용자의 비밀번호 해시를 복사해 SQL로 넣는다.
  echo "==> 구매자 ${users}명 (SQL)"
  sql <<SQL > /dev/null
SET SESSION cte_max_recursion_depth = $((users + 10));
SET @password_hash = (SELECT password FROM users WHERE email = 'load-user-0001@example.com');
INSERT INTO users (email, password, name, phone_number)
WITH RECURSIVE seq (n) AS (SELECT 2 UNION ALL SELECT n + 1 FROM seq WHERE n < $users)
SELECT CONCAT('load-user-', LPAD(n, 4, '0'), '@example.com'), @password_hash, CONCAT('부하', n),
       CONCAT('010-', LPAD(FLOOR(n / 10000), 4, '0'), '-', LPAD(MOD(n, 10000), 4, '0'))
FROM seq;
SQL

  echo "==> 상점·이벤트·상품 (API)"
  local token store_id event_id product_id
  token=$(login load-seller@example.com "$password")
  store_id=$(api POST /api/v1/stores "$token" "{\"categoryId\":1,\"name\":\"부하 테스트 상점\",\"description\":null,\"imageUrl\":null,\"phoneNumber\":\"02-000-0000\",\"email\":null,\"businessRegistrationNumber\":\"$business_number\"}" | created_id storeId)
  # 판매 시작은 등록 기준 10분 뒤부터 가능하다. 상품까지 등록한 뒤 SQL로 시작 시각을 지금으로 당긴다.
  event_id=$(api POST /api/v1/events "$token" "{\"storeId\":$store_id,\"title\":\"[부하] S1 오픈 몰림\",\"description\":null,\"imageUrl\":null,\"startAt\":\"$(kst_after_minutes 11)\",\"endAt\":\"$(kst_after_minutes 300)\",\"cancelDeadlineAt\":\"$(kst_after_minutes 360)\",\"allocationEndAt\":\"$(kst_after_minutes 480)\"}" | created_id eventId)
  product_id=$(api POST "/api/v1/events/$event_id/products" "$token" "{\"name\":\"부하 모찌\",\"description\":null,\"imageUrl\":null,\"price\":3000,\"purchaseLimit\":$limit,\"initialStock\":$stock}" | created_id productId)
  sql <<SQL > /dev/null
UPDATE sale_events SET start_at = NOW(6) - INTERVAL 1 SECOND WHERE event_id = $event_id;
SQL

  printf '{"eventId":%s,"productId":%s,"users":%s,"stock":%s,"limit":%s}\n' \
    "$event_id" "$product_id" "$users" "$stock" "$limit" > "$SEED_FILE"
  echo "==> 완료: $(cat "$SEED_FILE")"
}

# 실행 중 1초마다 Redis의 유효 입장 인원(만료 전)과 대기 인원을 CSV로 남긴다. 최대 입장 인원을 넘는지 확인용.
sample_admission() {
  local out=$1 event_id
  event_id=$(json_field 'd["eventId"]' < "$SEED_FILE")
  echo "time,active,waiting" > "$out"
  while :; do
    compose exec -T -e REDISCLI_AUTH="$(env_value REDIS_PASSWORD)" redis redis-cli --raw EVAL \
      "local t = redis.call('TIME'); local now = t[1] * 1000 + math.floor(t[2] / 1000);
       return {redis.call('ZCOUNT', KEYS[1], now, '+inf'), redis.call('ZCARD', KEYS[2])}" \
      2 "admission:{$event_id}:active" "admission:{$event_id}:waiting" 2>/dev/null \
      | paste -sd, - | sed "s/^/$(date +%H:%M:%S),/" >> "$out" || true   # 한 번 실패해도 기록을 멈추지 않는다
    sleep 1
  done
}

# run_scenario <이름> <시나리오 파일> [k6 옵션...]
run_scenario() {
  require_env
  [ -f "$SEED_FILE" ] || { echo "${SEED_FILE}이 없습니다. 먼저 'load-test/lt.sh seed'를 실행하세요." >&2; exit 1; }
  local name=$1 file=$2 stamp sampler rc=0
  shift 2
  stamp=$(date +%Y%m%d-%H%M%S)
  echo "==> ${name} 실행. 진행 중 그래프: http://localhost:5665 , 서버 지표: http://localhost:3000"
  sample_admission "$RESULTS_DIR/$name-$stamp-redis.csv" &
  sampler=$!
  # 지금 값을 넣어 둔다. 함수가 끝난 뒤 EXIT에서 local 변수를 찾으면 set -u로 종료 코드가 1이 된다 (#132 리뷰)
  trap "kill $sampler 2>/dev/null" EXIT
  compose run --rm --service-ports \
    -e PASSWORD="$(env_value LOAD_USER_PASSWORD)" \
    -e K6_WEB_DASHBOARD_EXPORT="/results/$name-$stamp.html" \
    k6 run "$@" "/scenarios/$file" 2>&1 | tee "$RESULTS_DIR/$name-$stamp.txt" || rc=$?   # 기준치 초과(99)여도 요약은 남긴다
  kill "$sampler" 2>/dev/null || true
  trap - EXIT
  echo "==> 결과: $RESULTS_DIR/$name-$stamp.txt, .html, -redis.csv"
  echo "    입장 인원 최대: $(tail -n +2 "$RESULTS_DIR/$name-$stamp-redis.csv" | cut -d, -f2 | sort -n | tail -1)"
  return "$rc"
}

cmd_verify() {
  require_env
  sql < load-test/verify/verify.sql
}

cmd_down() {
  require_env
  compose --profile k6 down
}

cmd_reset() {
  require_env
  if [ "${FORCE:-}" != "1" ]; then
    read -r -p "부하 테스트 컨테이너와 데이터(볼륨 ${PROJECT}_*)를 모두 지웁니다. 계속할까요? [y/N] " answer
    [ "$answer" = "y" ] || { echo "취소했습니다."; return; }
  fi
  compose --profile k6 down -v
  rm -f "$SEED_FILE"
}

case "${1:-}" in
  init) cmd_init ;;
  up) cmd_up ;;
  seed) shift; cmd_seed "$@" ;;
  s1) shift; run_scenario s1 s1-open-rush.js "$@" ;;
  s2) shift; run_scenario s2 s2-queue-only.js "$@" ;;
  verify) cmd_verify ;;
  down) cmd_down ;;
  reset) cmd_reset ;;
  *) sed -n '2,15p' "$0"; exit 1 ;;
esac
