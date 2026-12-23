-- 내 상태·순번 조회 (5.7.3). 대기 중이면 마지막 확인 시각을 갱신한다(이탈 판단용, 5.7.7).
-- KEYS[1] waiting, KEYS[2] active, KEYS[3] seen (enter.lua와 같은 키)
-- ARGV[1] userId, ARGV[2] 현재 시각(epoch ms)
-- 반환: {상태, 순번, 대기 인원, 입장 만료 시각(ms)}. 줄에도 입장 목록에도 없으면 상태가 NOT_ENTERED
local user_id, now = ARGV[1], ARGV[2]

redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)
local admitted_until = redis.call('ZSCORE', KEYS[2], user_id)
if admitted_until then
    return {'ADMITTED', '', '', admitted_until}
end

local rank = redis.call('ZRANK', KEYS[1], user_id)
if not rank then
    return {'NOT_ENTERED', '', '', ''}
end
-- XX: 이미 있는 항목만 갱신한다. 키가 만료된 뒤 TTL 없는 키가 새로 생기지 않게
redis.call('ZADD', KEYS[3], 'XX', now, user_id)
return {'WAITING', tostring(rank + 1), tostring(redis.call('ZCARD', KEYS[1])), ''}
