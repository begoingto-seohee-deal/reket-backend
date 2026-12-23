-- 줄에서 나가기 / 입장 반납. 대기·입장·확인 시각을 한 번에 지운다. 없으면 아무것도 하지 않는다(멱등).
-- KEYS[1] waiting, KEYS[2] active, KEYS[3] seen
-- ARGV[1] userId
-- 반환: 지운 항목 수
local removed = 0
for i = 1, 3 do
    removed = removed + redis.call('ZREM', KEYS[i], ARGV[1])
end
return removed
