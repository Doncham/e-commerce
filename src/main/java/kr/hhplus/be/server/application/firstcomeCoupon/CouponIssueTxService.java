package kr.hhplus.be.server.application.firstcomeCoupon;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import kr.hhplus.be.server.domain.usercoupon.UserCoupon;
import kr.hhplus.be.server.infrastructure.persistence.userCoupon.UserCouponRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CouponIssueTxService {

	private final UserCouponRepository userCouponRepository;

	@Transactional(
		propagation = Propagation.REQUIRES_NEW
	)
	public void issue(
		long couponId,
		long userId
	) {

		userCouponRepository.saveAndFlush(
			UserCoupon.createUserCoupon(
				userId,
				couponId
			)
		);
	}

	@Transactional(readOnly = true)
	public boolean alreadyIssued(
		long couponId,
		long userId
	) {

		return userCouponRepository
			.existsByCouponIdAndUserId(
				couponId,
				userId
			);
	}
}