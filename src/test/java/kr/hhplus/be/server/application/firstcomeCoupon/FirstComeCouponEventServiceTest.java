package kr.hhplus.be.server.application.firstcomeCoupon;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.hhplus.be.server.domain.coupon.Coupon;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.coupon.CouponRepository;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;

@ExtendWith(MockitoExtension.class)
class FirstComeCouponEventServiceTest {

	// UTC 12-02 01:00 = KST 12-02 10:00
	private static final Clock CLOCK =
		Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneOffset.UTC);
	private static final LocalDateTime KST_NOW = LocalDateTime.of(2026, 12, 2, 10, 0);
	// coupon(KST_NOW, KST_NOW.plusDays(1))의 endAt을 epoch ms로 바꾼 값
	private static final long END_AT_MILLIS =
		KST_NOW.plusDays(1).atZone(ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli();

	@Mock
	private CouponRepository couponRepository;
	@Mock
	private ActiveCouponRegistry activeCouponRegistry;
	@Mock
	private CouponRequestRedisStore store;

	private FirstComeCouponEventService service;

	private Long couponId = 10L;

	@BeforeEach
	void setUp() {
		service = new FirstComeCouponEventService(couponRepository, activeCouponRegistry, store, CLOCK);
	}

	@Test
	@DisplayName("KST 기준 시작 시각이 되면 복구 대상에 등록한 뒤 수량을 설정한다")
	void given_startableCoupon_when_start_then_registersBeforeOpeningQuantity() {
		givenCoupon(coupon(KST_NOW, KST_NOW.plusDays(1)));

		service.start(couponId);

		InOrder order = inOrder(activeCouponRegistry, store);
		order.verify(activeCouponRegistry).register(couponId, END_AT_MILLIS);
		order.verify(store).initializeQuantity(couponId, 100L);
	}

	@Test
	@DisplayName("쿠폰이 없으면 COUPON_NOT_FOUND이고 Redis를 바꾸지 않는다")
	void given_noCoupon_when_start_then_throwsNotFound() {
		when(couponRepository.findById(couponId)).thenReturn(Optional.empty());

		assertErrorCode(ErrorCode.COUPON_NOT_FOUND);
		verifyNoInteractions(activeCouponRegistry, store);
	}

	@Test
	@DisplayName("시작할 수 없는 쿠폰이면 COUPON_EVENT_NOT_STARTABLE이고 Redis를 바꾸지 않는다")
	void given_notStartedCoupon_when_start_then_throwsNotStartable() {
		givenCoupon(coupon(KST_NOW.plusSeconds(1), KST_NOW.plusDays(1)));

		assertErrorCode(ErrorCode.COUPON_EVENT_NOT_STARTABLE);
		verifyNoInteractions(activeCouponRegistry, store);
	}

	@Test
	@DisplayName("복구 대상 등록에 실패하면 접수를 열지 않는다")
	void given_registrationFails_when_start_then_doesNotOpenQuantity() {
		givenCoupon(coupon(KST_NOW, KST_NOW.plusDays(1)));
		doThrow(new RuntimeException("redis down")).when(activeCouponRegistry).register(couponId, END_AT_MILLIS);

		assertThatThrownBy(() -> service.start(couponId)).hasMessage("redis down");
		verifyNoInteractions(store);
	}

	private void assertErrorCode(ErrorCode errorCode) {
		assertThatThrownBy(() -> service.start(couponId))
			.isInstanceOfSatisfying(BusinessException.class,
				e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
	}

	private void givenCoupon(Coupon coupon) {
		when(couponRepository.findById(couponId)).thenReturn(Optional.of(coupon));
	}

	private Coupon coupon(LocalDateTime startAt, LocalDateTime endAt) {
		return Coupon.createCoupon("CODE", "선착순", null, 1000L, 0L, 100L, 1L, startAt, endAt);
	}
}
