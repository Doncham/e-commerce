package kr.hhplus.be.server.application.firstcomeCoupon;

import java.util.List;
import java.util.Objects;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CouponClaimService {
	// 10초 동안 점유
	private static final long LEASE_MILLIS = 10_000L;

	private final StringRedisTemplate redis;

	private static final DefaultRedisScript<List> CLAIM_SCRIPT =
		createClaimScript();


	@SuppressWarnings("unchecked")
	public List<String> claim(
		long couponId,
		int limit
	) {

		// List.of로 KEYS를 넘기고, 이후에 나열한 내용은 ARGV로 들어가.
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

	private static DefaultRedisScript<List> createClaimScript() {
		DefaultRedisScript<List> script = new DefaultRedisScript<>();
		script.setLocation(
			new ClassPathResource("redis/coupon-claim.lua")
		);
		script.setResultType(List.class);
		return script;
	}
}