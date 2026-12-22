-- stock_allocations.status에 허용 값 CHECK 제약 추가 (2026-12-22 A/B 합의, 회의록 5.5 항목 6, #35)
-- 이미 만들어진 로컬 DB에 한 번 실행한다. 새 DB는 01-schema.sql에 반영되어 있어 실행하지 않는다.
-- 적용 전 허용 값 밖의 행이 있으면 실패하므로 먼저 확인한다:
--   SELECT status, COUNT(*) FROM stock_allocations GROUP BY status;

SET NAMES utf8mb4;

ALTER TABLE stock_allocations
    MODIFY COLUMN status VARCHAR(20) NOT NULL DEFAULT 'RESERVED' COMMENT 'RESERVED, CONFIRMED, REJECTED, EXPIRED, CANCELLED',
    ADD CONSTRAINT ck_allocations_status CHECK (status IN ('RESERVED', 'CONFIRMED', 'REJECTED', 'EXPIRED', 'CANCELLED'));
