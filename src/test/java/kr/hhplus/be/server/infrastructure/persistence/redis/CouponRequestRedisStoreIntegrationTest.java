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

	@Test
	@DisplayName("종료 시각이 지난 이벤트는 ENDED이고 신청을 기록하지 않는다")
	void given_endedEvent_when_apply_then_returnsEndedAndDoesNotAdd() {
		registerEvent(redisNowMillis() - 1);

		assertThat(store.apply(COUPON_ID, USER_ID)).isEqualTo(CouponApplyResult.ENDED);

		assertThat(redis.hasKey(CouponRedisKeys.reqKey(COUPON_ID))).isFalse();
	}

	@Test
	@DisplayName("종료 시각이 남은 이벤트는 접수한다")
	void given_eventEndingLater_when_apply_then_accepted() {
		registerEvent(redisNowMillis() + 60_000);

		assertThat(store.apply(COUPON_ID, USER_ID)).isEqualTo(CouponApplyResult.ACCEPTED);
	}

	@Test
	@DisplayName("목록에 없는 쿠폰은 종료 검사만 건너뛰고 수량 기준으로 접수한다")
	void given_couponNotListed_when_apply_then_endCheckSkipped() {
		assertThat(store.apply(COUPON_ID, USER_ID)).isEqualTo(CouponApplyResult.ACCEPTED);
	}

	@Test
	@DisplayName("수량 키가 없으면 종료된 이벤트라도 QUANTITY_NOT_INITIALIZED다")
	void given_endedEventWithoutQuantity_when_apply_then_returnsQuantityNotInitialized() {
		registerEvent(redisNowMillis() - 1);
		redis.delete(CouponRedisKeys.quantityKey(COUPON_ID));

		assertThat(store.apply(COUPON_ID, USER_ID)).isEqualTo(CouponApplyResult.QUANTITY_NOT_INITIALIZED);
	}

	@Test
	@DisplayName("완료(score=1)만 있으면 미완료 요청은 0개다")
	void given_onlyCompleted_when_countPending_then_zero() {
		store.complete(COUPON_ID, USER_ID);

		assertThat(store.countPending(COUPON_ID)).isZero();
	}

	@Test
	@DisplayName("접수 직후와 임대 중인 요청(score>=2)은 미완료로 센다")
	void given_acceptedAndLeased_when_countPending_then_countsThem() {
		store.complete(COUPON_ID, 100L);
		addRequest(101L, redisNowMillis());
		addRequest(102L, redisNowMillis() + 10_000);

		assertThat(store.countPending(COUPON_ID)).isEqualTo(2);
	}

	@Test
	@DisplayName("신청 키가 없으면 미완료 요청은 0개다")
	void given_noRequestKey_when_countPending_then_zero() {
		assertThat(store.countPending(COUPON_ID)).isZero();
	}

	@Test
	@DisplayName("이벤트 종료 후 정리하면 신청·수량 키에 7일 TTL을 건다")
	void given_keys_when_expireAfterEnd_then_setsSevenDayTtl() {
		store.apply(COUPON_ID, USER_ID);

		store.expireAfterEnd(COUPON_ID);

		long sevenDays = 7 * 24 * 60 * 60;
		assertThat(redis.getExpire(CouponRedisKeys.reqKey(COUPON_ID))).isBetween(sevenDays - 5, sevenDays);
		assertThat(redis.getExpire(CouponRedisKeys.quantityKey(COUPON_ID))).isBetween(sevenDays - 5, sevenDays);
	}

	@Test
	@DisplayName("키가 없어도 expireAfterEnd는 오류 없이 끝난다")
	void given_noKeys_when_expireAfterEnd_then_noError() {
		redis.delete(CouponRedisKeys.quantityKey(COUPON_ID));

		assertThatCode(() -> store.expireAfterEnd(COUPON_ID)).doesNotThrowAnyException();
	}

	private void registerEvent(long endAtMillis) {
		redis.opsForZSet().add(CouponRedisKeys.eventCouponKey(), String.valueOf(COUPON_ID), endAtMillis);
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
		redis.opsForZSet().remove(CouponRedisKeys.eventCouponKey(), String.valueOf(COUPON_ID));
	}
}
