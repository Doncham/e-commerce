package kr.hhplus.be.server.infrastructure.persistence.redis;

/**
 * coupon-apply.lua의 실행 결과. 1~5는 스크립트의 return code와 맞춰야 한다.
 */
public enum CouponApplyResult {
	ACCEPTED,
	DUPLICATE,
	SOLD_OUT,
	QUANTITY_NOT_INITIALIZED,
	ENDED,
	// 스크립트 반환값이 없음
	NULL_RESULT,
	// 정의되지 않은 return code
	UNKNOWN;

	static CouponApplyResult from(Long code) {
		if (code == null) {
			return NULL_RESULT;
		}

		return switch (code.intValue()) {
			case 1 -> ACCEPTED;
			case 2 -> DUPLICATE;
			case 3 -> SOLD_OUT;
			case 4 -> QUANTITY_NOT_INITIALIZED;
			case 5 -> ENDED;
			default -> UNKNOWN;
		};
	}
}
