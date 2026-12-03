package kr.hhplus.be.server.application.firstcomeCoupon;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import kr.hhplus.be.server.application.firstcomeCoupon.worker.FirstComeCouponWorker;
import kr.hhplus.be.server.domain.coupon.Coupon;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.coupon.CouponRepository;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRedisKeys;
import kr.hhplus.be.server.infrastructure.persistence.userCoupon.UserCouponRepository;

@SpringBootTest(properties = "app.internal.token=test-token")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CouponEventFlowIntegrationTest {

	private static final long USER_ID = 100L;

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private FirstComeCouponService firstComeCouponService;
	@Autowired
	private FirstComeCouponWorker worker;
	@Autowired
	private CouponRepository couponRepository;
	@Autowired
	private UserCouponRepository userCouponRepository;
	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private ActiveCouponRegistry registry;

	// 쿠폰 발급 빈을 모킹해서 비동기 발급이 유실된 상황을 만든다.
	@MockitoBean
	private CouponIssueAsyncService couponIssueAsyncService;

	private Long couponId;

	@BeforeEach
	void setUp() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
		couponId = couponRepository.save(Coupon.createCoupon(
			"FLOW-TEST", "선착순", null, 1000L, 0L, 5L, 1L,
			now.minusHours(1), now.plusHours(1)
		)).getId();
		deleteRedisKeys();
	}

	@AfterEach
	void tearDown() {
		deleteRedisKeys();
		userCouponRepository.deleteAll();
		couponRepository.deleteById(couponId);
	}

	@Test
	@DisplayName("시작한 이벤트에 접수한 요청은 발급이 유실돼도 워커가 복구한다")
	void given_startedEvent_when_asyncIssueIsLost_then_workerIssuesCoupon() throws Exception {
		mockMvc.perform(post("/api/v1/first-come-coupons/{couponId}/start", couponId)
				.header("X-Internal-Token", "test-token"))
			.andExpect(status().isNoContent());

		assertThat(firstComeCouponService.apply(USER_ID, couponId).getStatus())
			.isEqualTo(CouponApplyResponse.CouponApplyStatus.ACCEPTED);
		verify(couponIssueAsyncService).issueAsync(USER_ID, couponId);

		// 방금 접수한 요청은 아직 복구하지 않는다.
		worker.recover();
		assertThat(userCouponRepository.existsByCouponIdAndUserId(couponId, USER_ID)).isFalse();

		// 1분을 기다리는 대신 접수 score를 과거로 바꾼다.
		String reqKey = CouponRedisKeys.reqKey(couponId);
		Double acceptedAt = redis.opsForZSet().score(reqKey, String.valueOf(USER_ID));
		redis.opsForZSet().add(reqKey, String.valueOf(USER_ID), acceptedAt - 61_000);

		worker.recover();

		assertThat(userCouponRepository.existsByCouponIdAndUserId(couponId, USER_ID)).isTrue();
		assertThat(redis.opsForZSet().score(reqKey, String.valueOf(USER_ID))).isEqualTo(1.0);
	}

	@Test
	@DisplayName("종료된 이벤트는 새 접수를 거절하고, 미완료 요청이 끝나야 목록에서 정리된다")
	void given_endedEvent_when_recover_then_cleansUpAfterPendingDone() {
		long elevenMinutesAgo = System.currentTimeMillis() - 11 * 60_000L;
		registry.register(couponId, elevenMinutesAgo);
		redis.opsForValue().set(CouponRedisKeys.quantityKey(couponId), "10");
		String reqKey = CouponRedisKeys.reqKey(couponId);
		// 방금 접수된(선점 대기 중인) 미완료 요청, worker가 돌아도 1분 동안은 처리 x
		redis.opsForZSet().add(reqKey, String.valueOf(USER_ID), System.currentTimeMillis());

		assertThat(firstComeCouponService.apply(200L, couponId).getStatus())
			.isEqualTo(CouponApplyResponse.CouponApplyStatus.ENDED);
		assertThat(redis.opsForZSet().score(reqKey, "200")).isNull();

		worker.recover();
		assertThat(registry.getActiveCouponIds()).contains(couponId);

		redis.opsForZSet().add(reqKey, String.valueOf(USER_ID), 1);
		worker.recover();

		assertThat(registry.getActiveCouponIds()).doesNotContain(couponId);
		assertThat(redis.getExpire(reqKey)).isPositive();
		assertThat(redis.getExpire(CouponRedisKeys.quantityKey(couponId))).isPositive();

		// 정리를 한 번 더 실행해도 오류 없이 그대로다.
		worker.recover();
		assertThat(registry.getActiveCouponIds()).doesNotContain(couponId);
	}

	@Test
	@DisplayName("종료 후 유예 시간 안에는 요청이 없어도 목록에 남긴다")
	void given_recentlyEndedEvent_when_recover_then_keepsInRegistry() {
		registry.register(couponId, System.currentTimeMillis() - 5 * 60_000L);

		worker.recover();

		assertThat(registry.getActiveCouponIds()).contains(couponId);
	}

	@Test
	@DisplayName("없는 쿠폰의 이벤트를 시작하면 404다")
	void given_unknownCoupon_when_start_then_returnsNotFound() throws Exception {
		mockMvc.perform(post("/api/v1/first-come-coupons/{couponId}/start", Long.MAX_VALUE)
				.header("X-Internal-Token", "test-token"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("COUPON_001"));
	}

	private void deleteRedisKeys() {
		redis.delete(List.of(
			CouponRedisKeys.eventCouponKey(),
			CouponRedisKeys.reqKey(couponId),
			CouponRedisKeys.quantityKey(couponId)
		));
	}
}
