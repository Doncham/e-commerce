package kr.hhplus.be.server.infrastructure.persistence.redis;

public class CouponRedisKeys {
	// 생성 막기, 다 static 이잖아
	private CouponRedisKeys() {}
	public static String reqKey(long couponId) {
		return "coupon:" + couponId + ":req";
	}

	public static String quantityKey(long couponId) {
		return "coupon:" + couponId + ":quantity";
	}

	public static String eventCouponKey() {
		return "coupon:event:keys";
	}
}
