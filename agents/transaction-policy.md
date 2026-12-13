# 트랜잭션과 동시성

- MySQL을 재고/주문/대기/배정/한도의 정합성 기준으로 사용한다. Redis만으로 확정 상태를 판단하지 않는다.
- 모든 재고 수량 및 한도 수량은 음수 금지. total_stock = available_stock + hold_stock + confirmed_stock + pending_stock.
- 사용자별 상품 한도: confirmed_quantity + held_quantity + waiting_quantity <= purchase_limit.
- 재고 이동과 inventory_histories 기록, 관련 상태/한도 변경은 동일 비즈니스 트랜잭션으로 처리한다. 이력 movement_key 중복 방지.
- 상품별 순번은 inventories.next_waitlist_sequence를 원자적으로 확보한다. MAX+1 금지. 롤백 시 번호 공백 여부는 정책에 따르며 중복은 금지.
- 주문/대기 멱등 키의 범위와 요청 내용 불일치 처리 방식을 합의한다. DB UNIQUE와 서비스 검증을 함께 사용한다.
- 신규 구매가 기존 대기자 우선 재고를 선점하지 않도록 재고 반환 및 배정의 경쟁을 제어한다.
- 여러 상품을 잠글 때 product_id 오름차순. 테이블 간 락 획득 순서(inventory/quota/order/waitlist/allocation)는 팀 공통 계약으로 확정 후 동일하게 사용한다. 임의 순서로 구현 금지.
- SELECT FOR UPDATE 및 조건부 UPDATE는 실제 트랜잭션 내부에서 사용하고 영향 행 수를 검증한다.
- 상태 전이는 허용된 이전 상태 및 만료 시각을 조건으로 검증한다. 확정/취소/만료 경쟁에서 한 번만 성공하도록 설계한다.
- 스케줄러는 도메인 Service 호출. 재실행/서버 재시작/다중 실행 상황에서도 중복 반환·배정 금지.
- 외부 네트워크 호출을 DB 락 보유 중 실행하지 않는다. 알림 DB 저장과 외부 전송의 트랜잭션 경계는 별도 결정.
- @Transactional은 Spring 프록시 경계를 고려한다. self-invocation, 예외 삼키기, 무분별한 REQUIRES_NEW 금지.
- 교차 도메인 순환 의존성이 생기면 공동 합의 후 Facade/Application Service로 조율한다.
