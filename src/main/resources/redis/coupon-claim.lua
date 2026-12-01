-- KEYS[1] = reqKey       coupon:{id}:req

-- ARGV[1] = leaseMillis  선점 시간
-- ARGV[2] = limit        claim 개수
-- ARGV[3] = delayMillis  score가 이 시간 이상 지난 요청만 claim

local key = KEYS[1]
local leaseMillis = tonumber(ARGV[1])
local limit = tonumber(ARGV[2])
local delayMillis = tonumber(ARGV[3])

-- Redis 서버 시간을 사용
local time = redis.call('TIME')

local now =
    tonumber(time[1]) * 1000
    + math.floor(tonumber(time[2]) / 1000)

local leaseUntil = now + leaseMillis

-- score=1은 완료 상태이므로 제외
-- score <= 현재 시각 - delay 인 요청만 Claim
-- 방금 접수한 요청은 비동기 발급이 처리하도록 남겨둔다
local members = redis.call(
    'ZRANGEBYSCORE',
    key,
    2,
    now - delayMillis,
    'LIMIT',
    0,
    limit
)

-- Claim과 동시에 Lease 적용
for _, member in ipairs(members) do
    redis.call(
        'ZADD',
        key,
        leaseUntil,
        member
    )
end

return members
