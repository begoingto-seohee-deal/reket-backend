-- 부하 테스트 뒤 정합성 확인 (#116). load-test/lt.sh verify로 실행한다.
-- k6는 성능만 재고 정합성은 여기서 본다. (agents/testing-convention.md)

-- 1) 재고 합계: 판매 가능 + 확보(보류) + 확정 + 배정 보류 = 총 재고 (sum_ok = 1)
SELECT p.product_id, p.name, i.total_stock, i.available_stock, i.hold_stock, i.confirmed_stock, i.pending_stock,
       (i.available_stock + i.hold_stock + i.confirmed_stock + i.pending_stock = i.total_stock) AS sum_ok
FROM inventories i
JOIN products p USING (product_id);

-- 2) 초과 판매: 확정·확보 중인 주문 수량 합이 총 재고를 넘지 않고(no_oversell = 1), 재고 표와 맞는지(matches = 1)
SELECT oi.product_id,
       SUM(CASE WHEN o.status = 'CONFIRMED' THEN oi.quantity ELSE 0 END) AS confirmed_qty,
       SUM(CASE WHEN o.status = 'RESERVED' THEN oi.quantity ELSE 0 END)  AS reserved_qty,
       i.total_stock,
       SUM(CASE WHEN o.status IN ('CONFIRMED', 'RESERVED') THEN oi.quantity ELSE 0 END) <= i.total_stock AS no_oversell,
       SUM(CASE WHEN o.status = 'CONFIRMED' THEN oi.quantity ELSE 0 END) = i.confirmed_stock AS matches
FROM orders o
JOIN order_items oi USING (order_id)
JOIN inventories i ON i.product_id = oi.product_id
GROUP BY oi.product_id, i.total_stock, i.confirmed_stock;

-- 3) 1인 구매 한도를 넘은 사용자 수 (0이어야 한다)
SELECT COUNT(*) AS over_limit_users
FROM (
    SELECT o.user_id, oi.product_id, SUM(oi.quantity) AS quantity, p.purchase_limit
    FROM orders o
    JOIN order_items oi USING (order_id)
    JOIN products p ON p.product_id = oi.product_id
    WHERE o.status IN ('CONFIRMED', 'RESERVED')
    GROUP BY o.user_id, oi.product_id, p.purchase_limit
    HAVING quantity > p.purchase_limit
) over_limit;

-- 4) 같은 사용자의 중복 주문(멱등 키가 달라 생긴 것 포함) 확인용: 주문 2건 이상인 사용자 수
SELECT COUNT(*) AS users_with_multiple_orders
FROM (SELECT user_id FROM orders GROUP BY user_id HAVING COUNT(*) > 1) multi;

-- 5) 주문 상태별 건수
SELECT status, order_type, COUNT(*) AS orders
FROM orders
GROUP BY status, order_type;
