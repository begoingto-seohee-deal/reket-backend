-- 줄 서기 (5.7.2). 같은 사용자가 여러 번·동시에 불러도 자리는 하나, 처음 순번을 유지한다.
-- KEYS[1] seq      STRING  진입 순서 번호 발급
-- KEYS[2] waiting  ZSET    member = userId, score = 진입 순서 번호
-- KEYS[3] active   ZSET    member = userId, score = 입장 만료 시각(epoch ms)
-- KEYS[4] seen     ZSET    member = userId, score = 마지막 확인 시각(epoch ms)
-- ARGV[1] userId, ARGV[2] 현재 시각(epoch ms), ARGV[3] 키 만료 시각(epoch 초)
-- 반환: {상태, 순번, 대기 인원, 입장 만료 시각(ms)}. 없는 값은 빈 문자열
local user_id, now, expire_at = ARGV[1], ARGV[2], ARGV[3]

-- 입장 만료 시각이 지난 사람은 입장 목록에서 뺀다 (만료 시각 정각부터 만료)
redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', now)
local admitted_until = redis.call('ZSCORE', KEYS[3], user_id)
if admitted_until then
    return {'ADMITTED', '', '', admitted_until}
end

if not redis.call('ZSCORE', KEYS[2], user_id) then
    local seq = redis.call('INCR', KEYS[1])
    redis.call('ZADD', KEYS[2], 'NX', seq, user_id)
end
redis.call('ZADD', KEYS[4], now, user_id)
for i = 1, 4 do
    redis.call('EXPIREAT', KEYS[i], expire_at)
end

local rank = redis.call('ZRANK', KEYS[2], user_id)
return {'WAITING', tostring(rank + 1), tostring(redis.call('ZCARD', KEYS[2])), ''}
