-- notifications에 같은 배정·같은 종류 알림 중복 저장 방지 UNIQUE 추가 (5.6.5, #66, 회의록 2026-12-23)
-- 이미 만들어진 로컬 DB에 한 번 실행한다. 새 DB는 01-schema.sql에 반영되어 있어 실행하지 않는다.
-- allocation_id가 NULL인 알림(배정과 무관한 알림)은 UNIQUE에 걸리지 않아 여러 건 저장할 수 있다.
-- 적용 전 중복 행이 있으면 실패하므로 먼저 확인한다 (0건이어야 한다):
--   SELECT allocation_id, type, COUNT(*) FROM notifications
--   WHERE allocation_id IS NOT NULL GROUP BY allocation_id, type HAVING COUNT(*) > 1;

SET NAMES utf8mb4;

ALTER TABLE notifications
    ADD CONSTRAINT uk_notifications_allocation_type UNIQUE (allocation_id, type);
