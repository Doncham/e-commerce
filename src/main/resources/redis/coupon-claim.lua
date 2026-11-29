-- KEYS[1] = reqKey       coupon:{id}:req

-- ARGV[1] = leaseMillis  선점 시간
-- ARGV[2] = limit        claim 개수

local key = KEYS[1]
local leaseMillis = tonumber(ARGV[1])
local limit = tonumber(ARGV[2])

-- Redis 서버 시간을 사용
local time = redis.call('TIME')

local now =
    tonumber(time[1]) * 1000
    + math.floor(tonumber(time[2]) / 1000)

local leaseUntil = now + leaseMillis

-- score=1은 완료 상태이므로 제외
-- 현재 시각 이하인 요청만 Claim
local members = redis.call(
    'ZRANGEBYSCORE',
    key,
    2,
    now,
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
