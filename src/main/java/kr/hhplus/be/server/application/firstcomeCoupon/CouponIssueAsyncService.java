package kr.hhplus.be.server.application.firstcomeCoupon;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CouponIssueAsyncService {
	private final CouponIssueProcessor couponIssueProcessor;

	@Async("couponIssueExecutor")
	public void issueAsync(long userId, long couponId) {
		couponIssueProcessor.process(couponId, userId);
	}
}
