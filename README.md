# RE:KET Backend

**여러 상품을 한 번에 주문하는 선착순 판매 서비스의 백엔드입니다.** 재고보다 많이 팔리지 않게 막고, 취소되거나 만료된 재고는 먼저 기다린 사람에게 자동으로 다시 배정합니다. 판매자는 이벤트 소개글 초안을 AI로 만들 수 있습니다.

- 서비스: https://reket.click
- 프로젝트 소개: 조직 README

| 구분 | 기술 |
|---|---|
| 언어·프레임워크 | Java 21, Spring Boot 4, Spring Security(JWT), MyBatis |
| 저장소 | MySQL 8.4, Redis 7.4 |
| AI | OpenAI Responses API(SSAFY GMS 경유), `gpt-6-luna` |
| 테스트 | JUnit 5, Testcontainers, k6 |
| 배포 | Docker Compose, GitHub Actions, AWS Lightsail |

시간 기준은 Asia/Seoul(KST)입니다.

## 주문이 처리되는 흐름

```mermaid
flowchart TD
    A["구매하기"] --> B["접속 대기열<br/>이벤트당 동시 입장 100명"]
    B --> C["주문: 재고와 구매 한도 안에서 확보"]
    C -->|"하나라도 확보"| D["10분 임시 확보"]
    C -->|"전부 품절"| W["상품별 대기 신청"]
    D -->|"구매 확정"| E["판매 완료"]
    D -->|"취소·만료"| F["재고 반환"]
    E -->|"기한 안에 취소"| F
    F -->|"대기자 있음"| G["먼저 신청한 사람에게 배정<br/>3시간 확보"]
    F -->|"대기자 없음"| H["판매 기간 중이면 다시 판매"]
    W -. "순서대로" .-> G
    G -->|"구매 확정"| E
    G -->|"거절·만료"| F
```

- 5개를 요청했는데 3개만 남았으면 3개를 확보하고, 못 산 수량은 이유와 함께 알려 줍니다. 부족한 수량은 대기 신청할 수 있습니다.
- 접속 대기열은 `ADMISSION_ENABLED`로 켜고 끕니다.

## 시스템 구성

```mermaid
flowchart LR
    U["브라우저"] -->|"HTTPS"| C["Caddy"]
    C --> N["web: Nginx + Vue"]
    N -->|"/api"| S["app: Spring Boot"]
    S --> M[("MySQL<br/>주문·재고·대기·배정")]
    S --> R[("Redis<br/>접속 대기열·Refresh 토큰<br/>로그아웃·탈퇴 토큰 차단<br/>AI 하루 사용 횟수")]
    S -->|"소개글 초안 요청"| O["SSAFY GMS<br/>OpenAI 모델"]
```

## 핵심 문제와 해결

| 문제 | 해결 |
|---|---|
| 동시에 주문하면 재고보다 많이 팔린다 | 재고 행을 먼저 잠그고(`SELECT ... FOR UPDATE`), 남은 수량을 조건으로 한 번 더 확인하며 차감 |
| 여러 상품을 동시에 잠그면 서로 기다리다 멈춘다 | 항상 상품 번호가 작은 것부터, 모든 기능이 재고 → 한도 → 주문 순서로 잠금 |
| 주문 중간에 실패하면 재고만 줄어든다 | 재고·한도·주문·이력을 한 트랜잭션으로 처리해 모두 되돌림 |
| 같은 주문 요청이 두 번 온다 | `Idempotency-Key`와 UNIQUE 제약으로 처음 주문을 그대로 응답 |
| 취소된 재고를 새 구매자가 가로챈다 | 취소 수량을 보류 재고로 옮긴 뒤 대기 순번대로 배정. 배정을 놓쳐도 스케줄러가 1분마다 보완 |
| 배정된 것을 늦게 알면 3시간 기한을 놓친다 | 배정 알림을 실시간(SSE)으로 전송. 연결이 끊겨도 다시 연결하면 놓친 알림부터 전송 |
| 판매 시작 순간 주문이 몰린다 | Redis 접속 대기열로 순서대로 입장 |
| 재고 숫자가 실제 주문과 어긋나도 재고 표만 보면 모른다 | 매시간 재고·한도를 주문·배정·대기와 비교하는 배치가 어긋난 것을 찾아 로그로 알림 |
| AI가 판매 숫자를 틀리게 말할 수 있다 | 판매율·금액은 서버가 계산해 넘기고 AI는 설명만 담당. 구매자 정보는 보내지 않음 |
| AI 소개글 생성이 느리거나 실패하면 다른 기능까지 영향을 받는다 | 트랜잭션 밖에서 호출하고 초안만 응답. 저장은 기존 이벤트 API가 하므로 AI가 멈춰도 등록·수정은 정상 |

