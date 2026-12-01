package kr.hhplus.be.server.application.firstcomeCoupon;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class CouponIssueProcessor {

	private final CouponIssueTxService issueService;
	private final CouponRequestRedisStore store;

	public void process(long couponId, long userId) {
		try {
			issueService.issue(couponId, userId);
		} catch (DataIntegrityViolationException e) {

			if (!issueService.alreadyIssued(couponId, userId)) {

				log.error(
					"Unexpected constraint violation. couponId={}, userId={}",
					couponId,
					userId,
					e
				);

				return;
			}

			// 이미 발급된 요청
			// 이전 실행에서 DB commit 후 Redis 완료 처리 전에
			// 장애가 났을 가능성이 있음.
			log.info(
				"Coupon already issued. couponId={}, userId={}",
				couponId,
				userId
			);

		} catch (Exception e) {

			log.warn(
				"Failed to issue coupon. couponId={}, userId={}",
				couponId,
				userId,
				e
			);

			return;
		}

		try {
			// score 1로 변경
			store.complete(couponId, userId);

		} catch (Exception e) {

			log.warn(
				"DB issued but failed to mark Redis completed. couponId={}, userId={}",
				couponId,
				userId,
				e
			);
		}
	}
}