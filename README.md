# reket-backend

RE:KET 백엔드 서버입니다. 프로젝트 소개는 조직 README를 참고하세요.

- Java 21, Spring Boot 4, Gradle
- MyBatis, MySQL 8.4, Redis 7.4
- 시간 기준: Asia/Seoul (KST)

## 로컬 개발 환경

### 1. 환경변수 준비

```bash
cp .env.example .env
```

- `.env`는 Git에 올리지 않습니다.
- 로컬에서 이미 6379(Redis)나 3307(MySQL) 포트를 쓰고 있다면 `.env`의 `REDIS_PORT`, `DB_PORT`를 바꾸세요. 앱도 같은 값을 읽습니다.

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