락 순서와 트랜잭션 범위는 [`agents/transaction-policy.md`](agents/transaction-policy.md), 상세 정책은 [`agents/business-policy.md`](agents/business-policy.md)에 있습니다.

## 검증 결과

| 확인한 것 | 결과 | 근거 |
|---|---|---|
| 재고 10개에 서로 다른 100명이 동시에 주문 | 잠금이 없으면 100개 판매, 현재 코드는 **정확히 10개** | [#111](https://github.com/begoingto-seohee-deal/reket-backend/pull/111) |
| 재고 차감 방식 3가지 비교 | 속도는 락의 종류보다 **재고 행을 잡고 있는 시간**이 결정 | [#114](https://github.com/begoingto-seohee-deal/reket-backend/pull/114) |
| 품절이면 한도 확인을 생략 (재고 100개, 1,000명 동시 주문) | 모두 응답받는 시간 **44~61% 단축**, 초과 판매 0건 | [#119](https://github.com/begoingto-seohee-deal/reket-backend/pull/119) |
| 미리 로그인한 1,000명이 판매 시작 순간 몰림 (재고 100개, 앱 1 vCPU 제한) | 1,000명 모두 줄 서기 성공, 재고 100개 모두 확정, 초과 판매 0건 | [#123](https://github.com/begoingto-seohee-deal/reket-backend/pull/123) |
| 재고 10개에 주문 100개인 상태를 대사 배치로 검사 | 어긋난 상품을 찾아냄. 정상 데이터는 불일치 0건 | [#122](https://github.com/begoingto-seohee-deal/reket-backend/pull/122) |

성능은 개발용 노트북에서 전후를 비교한 값이며 운영 서버의 성능이 아닙니다. 측정 조건과 제외한 회차, 남은 오류율은 각 PR에 있습니다. 부하 테스트 실행 방법은 [`load-test/README.md`](load-test/README.md)에 있습니다.

## 담당

| 담당자 | 백엔드 영역 |
|---|---|
| 강예정 | 판매 이벤트, 상품, 재고, 구매 한도, 주문, 재고·한도 대사 배치, AI 소개글 |
| 박서희 | 회원·인증, 상점, 상품 대기, 자동 재배정, 알림, 접속 대기열, 배포 |

## 로컬 개발 환경

### 1. 환경변수 준비

```bash
cp .env.example .env
```

- `.env`는 Git에 올리지 않습니다.
- 로컬에서 이미 6379(Redis)나 3307(MySQL) 포트를 쓰고 있다면 `.env`의 `REDIS_PORT`, `DB_PORT`를 바꾸세요. 앱도 같은 값을 읽습니다.
- AI 소개글과 판매 분석은 아래 세 값을 씁니다. 두 기능을 합쳐 한 사람이 하루 10번까지 쓸 수 있고, 실패한 요청도 횟수에 포함됩니다.

| 환경변수 | 필수 | 설명 |
|---|---|---|
| `OPENAI_API_KEY` | AI를 쓸 때만 | SSAFY GMS 키. 비워 두면 AI 기능만 503을 응답하고 나머지는 그대로 동작합니다 |
| `OPENAI_BASE_URL` | 선택 | 기본값 `https://gms.ssafy.io/gmsapi/api.openai.com/v1` |
| `OPENAI_MODEL` | 선택 | 기본값 `gpt-6-luna` |

주소와 모델은 기본값을 쓰려면 `.env`에서 줄을 지우세요. `OPENAI_MODEL=`처럼 비워 두면 로컬에서는 빈 값이 그대로 쓰여 AI 호출이 실패합니다.

### 2. MySQL, Redis 실행

```bash
# 실행
docker compose -f docker-compose-dev.yml up -d

# 상태 확인
docker compose -f docker-compose-dev.yml ps

# 로그 확인
docker compose -f docker-compose-dev.yml logs -f

# 종료 (데이터 유지)
docker compose -f docker-compose-dev.yml down
```

- MySQL 초기 스키마(`infra/mysql/init/*.sql`)는 **MySQL 볼륨이 비어 있을 때 한 번만** 실행됩니다.
- 스키마가 바뀌면 `infra/mysql/migration/`의 ALTER SQL을 기존 DB에 적용하세요.
- 로컬 DB를 완전히 초기화하려면 `docker compose -f docker-compose-dev.yml down -v`를 실행하세요. **로컬 데이터가 모두 삭제됩니다.**

### 3. 애플리케이션 실행

```bash
./gradlew bootRun
```

- 기본 프로파일은 `dev`이고, 루트의 `.env`를 읽습니다.
- API 문서(Swagger UI): http://localhost:8080/swagger-ui.html (dev 프로파일에서만 켜집니다)
- 헬스 체크: http://localhost:9090/actuator/health (Actuator는 관리 포트 9090에서만 열립니다, `MANAGEMENT_PORT`로 변경)
- 지표(Prometheus 형식): http://localhost:9090/actuator/prometheus, 지표 목록: http://localhost:9090/actuator/metrics

### 4. 테스트

```bash
./gradlew test    # Docker 필요 (Testcontainers로 MySQL, Redis 실행)
./gradlew build
```

- 통합 테스트는 Testcontainers로 `mysql:8.4`를 띄우고 `infra/mysql/init` 스키마를 그대로 적용합니다.

## 운영 배포

운영 서버(Lightsail `reket-prod`, https://reket.click)에 `docker-compose-prod.yml`로 caddy(HTTPS) → web(프론트) → app → MySQL·Redis를 띄웁니다. 외부에는 caddy의 80·443만 열립니다.

### 자동 배포

- `dev`에 머지되면 CI(`.github/workflows/ci.yml`)가 `build`(테스트) → `image`(GHCR push) → `deploy` 순서로 실행합니다. PR과 `main` push에서는 `build`만 돕니다.
  - 개발 중에는 `dev`만 배포합니다. 발표 전에 `image` job의 조건을 `main`으로 바꿉니다.
- `deploy`는 GitHub OIDC로 AWS 역할을 맡아 Lightsail 임시 SSH 키로 접속합니다. GitHub에 AWS 키·SSH 키를 저장하지 않습니다. (레포 Variables: `AWS_DEPLOY_ROLE_ARN`, `AWS_REGION`, `LIGHTSAIL_INSTANCE`)
- 서버 `~/reket`에 compose·Caddyfile·DB 초기 스크립트를 레포 내용으로 맞추고, `.env`의 `APP_IMAGE`를 커밋 SHA로 바꿔 app을 교체합니다. app 헬스 체크가 통과하지 않으면 로그를 남기고 실패합니다.
- 프론트(reket-frontend)는 같은 방식으로 `WEB_IMAGE`를 바꿔 web만 교체합니다.

### 서버 준비 (처음 한 번)

- 서버 `~/reket/.env`에 운영 비밀값(DB·Redis 비밀번호, `JWT_SECRET`)과 `WEB_IMAGE`, `SITE_ADDRESS`를 둡니다. 항목은 `.env.example`을 참고하고, 레포에는 올리지 않습니다.
- AI 소개글을 켜려면 같은 파일에 `OPENAI_API_KEY`를 추가하고 app을 다시 만듭니다. 주소와 모델은 바꿀 때만 넣습니다. (`docker compose -f docker-compose-prod.yml up -d app`)
- 첫 배포 후에는 DB 비밀번호를 바꾸지 않습니다. MySQL 계정은 볼륨이 처음 만들어질 때만 `.env` 값으로 만들어집니다.
- GHCR 패키지(reket-backend, reket-frontend)는 처음 push되면 비공개라 서버가 받지 못합니다. 조직 Packages에서 public으로 바꾼 뒤 실패한 deploy job을 다시 실행합니다.

### DB 스키마를 바꾸는 PR

`infra/mysql/init`은 MySQL 볼륨이 처음 만들어질 때만 실행됩니다. 스키마를 바꾸는 PR은 머지하는 순간 새 코드가 기존 운영 DB에 배포되므로 아래 순서를 지킵니다.

1. `infra/mysql/init/01-schema.sql`과 `infra/mysql/migration/날짜_내용.sql`(ALTER)을 함께 작성합니다.
2. **머지 전에** 운영 DB에 migration SQL을 실행합니다.
3. 그다음 PR을 머지합니다.

### 수동 배포·롤백

서버 `~/reket`에서 실행합니다. 롤백은 `.env`의 `APP_IMAGE`(또는 `WEB_IMAGE`)를 이전 커밋 SHA 태그로 바꾼 뒤 다시 올립니다. 서버에는 최근 7일 이미지가 남아 있습니다.

```bash
docker compose -f docker-compose-prod.yml pull
docker compose -f docker-compose-prod.yml up -d --wait
```

## 협업 문서

- 개발 규칙: `AGENTS.md`, `agents/` (패키지 구조, 응답/예외, 트랜잭션, 테스트, Git 컨벤션)
- DB 스키마 기준: `infra/mysql/init/01-schema.sql`
