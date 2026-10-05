package kr.hhplus.be.server.application.firstcomeCoupon.worker;

import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.hhplus.be.server.application.firstcomeCoupon.CouponIssueProcessor;
import kr.hhplus.be.server.application.firstcomeCoupon.CouponRedisKeys;
import kr.hhplus.be.server.application.firstcomeCoupon.CouponRequestStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class FirstComeCouponWorker {
	private static final int CLAIM_SIZE = 100;

	private final StringRedisTemplate redis;
	private final CouponRequestStore couponRequestStore;
	private final CouponIssueProcessor couponIssueProcessor;

	@Scheduled(fixedDelay = 1000)
	public void recover() {
		// event 진행 중인 couponId들을 가져오기
		Set<String> couponIdSet = redis.opsForSet().members(CouponRedisKeys.eventCouponKey());

		if(couponIdSet == null || couponIdSet.isEmpty()) return;

		for (String couponIdValue : couponIdSet) {
			long couponId = Long.parseLong(couponIdValue);

			List<String> claimedUsers =
				couponRequestStore.claim(
					couponId,
					CLAIM_SIZE
				);

			for (String userIdValue : claimedUsers) {

				long userId = Long.parseLong(userIdValue);

				couponIssueProcessor.process(
					couponId,
					userId
				);
			}
		}

	}
}
