# 담당자와 파일 소유권

| 영역 | 담당 |
|---|---|
| event, product, order, inventory, quota | A (강예정) |
| user, category, store, waitlist, allocation, notification | B (박서희) |
| ai (판매자용 AI. `AiTextClient`는 공통으로 쓰고, 기능별 Service는 만든 사람이 담당) | A |
| admission (접속 대기열, 12/23 합의로 도입) | B |
| global, application, 설정, build.gradle, DB 스키마, 공통 문서 | 공통 |

- Java 도메인, 해당 resources/mapper XML, 테스트 코드에 동일한 담당 규칙 적용.
- 작업 시작 전 담당자, WBS/이슈, 허용 경로, 의존 인터페이스 확인.
- 다른 담당자 코드는 읽기 가능, 수정은 승인 후 진행. 공통 파일도 승인 필요.
- 다른 도메인 Mapper 직접 호출 금지. 합의된 Service 계약을 사용한다. 미구현 계약은 상대 담당자에게 요청하고 테스트에서는 mock 사용 가능.
- 인터페이스/응답/스키마를 임의 변경하지 않는다. 변경 필요 시 이유, 파일, 기존 호출자 영향, 제안 시그니처를 기록한다.
- main/dev 직접 작업 금지. 브랜치/커밋 형식과 PR 규칙은 agents/git-convention.md를 따른다.
- 동일 컴퓨터 병렬 Agent는 필요 시 git worktree로 격리. 각자 PC에서는 브랜치 분리로 시작.
- 승인 없이 다른 개발자의 수정 삭제, reset --hard, 강제 push 금지.
