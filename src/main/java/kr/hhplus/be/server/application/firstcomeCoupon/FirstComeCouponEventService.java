package kr.hhplus.be.server.application.firstcomeCoupon;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Service;

import kr.hhplus.be.server.domain.coupon.Coupon;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.coupon.CouponRepository;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class FirstComeCouponEventService {
	// Coupon의 startAt, endAt은 한국 시간이다.
	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private final CouponRepository couponRepository;
	private final ActiveCouponRegistry activeCouponRegistry;
	private final CouponRequestRedisStore store;
	private final Clock clock;

	public void start(long couponId) {
		Coupon coupon = couponRepository.findById(couponId)
			.orElseThrow(() -> BusinessException.of(
				ErrorCode.COUPON_NOT_FOUND,
				"couponId=" + couponId
			));

		if (!coupon.canStartEvent(LocalDateTime.now(clock.withZone(KST)))) {
			throw BusinessException.of(
				ErrorCode.COUPON_EVENT_NOT_STARTABLE,
				"couponId=" + couponId
			);
		}

		// 순서 중요: 수량을 설정하면 접수가 열리므로, 대상 등록을 먼저 한다.
		long endAtMillis = coupon.getEndAt().atZone(KST).toInstant().toEpochMilli();
		activeCouponRegistry.register(couponId, endAtMillis);
		store.initializeQuantity(couponId, coupon.getIssueLimit());

		log.info(
			"First-come coupon event started. couponId={}, quantity={}",
			couponId,
			coupon.getIssueLimit()
		);
	}
}
