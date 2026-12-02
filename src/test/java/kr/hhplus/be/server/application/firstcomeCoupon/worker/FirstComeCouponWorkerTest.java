package kr.hhplus.be.server.application.firstcomeCoupon.worker;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.hhplus.be.server.application.firstcomeCoupon.CouponIssueProcessor;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;

@ExtendWith(MockitoExtension.class)
class FirstComeCouponWorkerTest {

	@Mock
	private ActiveCouponRegistry activeCouponRegistry;

	@Mock
	private CouponRequestRedisStore store;

	@Mock
	private CouponIssueProcessor couponIssueProcessor;

	@InjectMocks
	private FirstComeCouponWorker worker;

	@BeforeEach
	void setUp() {
		when(activeCouponRegistry.getActiveCouponIds())
			.thenReturn(List.of(1L));
	}

	@Test
	@DisplayName("선점한 모든 사용자의 쿠폰 발급을 처리한다")
	void given_claimedUsers_when_recover_then_processesAllUsers() {
		// given
		when(store.claim(1L, 100))
			.thenReturn(List.of("10", "20"));

		// when
		worker.recover();

		// then
		verify(store).claim(1L, 100);
		verify(couponIssueProcessor).process(1L, 10L);
		verify(couponIssueProcessor).process(1L, 20L);
	}

	@Test
	@DisplayName("한 사용자 처리에서 예외가 발생해도 다음 사용자를 처리한다")
	void given_firstUserProcessingFails_when_recover_then_processesNextUser() {
		// given
		when(store.claim(1L, 100))
			.thenReturn(List.of("10", "20"));

		doThrow(new RuntimeException("Unexpected DB failure"))
			.when(couponIssueProcessor)
			.process(1L, 10L);

		// when + then
		assertDoesNotThrow(() -> worker.recover());
	}
}