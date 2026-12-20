# REKET Backend Agent Instructions

## 프로젝트 정보

- Spring Boot 4, Java 21, Gradle
- MyBatis, MySQL 8.4, Redis 7.4
- Docker (dev: MySQL/Redis만 컨테이너, prod: app 포함)
- 기본 패키지: `com.goingon.reketbackend`
- 시간 기준: Asia/Seoul (KST). 현재 시각은 주입받은 `Clock`으로 구한다.

## 현재 진행 상태

- 인증: 회원가입·로그인·재발급·로그아웃 구현. Access 토큰(JWT, 30분) + Refresh 토큰(Redis, 7일, 기기별 다중 로그인). 공개 경로 외 요청은 유효한 Access 토큰이 없으면 401.
- 현재 사용자는 컨트롤러에서 `@AuthenticationPrincipal Long userId`로 받는다. 다른 방식을 임의로 만들지 않는다. 세부 규칙은 `agents/backend-convention.md`.

## 담당자 확인

- 작업 시작 시 담당자(A/B)를 확인한다. 기준은 `agents/domain-ownership.md`.
- `git config user.name`이 `seohee-P`이면 B(박서희)이다. A는 팀원 A가 git 사용자명을 추가한다.
- 판별되지 않으면 추측하지 말고 사용자에게 묻는다.

## 필수 참조 문서

작업 시작 전 아래 표에서 작업에 해당하는 문서를 읽는다.

| 문서 | 읽어야 할 때 |
|---|---|
| `agents/domain-ownership.md` | 항상. 담당자, 수정 가능 경로 |
| `agents/git-convention.md` | 브랜치 생성, 커밋, 이슈·PR 작성 시 |
| `agents/backend-convention.md` | 코드 작성 시 항상. 패키지 구조, 응답/예외, MyBatis, 시간 |
| `agents/daily-workflow.md` | 세션 시작 시. 로컬 계획/일지 작성 방법 |
| `agents/business-policy.md` | 주문, 재고, 대기, 배정, 한도 관련 작업 |
| `agents/transaction-policy.md` | 트랜잭션, 락, 동시성, 스케줄러 관련 작업 |
| `agents/testing-convention.md` | 테스트 작성 및 작업 완료 전 검증 |
| `agents/plan-template.md`, `agents/log-template.md` | 로컬 계획/일지 작성 시 |

로컬 계획/일지는 `agents/local/{A|B}/YYYY-MM-DD-plan.md`, `YYYY-MM-DD-log.md`에 있다. 같은 날짜 파일이 있으면 먼저 읽고 이어서 작성한다.

## 빌드 / 실행 명령

```bash
docker compose -f docker-compose-dev.yml up -d   # 로컬 MySQL, Redis
./gradlew bootRun                                # 앱 실행 (.env 필요, .env.example 참고)
./gradlew compileJava                            # 컴파일 확인
./gradlew test                                   # 테스트 (Testcontainers, Docker 필요)
./gradlew build                                  # 전체 빌드
```

## 작업 범위 규칙

1. 현재 작업의 담당자와 수정 허용 범위를 확인한다.
2. 담당자가 불명확하면 임의로 판단하지 않고 사용자에게 묻는다.
3. 다른 담당자의 도메인 코드는 임의로 수정하지 않는다.
4. 다른 도메인의 Mapper를 직접 호출하지 않는다.
5. 다른 도메인과 연동할 때는 합의한 Service 인터페이스를 사용한다.
6. 공통 인터페이스, DB 스키마, API 응답 형식을 임의로 변경하지 않는다.
7. 수정 범위를 벗어나는 작업이 필요하면 먼저 사용자에게 보고한다.
8. 요청받지 않은 리팩토링을 하지 않는다.

## 코드 작성 규칙

1. Service 인터페이스와 ServiceImpl 구현체를 분리한다.
2. 생성자 주입과 final 필드를 사용한다.
3. 필드 주입(@Autowired)을 사용하지 않는다.
4. 클래스 전체에 @Setter, @Data 사용을 지양한다.
5. Entity의 상태 변경은 의미 있는 메서드로 표현한다.
6. Entity를 Controller 응답으로 직접 반환하지 않는다.
7. Request DTO와 Response DTO를 분리한다.
8. DTO는 특별한 사유가 없다면 record를 사용한다.
9. 도메인별 ErrorCode Enum을 사용한다.
10. 일반적인 비즈니스 예외는 BusinessException을 사용한다.
11. 공통 성공 응답은 ApiResponse를 사용한다.
12. Controller에 비즈니스 로직을 작성하지 않는다.
13. MyBatis SQL 파라미터는 기본적으로 #{}를 사용한다.
14. 민감정보를 소스 코드에 하드코딩하지 않는다.
15. `LocalDateTime.now()`를 직접 호출하지 않고 주입받은 `Clock`을 사용한다.
16. 코드 포맷은 루트의 `.editorconfig`를 따른다 (4칸 스페이스, yml 2칸, LF, 파일 끝 개행).

세부 규칙은 `agents/backend-convention.md`를 따른다.

## 검증 규칙

1. 구현 전 관련 코드와 명세를 확인한다.
2. 정상 케이스뿐 아니라 실패 케이스도 검증한다.
3. 재고, 주문, 대기, 배정은 동시성 테스트를 고려한다.
4. 테스트 실패를 숨기기 위해 테스트 코드를 삭제하지 않는다.
5. 작업 완료 후 변경된 파일과 테스트 결과를 보고한다.
6. 실제 실행하지 않은 테스트를 성공했다고 보고하지 않는다.

## Git 규칙

- main, dev 브랜치에서 직접 작업하지 않는다. (예외: 초기 뼈대 세팅 커밋)
- 작업 브랜치는 `dev`에서 생성하고 `dev`로 PR한다. 형식은 `agents/git-convention.md`를 따른다.
- 이슈·PR은 `.github`의 템플릿으로 작성한다. 이슈 제목은 `[타입] 작업 내용`, PR 제목은 커밋 형식(`타입: 제목`)을 따르고 Squash and merge로 병합한다. 세부 규칙은 `agents/git-convention.md`를 따른다.
- 커밋 메시지, PR 제목·본문, 이슈, 리뷰 코멘트에 Co-Authored-By, "Generated with Claude Code" 등 Agent 서명을 넣지 않는다.
- 사용자 승인 없이 commit, push, merge하지 않는다.
- 다른 개발자의 변경 사항을 삭제하거나 되돌리지 않는다.

## DB 스키마 변경 규칙

- DB 스키마의 기준은 infra/mysql/init/01-schema.sql이다.
- Agent는 승인 없이 DB 스키마를 변경하지 않는다.
- 테이블, 컬럼, 인덱스 변경 시 팀원과 합의한다.
- 스키마 변경 시 01-schema.sql을 최종 상태로 수정하고, 기존 DB에 적용할 ALTER SQL을 `infra/mysql/migration/YYYYMMDD_설명.sql`에 작성한다.
- ALTER SQL을 `infra/mysql/init/`에 넣지 않는다. (새 DB에서 01-schema.sql 다음에 실행되어 중복 오류가 난다)
- init 스크립트는 MySQL 볼륨이 비어 있을 때만 실행된다.
- 초기화 및 데이터 삭제 명령어(`docker compose down -v` 포함)를 임의로 실행하지 않는다.
