# 트랜잭션과 동시성

- MySQL을 재고/주문/대기/배정/한도의 정합성 기준으로 사용한다. Redis만으로 확정 상태를 판단하지 않는다.
- 모든 재고 수량 및 한도 수량은 음수 금지. total_stock = available_stock + hold_stock + confirmed_stock + pending_stock.
- 사용자별 상품 한도: confirmed_quantity + held_quantity + waiting_quantity <= purchase_limit.
- 재고 이동과 inventory_histories 기록, 관련 상태/한도 변경은 동일 비즈니스 트랜잭션으로 처리한다. 이력 movement_key 중복 방지.
- 상품별 순번은 inventories.next_waitlist_sequence를 원자적으로 확보한다. MAX+1 금지. 롤백 시 번호 공백 여부는 정책에 따르며 중복은 금지.
- 주문/대기 멱등 키의 범위와 요청 내용 불일치 처리 방식을 합의한다. DB UNIQUE와 서비스 검증을 함께 사용한다.
- 신규 구매가 기존 대기자 우선 재고를 선점하지 않도록 재고 반환 및 배정의 경쟁을 제어한다.
- SELECT FOR UPDATE 및 조건부 UPDATE는 실제 트랜잭션 내부에서 사용하고 영향 행 수를 검증한다.
- 상태 전이는 허용된 이전 상태 및 만료 시각을 조건으로 검증한다. 확정/취소/만료 경쟁에서 한 번만 성공하도록 설계한다.
- 스케줄러는 도메인 Service 호출. 재실행/서버 재시작/다중 실행 상황에서도 중복 반환·배정 금지.
- 외부 네트워크 호출을 DB 락 보유 중 실행하지 않는다. 알림 DB 저장과 외부 전송의 트랜잭션 경계는 별도 결정.
- @Transactional은 Spring 프록시 경계를 고려한다. self-invocation, 예외 삼키기, 무분별한 REQUIRES_NEW 금지.
- 교차 도메인 순환 의존성이 생기면 공동 합의 후 Facade/Application Service로 조율한다.

## 락 획득 순서 (2026-12-21 A/B 합의)

- 테이블 간 잠금 순서:
  inventories → products → user_product_quotas
  → orders/order_items → waitlists → stock_allocations

