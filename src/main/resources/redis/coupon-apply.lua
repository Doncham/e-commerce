-- KEYS[1] = reqKey       coupon:{id}:req
-- KEYS[2] = quantityKey  coupon:{id}:quantity
-- KEYS[3] = eventKey     coupon:event:keys (ZSET, member=couponId, score=종료 시각 ms)

-- ARGV[1] = userId
-- ARGV[2] = couponId

-- return code
-- 1 = ACCEPTED
-- 2 = DUPLICATE
-- 3 = SOLD_OUT
-- 4 = QUANTITY_NOT_INITIALIZED
-- 5 = ENDED

local reqKey = KEYS[1]
local quantityKey = KEYS[2]
local eventKey = KEYS[3]

local userId = ARGV[1]
local couponId = ARGV[2]

-- score = 접수 시각(ms). claim과 같은 Redis 서버 시간을 사용
local time = redis.call('TIME')

local score =
    tonumber(time[1]) * 1000
    + math.floor(tonumber(time[2]) / 1000)

local quantity = tonumber(redis.call("GET", quantityKey))

if quantity == nil then
    return 4
end

-- 목록에 종료 시각이 있고 이미 지났으면 거절. 목록에 없으면 종료 검사만 건너뜀
local endAt = tonumber(redis.call("ZSCORE", eventKey, couponId))

if endAt ~= nil and score > endAt then
    return 5
end

-- zset 크기와 quantity를 비교해서 수량 제한 구현
local currentCount = redis.call("ZCARD", reqKey)

if currentCount >= quantity then
    return 3
end

-- 이미 신청한 유저면 score 갱신하지 않고 중복 반환
local added = redis.call("ZADD", reqKey, "NX", score, userId)

if added == 0 then
    return 2
end

return 1