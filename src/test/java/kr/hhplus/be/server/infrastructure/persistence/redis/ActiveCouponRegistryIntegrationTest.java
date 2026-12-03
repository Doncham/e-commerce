package kr.hhplus.be.server.infrastructure.persistence.redis;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ActiveCouponRegistryIntegrationTest {

	@Autowired
	private ActiveCouponRegistry registry;

	@Autowired
	private StringRedisTemplate redis;

	@BeforeEach
	@AfterEach
	void deleteKey() {
		redis.delete(CouponRedisKeys.eventCouponKey());
	}

	@Test
	@DisplayName("등록한 쿠폰은 종료 시각을 score로 coupon:event:keys에 TTL 없이 저장한다")
	void given_coupon_when_register_then_storedWithEndTimeAndNoTtl() {
		registry.register(9001L, 5_000L);

		assertThat(redis.opsForZSet().score("coupon:event:keys", "9001")).isEqualTo(5_000.0);
		assertThat(redis.getExpire("coupon:event:keys")).isEqualTo(-1L);
	}

	@Test
	@DisplayName("같은 쿠폰을 다시 등록하면 종료 시각만 바뀌고 한 번만 조회한다")
	void given_registeredCoupon_when_registerAgain_then_updatesEndTime() {
		registry.register(9001L, 5_000L);
		registry.register(9001L, 7_000L);
		registry.register(9002L, 5_000L);

		assertThat(redis.opsForZSet().score("coupon:event:keys", "9001")).isEqualTo(7_000.0);
		assertThat(registry.getActiveCouponIds()).containsExactlyInAnyOrder(9001L, 9002L);
	}

	@Test
	@DisplayName("쿠폰 ID가 아닌 값은 건너뛴다")
	void given_invalidMembers_when_getActiveCouponIds_then_skipsThem() {
		redis.opsForZSet().add(CouponRedisKeys.eventCouponKey(), "abc", 1);
		redis.opsForZSet().add(CouponRedisKeys.eventCouponKey(), "0", 1);
		redis.opsForZSet().add(CouponRedisKeys.eventCouponKey(), "-1", 1);
		redis.opsForZSet().add(CouponRedisKeys.eventCouponKey(), "9001", 1);

		assertThat(registry.getActiveCouponIds()).containsExactly(9001L);
	}

	@Test
	@DisplayName("기준 시각 이하로 끝난 쿠폰만 조회한다(경계 포함)")
	void given_endedAndLiveCoupons_when_findEndedBefore_then_returnsOnlyEnded() {
		registry.register(9001L, 1_000L);
		registry.register(9002L, 5_000L);

		assertThat(registry.findEndedBefore(1_000L)).containsExactly(9001L);
		assertThat(registry.findEndedBefore(999L)).isEmpty();
	}

	@Test
	@DisplayName("제거한 쿠폰은 더 이상 조회되지 않는다")
	void given_registeredCoupon_when_remove_then_notListed() {
		registry.register(9001L, 1_000L);
		registry.register(9002L, 1_000L);

		registry.remove(9001L);

		assertThat(registry.getActiveCouponIds()).containsExactly(9002L);
		assertThatCode(() -> registry.remove(9001L)).doesNotThrowAnyException();
	}
}
