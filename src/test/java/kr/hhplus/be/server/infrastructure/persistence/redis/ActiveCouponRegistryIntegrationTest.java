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
	@DisplayName("등록한 쿠폰은 coupon:event:keys에 TTL 없이 저장한다")
	void given_coupon_when_register_then_storedInEventKeyWithoutTtl() {
		registry.register(9001L);

		assertThat(redis.opsForSet().members("coupon:event:keys")).containsExactly("9001");
		assertThat(redis.getExpire("coupon:event:keys")).isEqualTo(-1L);
	}

	@Test
	@DisplayName("같은 쿠폰을 다시 등록해도 한 번만 조회한다")
	void given_registeredCoupon_when_registerAgain_then_returnsOnce() {
		registry.register(9001L);
		registry.register(9001L);
		registry.register(9002L);

		assertThat(registry.getActiveCouponIds()).containsExactlyInAnyOrder(9001L, 9002L);
	}

	@Test
	@DisplayName("쿠폰 ID가 아닌 값은 건너뛴다")
	void given_invalidMembers_when_getActiveCouponIds_then_skipsThem() {
		redis.opsForSet().add(CouponRedisKeys.eventCouponKey(), "abc", "0", "-1", "9001");

		assertThat(registry.getActiveCouponIds()).containsExactly(9001L);
	}
}
