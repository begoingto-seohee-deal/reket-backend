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

- 이미지는 `Dockerfile`로 빌드합니다 (GitHub Actions CI에서 사용).
- 운영 구성은 `docker-compose-prod.yml`을 사용합니다. 필요한 환경변수는 `.env.example`을 참고하세요.

```bash
docker compose -f docker-compose-prod.yml up -d
```

## 협업 문서

- 개발 규칙: `AGENTS.md`, `agents/` (패키지 구조, 응답/예외, 트랜잭션, 테스트, Git 컨벤션)
- DB 스키마 기준: `infra/mysql/init/01-schema.sql`