- 같은 테이블 안에서는 키 오름차순: inventories는 product_id, quotas는 (product_id, user_id), orders는 order_id, waitlists는 queue_sequence, stock_allocations는 allocation_id.
- 역방향 획득 금지, 중간 단계 건너뛰기는 허용한다. 이미 잡은 행은 순서와 무관하게 다시 UPDATE할 수 있다.
- 재고·한도·대기·배정을 변경하는 트랜잭션은 해당 상품의 inventories 행 락을 가장 먼저 획득한다. (상품 단위 직렬화)
- 락 획득 후에도 조건부 UPDATE로 상태·수량을 다시 검증하고 영향 행 수를 확인한다.
- 예외: 대기·배정 변경(대기 취소·수량 감소, 배정 생성·확정·거절·만료)은 inventories 잠금 후 처리 대상 행(waitlists, stock_allocations)을 `FOR UPDATE`로 먼저 다시 읽어 최신 상태를 검증한 뒤 한도를 변경한다. (inventories → waitlists/stock_allocations → user_product_quotas. 대기는 #29, 배정까지 확장은 2026-12-22 회의록 합의 #35)
  - 이유: REPEATABLE READ에서 일반 SELECT는 트랜잭션의 첫 스냅샷을 계속 보므로, 잠금을 기다리는 동안 다른 요청이 커밋한 취소·감소를 볼 수 없다. 잠금 읽기만 최신 값을 본다.
  - 교착 상태 방지 전제: 대기·배정·한도를 바꾸는 모든 트랜잭션이 같은 상품의 inventories 행을 먼저 배타적으로 잠근다. 이 전제에서 inventories 이후의 waitlists·stock_allocations·quotas 순서 변경으로 인한 교착 상태를 방지한다. 다중 상품 주문 등으로 전제가 달라지면 다시 검토한다.

### 재고 이동 중복 처리 정책 (2026-12-21 A/B 합의)

- 상위 서비스는 재고 잠금 획득 이후 최신 업무 상태를 재검증한다.
- 이미 처리된 작업이라면 후속 작업을 포함하여 전체 처리를 종료한다.
- inventory_histories의 movement_key UNIQUE 제약조건을
  중복 재고 이동에 대한 최종 방어 수단으로 유지한다.
- 중복 키 예외 발생 시 동일 트랜잭션의 변경 사항을 모두 롤백한다.

## 반환 재고와 배정 트리거 (2026-12-15 A/B 합의)

- 주문 취소·만료, 배정 거절·만료로 반환되는 재고는 available이 아니라 pending_stock으로 이동한다. 반환 재고를 신규 구매자가 선점하지 않게 하기 위함이다.
- pending_stock은 배정 로직(B)이 처리한다. 유효 대기자가 있으면 pending → hold(배정), 없거나 재배정 마감이 지나면 pending → available.
- 주문 도메인(A)은 재고를 pending으로 옮긴 뒤 Spring 이벤트 `StockReturnedEvent(productId)`를 발행한다. 주문 도메인이 배정 Service를 직접 호출하지 않는다.
- 배정 도메인(B)은 `@TransactionalEventListener(phase = AFTER_COMMIT)`로 이벤트를 받아 새 트랜잭션에서 배정을 실행한다.
- 이벤트는 메모리 내 전달이라 유실될 수 있으므로, 스케줄러가 pending_stock > 0인 상품을 주기적으로 찾아 배정을 보완한다.
- `StockReturnedEvent`는 `domain.inventory.event` 패키지에 둔다.
- 재고/한도 Service 메서드 시그니처는 A의 구현을 기준으로 확정한다. 미구현 기간에는 mock을 사용한다.
- 재고·한도 변경 메서드(A)는 `@Transactional(propagation = MANDATORY)`로 호출자 트랜잭션 안에서만 실행하고, 영향 행이 0이면 예외를 던진다. 호출하는 최상위 Service(B)에 `@Transactional`을 붙인다.

## 재고 이동 movementKey (2026-12-18 A/B 합의)

- `inventory_histories.movement_key`(UNIQUE, 최대 150자)는 재고 이동 한 건을 식별하는 멱등 키다. 같은 키로 두 번 이동하지 않는다.
- 키는 아래 형식으로 통일한다. `releasePendingStock`을 제외한 이동은 A(재고)가 내부에서 생성한다.

| 발생 상황 | 재고 이동 | movementKey | 생성 |
|---|---|---|---|
| 초기 재고 생성 | → available | `INIT:{productId}` | A |
| 초기 재고 증가 (INITIAL_STOCK_INCREASED) | → available | `INIT_UPDATE:{productId}:{UUID}` | A |
| 초기 재고 감소 (INITIAL_STOCK_DECREASED) | available → | `INIT_UPDATE:{productId}:{UUID}` | A |
| 선착순 임시 확보 | available → hold | `ORDER_HOLD:{orderItemId}` | A |
| 구매 확정 | hold → confirmed | `ORDER_CONFIRM:{orderItemId}` | A |
| 주문 취소 | → pending | `ORDER_CANCEL:{orderItemId}` | A |
| 주문 만료 | hold → pending | `ORDER_EXPIRE:{orderItemId}` | A |
| 대기자 배정 | pending → hold | `ALLOC_HOLD:{allocationId}` | A (`holdPendingStock` 내부) |
| 배정 거절·만료 | hold → pending | `ALLOC_RETURN:{allocationId}` | A (`returnAllocationToPending` 내부) |
| 보류 재고 판매 가능 전환 | pending → available | `PENDING_RELEASE:{productId}:{operationId}` | **B** (`releasePendingStock`에 전달) |

- `PENDING_RELEASE`의 operationId는 재고 복구 작업 단위로 생성한 UUID다.
  - 새로운 복구 작업이면 새 키, 같은 작업의 재시도면 기존 키를 재사용한다.
  - 재고 잠금(`lockByProductId`)을 획득한 뒤 pending 수량과 배정 가능 여부를 다시 확인하고 호출한다.
  - 스케줄러는 실행마다 이전 수량을 재사용하지 않고, 재고를 다시 잠근 후 현재 처리할 수량을 계산한다.
- 초기 재고 수정은 판매 시작 전에만 허용한다.
- INIT_UPDATE의 UUID는 재고 변경 작업마다 새로 생성한다.
- 변경 전후 수량의 차이를 절댓값으로 기록한다.
- 동일 수량 요청은 재고 변경 및 이동 이력을 생성하지 않는다.
- 재고 이동, 이력 저장, 중복 키 제약 처리는 A(재고)가 담당한다.

## 대기 신청 호출 순서 (2026-12-18 A/B 합의)

1. `inventoryService.lockByProductId(productId)` — 상품 재고 행 잠금 (A)
2. 대기 신청 가능 여부·멱등성 검증 — 수량 변경 전 (B)
   - 멱등 재요청이면 기간과 무관하게 기존 결과를 재응답하고 끝낸다.
   - `productService.getEventIdForShare(productId)`(상품 공유 잠금, A)로 eventId를 얻어 판매 기간을 검증한다. 판매 시작 전 `SALE_NOT_STARTED`, 종료 후 `SALE_ENDED`(409). 시작 시각 정각부터 가능, 종료 시각 정각부터 불가. (2026-12-22 A/B 합의, #31)
3. `quotaService.lockOrCreate(productId, userId)` — 한도 행 생성·잠금 (A)
4. `quotaService.addWaiting(productId, userId, quantity)` — 한도 검증 및 대기 수량 증가. 초과 시 `QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED`(409) (A)
5. `inventoryService.issueWaitlistSequence(productId)` — 대기 순번 발급 (A)
6. `waitlistMapper.insert(...)` — 대기 명단 등록 (B)

- 대기 취소·수량 감소는 `quotaService.releaseWaiting`으로 미배정 수량만 차감한다.

## 보류 재고 배정 순서 (5.5, #35)

`AllocationService.allocate(productId)`. 이벤트 리스너(AFTER_COMMIT, 새 트랜잭션)와 보완 스케줄러(1분)가 호출한다. 트랜잭션의 첫 SQL이 재고 잠금이어야 한다.

1. `inventoryService.lockByProductId(productId)` — 재고 행 잠금, pending 확인. 0이면 종료 (A)
2. `productService.getEventIdForShare(productId)` → `eventService.getEventDetail(eventId)` — 재배정 마감 확인. 마감 정각부터는 배정하지 않고 pending 전부 `releasePendingStock` (A)
3. `waitlistService.lockAllocationCandidates(productId)` — ACTIVE·미배정 수량 > 0 대기를 순번 순서로 `FOR UPDATE` (B, 대기·배정 변경 예외)
4. 미확정(RESERVED) 배정이 있는 사용자 조회. 그 사용자 몫은 보류(pending에 남김) (B, POL-ALC-009~011)
5. 대기자마다: `quotaService.moveWaitingToHeld` (A) → 대기 미배정 수량 감소 (B) → `stock_allocations` INSERT(RESERVED, 3시간) (B) → `inventoryService.holdPendingStock(productId, allocationId, qty)` (A, `ALLOC_HOLD:{allocationId}`)
6. 보류분을 빼고 남았는데 받을 대기가 없으면 `releasePendingStock` (A, `PENDING_RELEASE:{productId}:{UUID}`)

- 한 번 실행에서 같은 사용자에게는 1건만 배정한다. 같은 사용자의 뒤쪽 대기 몫은 보류한다.
- 리스너는 배정이 실패해도 예외를 밖으로 던지지 않는다(이미 커밋된 주문 취소가 실패로 응답되지 않게). 실패·이벤트 유실분은 스케줄러가 메운다.
- 배정은 리스너가 **배정 전용 스레드**(`allocationExecutor`, 2개)에 넘겨 실행한다(#80, #84). 주문 취소·배정 거절 요청은 배정을 기다리지 않고 첫 DB 연결을 바로 돌려준다. 그래서 **취소·거절 응답 직후에는 배정이 아직 끝나지 않았을 수 있다.** 같은 상품은 큐에서 합치고, 큐가 넘치면 버린다(보완 스케줄러가 메움). 테스트는 `reket.allocation.listener-async=false`로 같은 스레드에서 실행한다.
- 배정 알림의 SSE 전송도 커밋 후 **알림 전송 전용 스레드**(`notificationPushExecutor`)에서 한다(#90). 느린 연결이 배정 스레드를 붙잡지 않게 하기 위해서다. 큐가 넘치면 실시간 전송만 버리고, 알림은 DB에 남아 목록·재연결로 확인된다.

## 주문 만료 순서 (5.3, #51)

`OrderService.expire(orderId)`. 스케줄러(1분)가 `RESERVED AND expires_at <= now`(now는 Clock)로 찾아 주문마다 독립 트랜잭션으로 처리한다.

1. 상품 `product_id` 오름차순으로 재고 잠금 → 한도 잠금 → 주문 행 `FOR UPDATE` (확정·취소와 같은 순서)
2. 상태·만료 시각 재확인. RESERVED가 아니거나 만료 전이면 변경 없이 종료
3. 주문 RESERVED → EXPIRED (조건부 UPDATE)
4. 상품마다: 재고 hold → pending(`ORDER_EXPIRE:{orderItemId}`) → 한도 `releaseHeld` → `StockReturnedEvent` 발행(커밋 후 대기자 배정)

- 확정·취소·만료가 동시에 와도 잠금 후 재확인으로 하나만 성공한다. 한 상품이라도 실패하면 주문 전체를 롤백하고 다음 실행에서 다시 처리한다.

## 배정 확정·거절·만료 순서 (5.5, #39)

공통: 사전 조회(소유자·상태, 명백히 안 되면 잠금 없이 거절) → `inventoryService.lockByProductId` → 배정 행 `FOR UPDATE`로 재확인(RESERVED, `now < expires_at`) → 처리. 배정 상태 변경은 `status = 'RESERVED'` 조건부 UPDATE로 한 번만 성공한다.

| 처리 | 순서 |
|---|---|
| 확정 | `WaitlistOrderCreator.createWaitlistOrder`(A: orders·order_items, 재고 hold → confirmed, 한도 held → confirmed) → 배정 CONFIRMED → 대기 미배정 0이고 RESERVED 배정이 없으면 COMPLETED |
| 거절·만료 | 같은 사용자·상품의 다른 RESERVED 배정 `FOR UPDATE` 확인(있으면 정합성 오류, POL-ALC-016) → `inventoryService.returnAllocationToPending`(A, hold → pending, `ALLOC_RETURN:{allocationId}`) → `quotaService.releaseHeld`(A) → 배정 REJECTED/EXPIRED → 같은 사용자·상품의 진행 중 대기 `FOR UPDATE` → `quotaService.releaseWaiting` → 대기 CANCELLED(POL-ALC-015) → `StockReturnedEvent` 발행(커밋 후 다음 대기자 재배정) |

- 만료는 스케줄러(1분)가 `RESERVED AND expires_at <= now`(now는 Clock)로 찾아 배정마다 독립 트랜잭션으로 처리한다. 확정과 만료가 동시에 와도 재고 잠금 후 재확인으로 하나만 성공한다.
- `WaitlistOrderCreator` 구현은 `WaitlistOrderCreatorImpl`(A, #53). 순서: 한도 held → confirmed → orders·order_items INSERT(WAITLIST, CONFIRMED, `ALLOCATION:{allocationId}`) → 재고 hold → confirmed(`ORDER_CONFIRM:{orderItemId}`). 한도를 주문보다 먼저 바꿔 공통 순서(quotas → orders)를 지킨다.

## 재배정 마감 처리 (5.5, #41)

`AllocationService.close(productId)`. 마감 스케줄러(1분)가 "마감 시각이 지났는데 미배정 대기가 남은 상품"을 찾아 호출하고, 보류 재고만 남은 상품은 `allocate`가 마감을 확인해 같은 처리를 한다.

1. `inventoryService.lockByProductId` → 재배정 마감 확인(`getEventIdForShare` → `getEventDetail`). 마감 전이면 종료
2. 미배정 수량이 남은 진행 중 대기 `FOR UPDATE`(순번) → 대기마다 `quotaService.releaseWaiting` → CLOSED (POL-END-008)
3. 보류 재고 전부 `releasePendingStock` (POL-END-009)

- RESERVED 배정과 미배정 0인 대기(배정 처리 중)는 건드리지 않는다. 그 배정은 각자 만료 시각까지 확정할 수 있고(POL-END-007), 이후 거절·만료로 돌아온 재고는 `allocate`에서 다시 마감 처리되어 판매 가능 재고가 된다.
- 처리 후에는 조회 조건에서 빠지므로 다시 실행해도 결과가 같다. (조건 기반 멱등)
