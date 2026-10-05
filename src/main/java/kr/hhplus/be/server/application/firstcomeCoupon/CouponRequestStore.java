package kr.hhplus.be.server.application.firstcomeCoupon;

import java.util.List;
import java.util.Objects;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CouponRequestStore {

	private static final long LEASE_MILLIS = 30_000L;

	private final StringRedisTemplate redis;

	private static final DefaultRedisScript<List> CLAIM_SCRIPT =
		new DefaultRedisScript<>(
			"""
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
			""",
			List.class
		);

	@SuppressWarnings("unchecked")
	public List<String> claim(
		long couponId,
		int limit
	) {

		List<?> result = redis.execute(
			CLAIM_SCRIPT,
			List.of(CouponRedisKeys.reqKey((int) couponId)),
			String.valueOf(LEASE_MILLIS),
			String.valueOf(limit)
		);

		if (result == null || result.isEmpty()) {
			return List.of();
		}

		return result.stream()
			.filter(Objects::nonNull)
			.map(Object::toString)
			.toList();
	}

	public void complete(
		long couponId,
		long userId
	) {

		redis.opsForZSet().add(
			CouponRedisKeys.reqKey((int) couponId),
			String.valueOf(userId),
			1
		);
	}
}