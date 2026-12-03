package kr.hhplus.be.server.application.firstcomeCoupon.worker;

import java.time.Clock;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.hhplus.be.server.application.firstcomeCoupon.CouponIssueProcessor;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class FirstComeCouponWorker {
	private static final int CLAIM_SIZE = 100;
	// 쿠폰 이벤트 종료 직전에 접수된 요청이 선점 대기(60초)와 임대(10초)를 거친 이후에도 복구될 시간을 넉넉히 둔다.
	private static final long CLEANUP_GRACE_MILLIS = 600_000L;

	private final ActiveCouponRegistry activeCouponRegistry;
	private final CouponRequestRedisStore store;
	private final CouponIssueProcessor couponIssueProcessor;
	private final Clock clock;

	@Scheduled(fixedDelay = 1000)
	public void recover() {
		// event 진행 중인 couponId들을 가져오기
		for (long couponId : activeCouponRegistry.getActiveCouponIds()) {
			List<String> claimedUsers = store.claim(couponId, CLAIM_SIZE);

			for (String userIdValue : claimedUsers) {
				// 예상치 못한 예외가 다른 유저의 쿠폰 발급을 막지 않도록 try-catch 처리.
				try {
					long userId = Long.parseLong(userIdValue);
					couponIssueProcessor.process(couponId, userId);
				} catch (Exception e) {
					log.error(
						"Unexpected coupon processing failure. couponId={}, userId={}",
						couponId,
						userIdValue,
						e
					);
				}
			}
		}

		cleanupEndedEvents();
	}

	// 종료 후 유예가 지났고 미완료 요청이 없는 이벤트만 복구 대상에서 뺀다.
	private void cleanupEndedEvents() {
		long threshold = clock.millis() - CLEANUP_GRACE_MILLIS;

		for (long couponId : activeCouponRegistry.findEndedBefore(threshold)) {
			try {
				if (store.countPending(couponId) > 0) {
					continue;
				}

				// 순서 중요: 만료를 먼저 건다. 중간에 실패해도 목록에 남아 다음 주기에 다시 시도된다.
				store.expireAfterEnd(couponId);
				activeCouponRegistry.remove(couponId);
				log.info("Ended coupon event cleaned up. couponId={}", couponId);
			} catch (Exception e) {
				log.error("Failed to clean up ended coupon event. couponId={}", couponId, e);
			}
		}
	}
}
