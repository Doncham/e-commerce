package kr.hhplus.be.server.infrastructure.persistence.redis;

import static org.assertj.core.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class CouponRequestRedisStoreIntegrationTest {

	private static final long COUPON_ID = 9001L;
	private static final long USER_ID = 100L;

	@Autowired
	private CouponRequestRedisStore store;

	@Autowired
	private StringRedisTemplate redis;

	@BeforeEach
	void setUp() {
		deleteKeys();
		redis.opsForValue().set(CouponRedisKeys.quantityKey(COUPON_ID), "10");
	}

	@AfterEach
	void tearDown() {
		deleteKeys();
	}

	@Test
	@DisplayName("접수한 요청의 score는 Redis 서버 시각(밀리초)이다")
	void given_newRequest_when_apply_then_scoreIsRedisTimeInMillis() {
		long before = redisNowMillis();

		store.apply(COUPON_ID, USER_ID);

		long after = redisNowMillis();
		assertThat(scoreOf(USER_ID)).isBetween((double) before, (double) after);
	}

	@Test
	@DisplayName("방금 접수한 요청은 선점하지 않는다")
	void given_justAppliedRequest_when_claim_then_notClaimed() {
		store.apply(COUPON_ID, USER_ID);

		assertThat(store.claim(COUPON_ID, 100)).isEmpty();
	}

	@Test
	@DisplayName("score가 1분 넘게 지난 요청만 선점한다")
	void given_requestsAroundOneMinute_when_claim_then_claimsOnlyOlderThanOneMinute() {
		long now = redisNowMillis();
		addRequest(101L, now - 61_000);
		addRequest(102L, now - 50_000);

		assertThat(store.claim(COUPON_ID, 100)).containsExactly("101");
	}

	@Test
	@DisplayName("선점하면 score를 현재 시각 + 10초로 바꾸고 바로 다시 선점되지 않는다")
	void given_oldRequest_when_claim_then_setsLeaseAndBlocksReclaim() {
		addRequest(USER_ID, redisNowMillis() - 61_000);
		long before = redisNowMillis();

		store.claim(COUPON_ID, 100);

		long after = redisNowMillis();
		assertThat(scoreOf(USER_ID))
			.isBetween((double) before + 10_000, (double) after + 10_000);
		assertThat(store.claim(COUPON_ID, 100)).isEmpty();
	}

	@Test
	@DisplayName("완료한 요청(score=1)은 선점하지 않는다")
	void given_completedRequest_when_claim_then_notClaimed() {
		store.complete(COUPON_ID, USER_ID);

		assertThat(store.claim(COUPON_ID, 100)).isEmpty();
	}

	@Test
	@DisplayName("접수 상태에 따라 스크립트 결과를 enum으로 반환한다")
	void given_variousStates_when_apply_then_returnsApplyResult() {
		redis.opsForValue().set(CouponRedisKeys.quantityKey(COUPON_ID), "1");

		assertThat(store.apply(COUPON_ID, 100L)).isEqualTo(CouponApplyResult.ACCEPTED);
		assertThat(store.apply(COUPON_ID, 100L)).isEqualTo(CouponApplyResult.SOLD_OUT);
		assertThat(store.apply(COUPON_ID, 101L)).isEqualTo(CouponApplyResult.SOLD_OUT);

		redis.opsForValue().set(CouponRedisKeys.quantityKey(COUPON_ID), "2");
		assertThat(store.apply(COUPON_ID, 100L)).isEqualTo(CouponApplyResult.DUPLICATE);

		redis.delete(CouponRedisKeys.quantityKey(COUPON_ID));
		assertThat(store.apply(COUPON_ID, 102L)).isEqualTo(CouponApplyResult.QUANTITY_NOT_INITIALIZED);
	}

	@Test
	@DisplayName("warm-up 접수는 전용 ZSET에만 기록한다")
	void given_quantityExists_when_warmupApply_then_writesOnlyWarmupKey() {
		redis.opsForValue().set(CouponRedisKeys.quantityKey(1L), "1000000");

		store.warmupApply("warmup-user-test");

		assertThat(redis.opsForZSet().score(CouponRequestRedisStore.WARMUP_REQ_KEY, "warmup-user-test"))
			.isNotNull();
		assertThat(redis.hasKey(CouponRedisKeys.reqKey(1L))).isFalse();
	}

	@Test
	@DisplayName("수량을 다시 설정해도 TTL 없이 저장하고 기존 신청 목록은 유지한다")
	void given_existingRequest_when_initializeQuantity_then_keepsRequests() {
		store.initializeQuantity(COUPON_ID, 5L);
		store.apply(COUPON_ID, USER_ID);

		store.initializeQuantity(COUPON_ID, 5L);

		String quantityKey = CouponRedisKeys.quantityKey(COUPON_ID);
		assertThat(redis.opsForValue().get(quantityKey)).isEqualTo("5");
		assertThat(redis.getExpire(quantityKey)).isEqualTo(-1L);
		assertThat(store.apply(COUPON_ID, USER_ID)).isEqualTo(CouponApplyResult.DUPLICATE);
	}

	private void addRequest(long userId, long score) {
		redis.opsForZSet().add(
			CouponRedisKeys.reqKey(COUPON_ID),
			String.valueOf(userId),
			score
		);
	}

	private Double scoreOf(long userId) {
		return redis.opsForZSet().score(
			CouponRedisKeys.reqKey(COUPON_ID),
			String.valueOf(userId)
		);
	}

	private long redisNowMillis() {
		return redis.execute(new DefaultRedisScript<>(
			"local t = redis.call('TIME') "
				+ "return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)",
			Long.class
		), List.of());
	}

	private void deleteKeys() {
		redis.delete(CouponRedisKeys.reqKey(COUPON_ID));
		redis.delete(CouponRedisKeys.quantityKey(COUPON_ID));
		redis.delete(CouponRequestRedisStore.WARMUP_REQ_KEY);
		redis.delete(CouponRedisKeys.quantityKey(1L));
		redis.delete(CouponRedisKeys.reqKey(1L));
	}
}
