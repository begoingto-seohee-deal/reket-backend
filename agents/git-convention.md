# Git 컨벤션

## 커밋

### 기본 형식
`타입: 제목` (예: `feat: 대기 신청 API 구현`)

### 유형 목록
- `feat`: 새로운 기능 추가
- `fix`: 버그 수정
- `refactor`: 코드 리팩토링 (기능 변경 없음)
- `perf`: 성능 개선 및 쿼리 최적화
- `style`: 코드 포맷팅, 오타 수정 (비즈니스 로직 변경 없음)
- `docs`: 문서 수정 (README, 명세서 등)
- `test`: 테스트 코드 추가 및 수정
- `build`: 빌드 설정 및 의존성 패키지 변경
- `ci`: CI/CD 설정 변경
- `chore`: 기타 사소한 작업 (환경 설정, 파일 이동 등)

### 작성 규칙
- 유형은 영문 소문자만 사용하며, 콜론(:) 뒤에는 공백 한 칸을 둔다.
- 제목은 50자 이내의 명사형(~추가, ~수정, ~구현)으로 작성하며 마침표는 붙이지 않는다.
- 이슈 트래커와 연동할 경우 본문 하단에 `Refs: #이슈번호` 또는 `Closes: #이슈번호`를 표기한다.
- Agent는 커밋 메시지, PR 제목·본문, 이슈, 리뷰 코멘트에 Co-Authored-By, "Generated with Claude Code" 등 Agent 서명을 넣지 않는다.

## 브랜치

### 브랜치 구조
- `main`: 최종 배포 및 시연 기준 브랜치 (직접 push 금지)
- `dev`: 개발 통합 브랜치 (모든 기능 브랜치의 기준 및 PR 대상)
- 작업 브랜치: `feat`, `fix`, `refactor`, `style`, `docs`, `test`, `chore`

### 브랜치 네이밍 규칙
`타입/이슈번호-작업내용` (이슈 미사용 시 `타입/작업내용`)

- `feat/12-order-reserve`: 선착순 재고 임시 확보 기능 구현
- `fix/24-waitlist-rank`: 부분 배정 시 대기 순번 오류 수정
- `refactor/30-order-query`: 주문 조회 MyBatis 쿼리 최적화
- `chore/1-init-project`: 초기 프로젝트 및 Docker 환경 구성

### 작성 및 병합 규칙
- 브랜치명은 영문 소문자와 하이픈(`-`)만 사용한다. (한글, 공백, `_` 금지)
- 작업 시작 전 `dev` 브랜치를 최신화(`pull`)한 뒤 새 브랜치를 생성한다.
- 작업 완료 후 `dev`으로 PR을 생성해 상대방 확인 후 Merge한다.
- Merge가 완료된 작업 브랜치는 삭제한다.

## 이슈

- 이슈는 `.github/ISSUE_TEMPLATE/`의 템플릿(Feature, Bug)으로 작성한다.
- 제목 형식: `[타입] 작업 내용` (타입은 커밋 유형의 대문자. 예: `[FEAT] 선착순 재고 임시 확보 API 구현`)
- 담당자는 Assignees로 지정하고, 라벨은 커밋 유형에 맞춘다. (`feature`, `bug`, `refactor`, `chore`, `test`, `docs`)

## PR

- PR 본문은 `.github/pull_request_template.md`의 모든 항목을 채워 작성한다. 해당 없는 항목은 "해당 없음"으로 적는다.
- 제목 형식: `타입: 제목` (커밋 메시지 형식과 동일. Squash merge 시 PR 제목이 커밋 메시지가 된다. 예: `feat: 대기 신청 API 구현`)
- 관련 이슈가 있으면 `Closes #이슈번호`를 적는다.
- Agent가 `gh` CLI로 이슈·PR을 만들 때는 템플릿이 자동 적용되지 않으므로, 템플릿 파일을 읽고 같은 구조로 본문을 작성한다.
- 기본 병합 방식은 Squash and merge로 한다.
