# 부하 테스트 (k6)

운영과 같은 compose(caddy → web → app → MySQL·Redis)를 로컬에 띄우고, 운영 서버(Lightsail 4GB, 2 vCPU) 수준으로 CPU·메모리를 제한해 k6로 잰다. (#116)

- 운영 서버에는 실행하지 않는다. 프로젝트 이름이 `reket-load`라 로컬 개발 DB와도 섞이지 않는다.
- k6는 성능만 잰다. 초과 판매·한도 같은 정합성은 실행 뒤 `verify`로 확인한다. (`agents/testing-convention.md`)
- 발표용 확정 수치가 필요하면 같은 구성을 EC2에 잠깐 띄워 잰다.

## 준비물

- Docker (k6·Prometheus·Grafana 모두 컨테이너로 돈다. 따로 설치할 것 없음)
- 같은 폴더에 프론트 레포(`../reket-frontend`). 없으면 `load.env`의 `FRONTEND_DIR`을 비우고 GHCR 이미지를 쓴다(Apple Silicon에서는 에뮬레이션으로 느려짐)

## 실행

```bash
load-test/lt.sh init          # load-test/load.env 생성 (비밀값 랜덤). BUSINESS_NUMBER는 직접 채운다
load-test/lt.sh up            # 지금 코드로 app·web 이미지 빌드 후 환경 실행
load-test/lt.sh seed          # 구매자 1000명, 재고 100, 1인 한도 2 (인자: 사용자 수 재고 한도)
load-test/lt.sh s1            # S1 오픈 몰림 (k6 옵션 예: s1 -e USERS=300 -e LOGIN_SPREAD_SEC=60)
load-test/lt.sh verify        # 정합성 확인
load-test/lt.sh reset         # 데이터까지 지우고 처음부터 (다시 seed부터)
load-test/lt.sh down          # 컨테이너만 내림
```

| 화면 | 주소 |
| --- | --- |
| k6 진행 그래프 (실행 중에만) | http://localhost:5665 |
| Grafana 대시보드 "RE:KET 부하 테스트" | http://localhost:3000 |
| Prometheus | http://localhost:9091 |

결과는 `load-test/results/`에 남는다(Git 제외): `s1-날짜.txt`(k6 요약), `s1-날짜.html`(그래프 리포트).

## 구성

| 파일 | 역할 |
| --- | --- |
| `docker-compose.load.yml` | 운영 compose 위에 얹는 설정. 자원 제한(app 1.0·MySQL 0.5·Redis 0.1·web 0.2·caddy 0.2 vCPU), 접속 대기열 켬, Prometheus·Grafana·k6 |
| `prometheus.yml` | app 관리 포트 9090의 `/actuator/prometheus`를 5초마다 수집 |
| `grafana/` | 초당 요청 수, 응답 시간 P95·P99, 응답 상태, HikariCP, CPU, 힙, GC |
| `lt.sh` | 실행 도구. 더미 사용자는 템플릿 사용자의 비밀번호 해시를 복사해 SQL로 넣는다(BCrypt로 1000명 가입하면 오래 걸림). 상점·이벤트·상품은 API로 만들고 판매 시작만 SQL로 당긴다 |
| `scenarios/s1-open-rush.js` | S1 시나리오 |
| `verify/verify.sql` | 재고 합계, 초과 판매, 1인 한도, 중복 주문, 주문 상태별 건수 |

## 시나리오

### S1 오픈 몰림

1. 구매자 N명이 `LOGIN_SPREAD_SEC`(기본 30초) 동안 나눠 로그인한다
2. 모두 같은 순간에 줄 서기 → 3초마다 순번 조회(프론트 대기열 화면과 같음) → 입장
3. 주문(`Idempotency-Key`) → 확보되면 구매 확정. 확보 못 하면(200, `orderId` 없음) 품절로 센다
4. `MAX_WAIT_SEC`(기본 360초) 동안 입장 못 하면 포기로 세고 대기열에서 나간다
5. 프론트와 같게 주문 뒤 입장을 반납하지 않는다

기준(첫 값): 주문 생성 실패율 1% 미만, 줄 서기 P95 0.3초, 주문 생성·확정 P95 0.5초. 측정하며 조정한다.

## 결과 기록

### 2026-12-24 S1 첫 측정 (1000명, 재고 100, 한도 2, dev `9c3219e`)

| 지표 | 결과 |
| --- | --- |
| 정합성 | 초과 판매 0, 재고 합계 일치, 한도 초과 0, 중복 주문 0 |
| 로그인 | **1000명 중 791명 503** — DB 커넥션 풀 고갈(`active=10, waiting=93`, 3초 대기 초과) |
| 줄 서기 P95 / 주문 생성 P95 / 확정 P95 | 2.12초 / 2.22초 / 1.09초 (로그인 몰림과 겹쳐 오염됨) |
| 결과 | 확보·확정 100, 품절 100, 포기 9 |
| 입장 대기 | 중간값 2분 32초, P90 5분 3초 |

발견한 것

1. 로그인이 읽기 전용 트랜잭션 안에서 BCrypt 비교까지 해 커넥션을 오래 쥔다 → 로그인이 몰리면 풀(10개)이 고갈돼 503. (#117에서 수정)
2. 주문을 마쳐도 입장 슬롯을 반납하지 않아 입장 유효 시간(5분) 동안 묶인다 → 두 번째 100명은 5분 기다려 품절을 봤다. 반납 시점 정책 결정 필요.
