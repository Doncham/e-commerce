package kr.hhplus.be.server.application.firstcomeCoupon;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class CouponClaimScoreIntegrationTest {

	private static final long COUPON_ID = 9001L;
	private static final long USER_ID = 100L;

	@Autowired
	private FirstComeCouponService firstComeCouponService;

	@Autowired
	private CouponClaimService couponClaimService;

	@Autowired
	private StringRedisTemplate redis;

	// 비동기 발급이 score를 완료(1)로 바꾸지 않도록 막는다.
	@MockitoBean
	private CouponIssueAsyncService couponIssueAsyncService;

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

		firstComeCouponService.apply(USER_ID, COUPON_ID);

		long after = redisNowMillis();
		assertThat(scoreOf(USER_ID)).isBetween((double) before, (double) after);
	}

	@Test
	@DisplayName("방금 접수한 요청은 선점하지 않는다")
	void given_justAppliedRequest_when_claim_then_notClaimed() {
		firstComeCouponService.apply(USER_ID, COUPON_ID);

		assertThat(couponClaimService.claim(COUPON_ID, 100)).isEmpty();
	}

	@Test
	@DisplayName("score가 1분 넘게 지난 요청만 선점한다")
	void given_requestsAroundOneMinute_when_claim_then_claimsOnlyOlderThanOneMinute() {
		long now = redisNowMillis();
		addRequest(101L, now - 61_000);
		addRequest(102L, now - 50_000);

		assertThat(couponClaimService.claim(COUPON_ID, 100)).containsExactly("101");
	}

	@Test
	@DisplayName("선점하면 score를 현재 시각 + 10초로 바꾸고 바로 다시 선점되지 않는다")
	void given_oldRequest_when_claim_then_setsLeaseAndBlocksReclaim() {
		addRequest(USER_ID, redisNowMillis() - 61_000);
		long before = redisNowMillis();

		couponClaimService.claim(COUPON_ID, 100);

		long after = redisNowMillis();
		assertThat(scoreOf(USER_ID))
			.isBetween((double) before + 10_000, (double) after + 10_000);
		assertThat(couponClaimService.claim(COUPON_ID, 100)).isEmpty();
	}

	@Test
	@DisplayName("완료한 요청(score=1)은 선점하지 않는다")
	void given_completedRequest_when_claim_then_notClaimed() {
		couponClaimService.complete(COUPON_ID, USER_ID);

		assertThat(couponClaimService.claim(COUPON_ID, 100)).isEmpty();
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
	}
}
