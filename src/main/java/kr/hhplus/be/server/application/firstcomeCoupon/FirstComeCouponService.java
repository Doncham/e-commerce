package kr.hhplus.be.server.application.firstcomeCoupon;

import static kr.hhplus.be.server.application.firstcomeCoupon.metric.CouponApplyMetricResult.*;

import org.springframework.stereotype.Service;

import kr.hhplus.be.server.application.firstcomeCoupon.metric.CouponApplyMetrics;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponApplyResult;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class FirstComeCouponService {

	private final CouponRequestRedisStore store;
	private final CouponIssueAsyncService couponIssueAsyncService;
	private final CouponApplyMetrics couponApplyMetrics;

	public CouponApplyResponse apply(long userId, long couponId) {
		if (couponId <= 0 || userId <= 0) {
			throw new IllegalArgumentException(
				"couponId/userId must be > 0"
			);
		}

		CouponApplyResult result;
		try {
			result = store.apply(couponId, userId);
		} catch (RuntimeException exception) {
			couponApplyMetrics.increment(REDIS_ERROR);
			throw exception;
		}

		// default를 두지 않는다. 결과가 추가되면 컴파일 오류로 처리 누락을 알 수 있다.
		return switch (result) {
			case ACCEPTED -> accept(userId, couponId);
			case DUPLICATE -> {
				couponApplyMetrics.increment(DUPLICATE);

				yield CouponApplyResponse.fail(
					CouponApplyResponse.CouponApplyStatus.DUPLICATE,
					"이미 신청했습니다."
				);
			}
			case SOLD_OUT -> {
				couponApplyMetrics.increment(SOLD_OUT);

				yield CouponApplyResponse.fail(
					CouponApplyResponse.CouponApplyStatus.SOLD_OUT,
					"쿠폰이 모두 소진되었습니다."
				);
			}
			case ENDED -> {
				couponApplyMetrics.increment(ENDED);

				yield CouponApplyResponse.fail(
					CouponApplyResponse.CouponApplyStatus.ENDED,
					"이벤트가 종료되었습니다."
				);
			}
			case QUANTITY_NOT_INITIALIZED -> {
				couponApplyMetrics.increment(QUANTITY_NOT_INITIALIZED);

				throw new IllegalStateException(
					"Coupon quantity is not initialized. couponId="
						+ couponId
				);
			}
			case NULL_RESULT -> {
				couponApplyMetrics.increment(NULL_RESULT);

				throw new IllegalStateException(
					"Redis script returned null"
				);
			}
			case UNKNOWN -> {
				couponApplyMetrics.increment(UNKNOWN_RESULT);

				throw new IllegalStateException(
					"Unknown script result. couponId=" + couponId
				);
			}
		};
	}

	private CouponApplyResponse accept(long userId, long couponId) {
		couponApplyMetrics.increment(ACCEPTED);
		couponIssueAsyncService.issueAsync(
			userId,
			couponId
		);

		return CouponApplyResponse.ok(
			CouponApplyResponse.CouponApplyStatus.ACCEPTED,
			"신청 접수"
		);
	}
}
