package kr.hhplus.be.server.infrastructure.persistence.redis;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CouponApplyResultTest {

	@Test
	@DisplayName("스크립트의 반환 번호를 결과로 바꾼다")
	void given_knownCode_when_from_then_returnsMatchingResult() {
		assertThat(CouponApplyResult.from(1L)).isEqualTo(CouponApplyResult.ACCEPTED);
		assertThat(CouponApplyResult.from(2L)).isEqualTo(CouponApplyResult.DUPLICATE);
		assertThat(CouponApplyResult.from(3L)).isEqualTo(CouponApplyResult.SOLD_OUT);
		assertThat(CouponApplyResult.from(4L)).isEqualTo(CouponApplyResult.QUANTITY_NOT_INITIALIZED);
		assertThat(CouponApplyResult.from(5L)).isEqualTo(CouponApplyResult.ENDED);
	}

	@Test
	@DisplayName("반환값이 없으면 NULL_RESULT, 모르는 번호면 UNKNOWN이다")
	void given_nullOrUnknownCode_when_from_then_returnsFailureResult() {
		assertThat(CouponApplyResult.from(null)).isEqualTo(CouponApplyResult.NULL_RESULT);
		assertThat(CouponApplyResult.from(0L)).isEqualTo(CouponApplyResult.UNKNOWN);
		assertThat(CouponApplyResult.from(999L)).isEqualTo(CouponApplyResult.UNKNOWN);
	}
}
