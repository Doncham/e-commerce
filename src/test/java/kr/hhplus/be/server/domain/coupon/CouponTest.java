package kr.hhplus.be.server.domain.coupon;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CouponTest {

	private static final LocalDateTime START = LocalDateTime.of(2026, 12, 2, 10, 0);
	private static final LocalDateTime END = LocalDateTime.of(2026, 12, 3, 10, 0);

	@Test
	@DisplayName("시작 시각부터 종료 시각까지 이벤트를 시작할 수 있다")
	void given_activeCoupon_when_nowWithinPeriod_then_canStart() {
		Coupon coupon = coupon(100L, START, END);

		assertThat(coupon.canStartEvent(START)).isTrue();
		assertThat(coupon.canStartEvent(END)).isTrue();
	}

	@Test
	@DisplayName("이벤트 기간 밖에는 시작할 수 없다")
	void given_activeCoupon_when_nowOutsidePeriod_then_cannotStart() {
		Coupon coupon = coupon(100L, START, END);

		assertThat(coupon.canStartEvent(START.minusNanos(1))).isFalse();
		assertThat(coupon.canStartEvent(END.plusNanos(1))).isFalse();
	}

	@Test
	@DisplayName("비활성 쿠폰은 시작할 수 없다")
	void given_inactiveCoupon_then_cannotStart() {
		Coupon coupon = coupon(100L, START, END);
		ReflectionTestUtils.setField(coupon, "isActive", false);

		assertThat(coupon.canStartEvent(START)).isFalse();
	}

	@Test
	@DisplayName("발급 수량이나 기간이 올바르지 않으면 시작할 수 없다")
	void given_missingLimitOrPeriod_then_cannotStart() {
		assertThat(coupon(null, START, END).canStartEvent(START)).isFalse();
		assertThat(coupon(0L, START, END).canStartEvent(START)).isFalse();
		assertThat(coupon(100L, null, END).canStartEvent(START)).isFalse();
		assertThat(coupon(100L, START, null).canStartEvent(START)).isFalse();
	}

	private Coupon coupon(Long issueLimit, LocalDateTime startAt, LocalDateTime endAt) {
		return Coupon.createCoupon("CODE", "선착순", null, 1000L, 0L, issueLimit, 1L, startAt, endAt);
	}
}
