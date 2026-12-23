# 백엔드 컨벤션

## 구조
- 기본 패키지: `com.goingon.reketbackend` (src/main/java/com/goingon/reketbackend)

```
com.goingon.reketbackend
├── ReketBackendApplication.java     # JVM 기본 타임존 Asia/Seoul 설정
├── domain
│   └── {도메인}                      # user, category, store, event, product, inventory, quota, order, waitlist, allocation, notification, admission, ai
│       ├── controller                # {Domain}Controller
│       ├── service                   # {Domain}Service(인터페이스) + {Domain}ServiceImpl(구현체) 같은 패키지
│       ├── mapper                    # {Domain}Mapper (@Mapper 인터페이스)
│       ├── entity
│       ├── dto/request
│       ├── dto/response
│       └── exception                 # {Domain}ErrorCode (enum implements ErrorCode)
├── global
│   ├── config                        # 공통 설정 (TimeConfig: Clock 빈, SchedulingConfig: @EnableScheduling, 테스트에서는 끔)
│   ├── exception                     # ErrorCode, CommonErrorCode, BusinessException, ErrorResponse, GlobalExceptionHandler
│   ├── response                      # ApiResponse, PageResponse
│   ├── time                          # 서버 기준 시각 API (GET /api/v1/time, Clock 기준, 화면 표시용)
│   └── security                      # SecurityConfig, 인증/인가 실패 응답 처리, jwt(JwtProvider, JwtAuthenticationFilter)
└── application
    └── facade                        # 다중 도메인 조율 (합의 후 추가). 예: OrderEntryFacade(입장 확인 → 주문 생성)
```

- Facade 규칙 (2026-12-23 합의): 트랜잭션을 열지 않는다(각 Service가 자기 트랜잭션). 비즈니스 로직 없이 호출 순서만 조율한다. 앞 단계가 실패하면 다음 Service를 부르지 않는다. 컨트롤러는 그 API에서 Facade만 부른다. 새 Facade는 합의 후 추가한다.

- Mapper XML: `src/main/resources/mapper/{도메인}/{Domain}Mapper.xml`. namespace는 `com.goingon.reketbackend.domain.{도메인}.mapper.{Domain}Mapper`.
- 도메인 전용 scheduler/batch는 해당 도메인 하위에 둔다. 도메인 이벤트와 리스너도 해당 도메인의 `event` 패키지에 둔다. (예: inventory/event/StockReturnedEvent, allocation/event/StockReturnedEventListener)
- global은 domain을 import하지 않는다 (의존 방향: domain → global).
- Java infra 패키지는 초기에는 사용하지 않는다. 레포지토리 루트 infra/mysql/init은 유지한다.

## Java / Spring
- Service 인터페이스와 ServiceImpl 분리. 구현체에 @Service, 생성자 주입(@RequiredArgsConstructor), final 필드 사용. 필드 @Autowired 금지.
- 클래스 전체 @Setter, @Data 지양. Entity는 의미 있는 상태 변경 메서드 사용. MyBatis 생성 키/매핑에 필요한 제한적 setter 또는 생성자 매핑 허용.
- DTO는 가급적 record, Request/Response 분리. Entity 직접 반환 및 비밀번호 해시 노출 금지.
- Controller는 HTTP 처리와 검증, Service는 비즈니스 로직, Mapper는 SQL 접근. @Valid 사용.
- REST /api/v1 기준, JSON camelCase, DB snake_case 및 복수형 테이블. 실제 API 명세 우선.
- 비밀번호는 PasswordEncoder로 해싱. 요청의 사용자 ID를 인증 주체 대신 신뢰하지 않는다. 소유권 검증 필수.

