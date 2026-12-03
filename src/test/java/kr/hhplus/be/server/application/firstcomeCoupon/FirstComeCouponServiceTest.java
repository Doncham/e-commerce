package kr.hhplus.be.server.application.firstcomeCoupon;

import static org.assertj.core.api.AssertionsForClassTypes.*;
import static org.mockito.BDDMockito.*;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import kr.hhplus.be.server.application.firstcomeCoupon.metric.CouponApplyMetricResult;
import kr.hhplus.be.server.application.firstcomeCoupon.metric.CouponApplyMetrics;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponApplyResult;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;

@ExtendWith(MockitoExtension.class)
class FirstComeCouponServiceTest {

	@Mock
	private CouponRequestRedisStore store;

	@Mock
	private CouponIssueAsyncService couponIssueAsyncService;
	@Mock
	private CouponApplyMetrics couponApplyMetrics;

	private FirstComeCouponService service;

	@BeforeEach
	void setUp() {
		service = new FirstComeCouponService(
			store,
			couponIssueAsyncService,
			couponApplyMetrics
		);
	}

	@Test
	void 신청_성공이면_ACCEPTED를_반환하고_비동기_발급을_호출한다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.ACCEPTED);

		// when
		CouponApplyResponse response = service.apply(userId, couponId);

		// then
		assertThat(response).isNotNull();
		// DTO 구조에 맞게 getStatus(), status() 등으로 수정
		assertThat(response.getStatus()).isEqualTo(CouponApplyResponse.CouponApplyStatus.ACCEPTED);

		verify(store).apply(couponId, userId);

		verify(couponIssueAsyncService).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.ACCEPTED);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void 중복_신청이면_DUPLICATE를_반환하고_비동기_발급을_호출하지_않는다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.DUPLICATE);

		// when
		CouponApplyResponse response = service.apply(userId, couponId);

		// then
		assertThat(response).isNotNull();
		assertThat(response.getStatus()).isEqualTo(CouponApplyResponse.CouponApplyStatus.DUPLICATE);

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.DUPLICATE);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void 수량_부족이면_SOLD_OUT을_반환하고_비동기_발급을_호출하지_않는다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.SOLD_OUT);

		// when
		CouponApplyResponse response = service.apply(userId, couponId);

		// then
		assertThat(response).isNotNull();
		assertThat(response.getStatus()).isEqualTo(CouponApplyResponse.CouponApplyStatus.SOLD_OUT);

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.SOLD_OUT);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void 이벤트가_종료됐으면_ENDED를_반환하고_비동기_발급을_호출하지_않는다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.ENDED);

		// when
		CouponApplyResponse response = service.apply(userId, couponId);

		// then
		assertThat(response.isSuccess()).isFalse();
		assertThat(response.getStatus()).isEqualTo(CouponApplyResponse.CouponApplyStatus.ENDED);

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.ENDED);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void 쿠폰_수량이_초기화되지_않았으면_예외를_던진다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.QUANTITY_NOT_INITIALIZED);

		// when & then
		assertThatThrownBy(() -> service.apply(userId, couponId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Coupon quantity is not initialized");

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.QUANTITY_NOT_INITIALIZED);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void Redis_script_결과가_null이면_예외를_던진다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.NULL_RESULT);

		// when & then
		assertThatThrownBy(() -> service.apply(userId, couponId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Redis script returned null");

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.NULL_RESULT);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void 알수없는_script_결과면_예외를_던진다() {
		// given
		long userId = 20L;
		long couponId = 10L;

		givenRedisScriptResult(CouponApplyResult.UNKNOWN);

		// when & then
		assertThatThrownBy(() -> service.apply(userId, couponId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Unknown script result");

		verify(couponIssueAsyncService, never()).issueAsync(userId, couponId);
		verify(couponApplyMetrics).increment(CouponApplyMetricResult.UNKNOWN_RESULT);
		verifyNoMoreInteractions(couponApplyMetrics);
	}

	@Test
	void couponId가_0이하면_예외를_던지고_Redis를_호출하지_않는다() {
		// when & then
		assertThatThrownBy(() -> service.apply(1L, 0L))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("couponId/userId must be > 0");

		verifyNoInteractions(store);
		verifyNoInteractions(couponIssueAsyncService);
	}

	@Test
	void userId가_0이하면_예외를_던지고_Redis를_호출하지_않는다() {
		// when & then
		assertThatThrownBy(() -> service.apply(0L, 1L))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("couponId/userId must be > 0");

		verifyNoInteractions(store);
		verifyNoInteractions(couponIssueAsyncService);
	}

	@Test
	void Redis_호출이_실패하면_REDIS_ERROR를_기록하고_예외를_그대로_던진다() {
		// given
		RuntimeException failure = new RuntimeException("redis down");
		doThrow(failure).when(store).apply(10L, 20L);

		// when & then
		assertThatThrownBy(() -> service.apply(20L, 10L))
			.isSameAs(failure);

		verify(couponApplyMetrics).increment(CouponApplyMetricResult.REDIS_ERROR);
		verifyNoMoreInteractions(couponApplyMetrics);
		verifyNoInteractions(couponIssueAsyncService);
	}

	private void givenRedisScriptResult(CouponApplyResult result) {
		doReturn(result)
			.when(store)
			.apply(anyLong(), anyLong());
	}
}
