package kr.hhplus.be.server.infrastructure.persistence.redis;

import java.util.List;
import java.util.Objects;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 선착순 쿠폰 신청 ZSET(coupon:{id}:req)을 다룬다.
 *
 * score의 의미
 * - 1            : 발급 완료
 * - 접수 직후     : 접수 시각(ms, Redis 서버 시간)
 * - 선점 이후     : 임대 만료 시각(ms, Redis 서버 시간)
 *
 * 선점 대상은 2 <= score <= 현재 시각 - 1분 이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponRequestRedisStore {
	public static final String WARMUP_REQ_KEY = "warmup:req";

	private static final long COMPLETED_SCORE = 1;
	// 10초 동안 점유
	private static final long LEASE_MILLIS = 10_000L;
	// score가 1분 이상 지난 요청만 선점 대상
	private static final long CLAIM_DELAY_MILLIS = 60_000L;

	private static final DefaultRedisScript<Long> APPLY_SCRIPT =
		createScript("redis/coupon-apply.lua", Long.class);
	@SuppressWarnings("rawtypes")
	private static final DefaultRedisScript<List> CLAIM_SCRIPT =
		createScript("redis/coupon-claim.lua", List.class);

	private final StringRedisTemplate redis;

	public CouponApplyResult apply(long couponId, long userId) {
		Long code = executeApply(
			CouponRedisKeys.reqKey(couponId),
			CouponRedisKeys.quantityKey(couponId),
			String.valueOf(userId)
		);

		CouponApplyResult result = CouponApplyResult.from(code);

		if (result == CouponApplyResult.UNKNOWN) {
			log.error(
				"Unknown coupon apply script result. code={}, couponId={}, userId={}", code, couponId, userId
			);
		}

		return result;
	}

	// 수량 키가 있어야 접수 스크립트가 신청을 받는다. 신청 ZSET은 건드리지 않는다.
	public void initializeQuantity(long couponId, long quantity) {
		redis.opsForValue().set(
			CouponRedisKeys.quantityKey(couponId),
			String.valueOf(quantity)
		);
	}

	// 접수 스크립트 경로를 데운다. 수량 키(쿠폰 1)는 읽기만 한다.
	public void warmupApply(String member) {
		executeApply(WARMUP_REQ_KEY, CouponRedisKeys.quantityKey(1L), member);
	}

	public List<String> claim(long couponId, int limit) {
		List<?> result = redis.execute(
			CLAIM_SCRIPT,
			// KEYS[1] = reqKey
			List.of(CouponRedisKeys.reqKey(couponId)),
			// ARGV[1] = leaseMillis, ARGV[2] = limit, ARGV[3] = delayMillis
			String.valueOf(LEASE_MILLIS),
			String.valueOf(limit),
			String.valueOf(CLAIM_DELAY_MILLIS)
		);

		if (result == null || result.isEmpty()) {
			return List.of();
		}

		return result.stream()
			.filter(Objects::nonNull)
			.map(Object::toString)
			.toList();
	}

	public void complete(long couponId, long userId) {
		redis.opsForZSet().add(
			CouponRedisKeys.reqKey(couponId),
			String.valueOf(userId),
			COMPLETED_SCORE
		);
	}

	private Long executeApply(String reqKey, String quantityKey, String member) {
		return redis.execute(
			APPLY_SCRIPT,
			// KEYS[1] = reqKey, KEYS[2] = quantityKey
			List.of(reqKey, quantityKey),
			// ARGV[1] = userId
			member
		);
	}

	private static <T> DefaultRedisScript<T> createScript(String path, Class<T> resultType) {
		DefaultRedisScript<T> script = new DefaultRedisScript<>();
		script.setLocation(new ClassPathResource(path));
		script.setResultType(resultType);
		return script;
	}
}