## 현재 사용자 (인증)
- 컨트롤러 파라미터로 `@AuthenticationPrincipal Long userId`를 받아 Service에 넘긴다. Service는 SecurityContext를 직접 읽지 않는다.
- principal은 JWT subject의 userId다. 필터는 DB를 조회하지 않는다. 회원 탈퇴 시 그 사용자의 모든 Access 토큰을 Redis(`blacklist:user:{userId}`, TTL = Access 유효 기간)로 막으므로 탈퇴 후 요청은 필터에서 401이 된다(#77). 다만 DB에서 직접 탈퇴 처리한 경우 등은 토큰이 만료 전까지 통과할 수 있으니, 사용자 존재가 중요한 기능은 Service에서 확인한다.
- 토큰의 사용자가 없거나 탈퇴했으면 404가 아니라 401 `UNAUTHORIZED`(CommonErrorCode)로 응답한다. 프론트가 401 공통 처리로 재로그인시키도록 하기 위함이다.
- 권한(role)은 없다. 판매자 권한은 `stores.user_id == userId` 소유권으로 검증한다.
- 컨트롤러 테스트에서는 `JwtProvider.createAccessToken(userId)`로 만든 토큰을 `Authorization: Bearer`로 보낸다.
- Refresh 토큰은 무작위 문자열이며 Redis에 `refresh:{SHA-256 해시} = userId`(TTL 7일)로 저장한다(`RefreshTokenStore`). 재발급 시 꺼내면서 삭제(rotation, GETDEL)하고 새로 발급한다. 로그인마다 별도 토큰(기기별 다중 로그인), 로그아웃은 그 토큰만 삭제한다.
- 로그아웃 시 요청의 Access 토큰 ID(jti)를 Redis 블랙리스트 `blacklist:access:{jti}`(TTL = 남은 유효 시간)에 올리고, JWT 필터가 요청마다 확인해 즉시 401로 막는다(`AccessTokenBlacklist`). jti가 없는 토큰은 거부한다.
- Refresh 토큰 전달은 현재 JSON 본문이며 HttpOnly 쿠키 전환 시 `AuthController` 입출력만 바꾼다.
- Redis 장애로 블랙리스트·Refresh 토큰을 확인할 수 없으면 통과시키지 않고 503 `SERVICE_UNAVAILABLE`로 응답한다(토큰 문제인 401과 구분). 공개 API는 인증 없이 그대로 동작한다. 저장소 연결 실패(`DataAccessResourceFailureException`, `QueryTimeoutException`, 트랜잭션 시작 시 DB 연결 실패인 `CannotCreateTransactionException`)는 `GlobalExceptionHandler`가 503으로 처리한다. 장애 시 빨리 실패하도록 DB 연결 대기 3초(Hikari `connection-timeout`), Redis 연결·명령 대기 2초로 둔다(`application.yml`, k6로 조정).

### 인증 방식 선택: JWT + Redis 블랙리스트 vs 세션 (2026-12-21 기록)

| | 세션 (서버 저장) | **JWT + Refresh(Redis) + 블랙리스트 (채택)** |
|---|---|---|
| 요청마다 검증 | 세션 저장소 조회 | 서명·만료 계산 + 블랙리스트 Redis `EXISTS` 1회 (DB 조회 없음) |
| 서버 저장량 | 로그인한 모든 사용자 | Refresh 토큰(로그인마다) + 로그아웃한 Access만 남은 시간 동안 |
| 즉시 로그아웃 | 세션 삭제로 즉시 | Refresh 삭제 + Access 블랙리스트로 즉시 |
| 서버 확장(여러 대) | 세션 공유 저장소 필요 | 토큰 자체로 검증, Redis만 공유 |
| 저장소 장애 시 | 전체 인증 불가 | 블랙리스트 확인 불가 → 보호 API 503, 공개 API는 정상 |
| 프론트 | 쿠키 자동 전송 | 토큰 보관·재발급 흐름 필요 |

- 채택 이유: 선착순 트래픽에서 요청마다 DB를 조회하지 않고, 서버를 늘려도 인증 상태 공유가 단순하다. 단점이던 "발급한 Access를 취소할 수 없음"은 짧은 Access(30분) + 로그아웃 토큰만 저장하는 블랙리스트로 보완했다. 세션으로 바꾸면 블랙리스트가 필요 없지만 모든 요청이 저장소에 의존한다.
- 다시 검토할 때: k6 부하 테스트에서 블랙리스트 조회 비용이 문제가 되거나, 즉시 강제 로그아웃(전체 기기)이 자주 필요해질 때.

## 응답 / 예외
- 성공: {"success":true,"data":...}; 생성 201, 일반 조회/수정 200. 본문 없는 응답 정책은 API 명세 합의.
- 페이지 응답: content, page(1부터), size, totalElements, totalPages, hasNext. page>=1, size>=1 및 상한 검증.
- 실패: {"success":false,"code":"USER_NOT_FOUND","message":"..."}.
- ErrorCode 인터페이스: String getCode(), String getMessage(), HttpStatus getHttpStatus(). 도메인별 enum 구현, getCode()는 name().
- 일반 비즈니스 실패는 BusinessException(ErrorCode). 개별 Exception은 별도 처리/복구가 필요한 경우에만 추가.
- 공통 실패 코드는 CommonErrorCode(INVALID_INPUT, UNAUTHORIZED, FORBIDDEN, INTERNAL_SERVER_ERROR). @Valid 실패는 400 INVALID_INPUT, message는 "필드: 메시지"(첫 번째 필드 에러). 보안 필터 단계의 401/403은 global/security의 JsonAuthenticationEntryPoint/JsonAccessDeniedHandler가 같은 형식으로 응답.
- GlobalExceptionHandler에서 상태 코드와 안전한 응답 처리. Validation, 인증/인가 필터 실패, 예상 외 예외도 동일 형식 유지(필터는 별도 handler 필요). 내부 SQL/stack trace 노출 금지.

## MyBatis / 설정
- @Mapper, 복수 파라미터 @Param 명시. XML namespace는 인터페이스 전체 경로, id는 메서드 이름.
- 기본 #{param} 바인딩. ${}는 사용자 입력 금지, 불가피한 동적 식별자는 허용 목록 사용.
- mapper-locations: classpath:mapper/**/*.xml, map-underscore-to-camel-case: true. 별칭 사용은 실제 설정 및 중복 여부 확인.
- 목록 조회는 명시적 정렬과 안정적 보조 키. COUNT 조건과 목록 필터 일치.
- schema 기준 infra/mysql/init/01-schema.sql. 변경 승인 후 초기 SQL과 기존 DB 변경 SQL 함께 관리. Flyway 미사용 초기 기준.
- application.yml 공통, dev/prod 분리. dev는 로컬 Spring Boot + Docker MySQL/Redis. 비밀값은 환경변수 참조.

## 시간
- 모든 시각은 Asia/Seoul(KST) 기준. MySQL 서버(`--default-time-zone=+09:00`), JDBC(`serverTimezone=Asia/Seoul`), JVM(main의 TimeZone.setDefault, Gradle test/Docker의 user.timezone), Jackson(`spring.jackson.time-zone`)을 모두 일치시켜 두었다. 임의로 바꾸지 않는다.
- 현재 시각은 `LocalDateTime.now()` 대신 주입받은 `Clock`(global/config/TimeConfig)으로 구한다: `LocalDateTime.now(clock)`. 테스트에서는 `Clock.fixed`로 대체한다.
- 만료/마감 비교는 애플리케이션이 계산한 시각을 SQL 파라미터로 넘기는 방식을 기본으로 한다(DB `NOW()`와 혼용 지양).
