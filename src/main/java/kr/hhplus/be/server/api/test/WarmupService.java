package kr.hhplus.be.server.api.test;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;
import kr.hhplus.be.server.infrastructure.persistence.userCoupon.UserCouponRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WarmupService {

	private final ObjectMapper objectMapper;
	private final StringRedisTemplate redis;
	private final CouponRequestRedisStore couponRequestRedisStore;
	private final AsyncWarmupService asyncWarmupService;

	private final AtomicLong warmupSeq = new AtomicLong();

	@Transactional
	public void warmupFull() {
		// 1. JPA / Transaction / MySQL driver 경로 warm-up + Async까지
		asyncWarmupService.warmupAsync(1L);

		// 2. Redis / Redisson / Netty 경로 warm-up
		long seq = warmupSeq.incrementAndGet();
		// 유저가 중복되면 중복 발급 응답 반환
		couponRequestRedisStore.warmupApply("warmup-user" + seq);

		// 3. dummy key로 Redis ZSET ADD
		redis.opsForZSet().add(
			"warmup:coupon:req",
			"warmup-user-" + seq,
			1
		);

		// 4. Jackson 직렬화 경로 warm-up
		try {
			objectMapper.writeValueAsString(
				new WarmupResponse("ok", System.currentTimeMillis())
			);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("Warm-up serialization failed", e);
		}
	}

	public void deleteKey() {
		redis.delete(CouponRequestRedisStore.WARMUP_REQ_KEY);
		redis.delete("warmup:coupon:req");
	}

	public record WarmupResponse(String status, long timestamp) {
	}
}
