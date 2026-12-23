-- 입장 처리 (5.7.4, 5.7.6, 5.7.7). 빈자리만큼 대기 줄 앞에서부터 입장시킨다.
-- 스크립트 하나라 서버가 여러 대이거나 스케줄러·줄 서기 API가 겹쳐 돌아도 최대 인원을 넘기지 않는다.
-- KEYS[1] waiting, KEYS[2] active, KEYS[3] seen (enter.lua와 같은 키)
-- ARGV[1] 현재 시각(ms), ARGV[2] 최대 입장 인원, ARGV[3] 입장 만료 시각(ms),
-- ARGV[4] 이탈 기준 시각(ms, 마지막 확인이 이 시각 이하면 이탈), ARGV[5] 한 번에 꺼내 볼 최대 인원, ARGV[6] 키 만료 시각(epoch 초)
-- 반환: {입장시킨 인원, 이탈로 뺀 인원}
local now = ARGV[1]
local max_admitted = tonumber(ARGV[2])
local admitted_until = ARGV[3]
local drop_before = tonumber(ARGV[4])
local scan_limit = tonumber(ARGV[5])
local expire_at = ARGV[6]

-- 1. 입장 만료 시각이 지난 사람을 빼서 자리를 돌려받는다 (만료 시각 정각부터 만료)
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)

-- 2. 빈자리만큼 앞에서부터 꺼낸다. 오래 확인이 없던 사람(창을 닫고 떠난 사람)은 자리를 주지 않고 줄에서 뺀다
local free = max_admitted - redis.call('ZCARD', KEYS[2])
local admitted, dropped, scanned = 0, 0, 0
while free > 0 and scanned < scan_limit do
    local popped = redis.call('ZPOPMIN', KEYS[1])
    if #popped == 0 then
        break
    end
    scanned = scanned + 1
    local user_id = popped[1]
    local seen = redis.call('ZSCORE', KEYS[3], user_id)
    redis.call('ZREM', KEYS[3], user_id)   -- 입장하든 이탈하든 더는 대기 중이 아니다
    if seen and tonumber(seen) > drop_before then
        redis.call('ZADD', KEYS[2], admitted_until, user_id)
        free = free - 1
        admitted = admitted + 1
    else
        dropped = dropped + 1
    end
end

-- 입장 목록이 처음 생기면 TTL이 없으므로 다른 키와 같은 시각에 지워지게 한다
if admitted > 0 then
    redis.call('EXPIREAT', KEYS[2], expire_at)
end
return {admitted, dropped}
