package kr.hhplus.be.server.application.firstcomeCoupon.worker;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.hhplus.be.server.application.firstcomeCoupon.CouponIssueProcessor;
import kr.hhplus.be.server.infrastructure.persistence.redis.ActiveCouponRegistry;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRequestRedisStore;

@ExtendWith(MockitoExtension.class)
class FirstComeCouponWorkerTest {

	private static final Clock CLOCK =
		Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC);
	// 종료 후 10분이 지난 쿠폰만 정리 대상이다.
	private static final long CLEANUP_THRESHOLD = CLOCK.millis() - 600_000L;

	@Mock
	private ActiveCouponRegistry activeCouponRegistry;

	@Mock
	private CouponRequestRedisStore store;

	@Mock
	private CouponIssueProcessor couponIssueProcessor;

	private FirstComeCouponWorker worker;

	@BeforeEach
	void setUp() {
		worker = new FirstComeCouponWorker(activeCouponRegistry, store, couponIssueProcessor, CLOCK);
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

	@Test
	@DisplayName("종료 후 유예가 지나고 미완료 요청이 없으면 목록에서 제거하고 키에 TTL을 건다")
	void given_endedCouponWithoutPending_when_recover_then_expiresThenRemoves() {
		when(activeCouponRegistry.findEndedBefore(CLEANUP_THRESHOLD)).thenReturn(List.of(1L));
		when(store.countPending(1L)).thenReturn(0L);

		worker.recover();

		InOrder order = inOrder(store, activeCouponRegistry);
		order.verify(store).expireAfterEnd(1L);
		order.verify(activeCouponRegistry).remove(1L);
	}

	@Test
	@DisplayName("미완료 요청이 남아 있으면 종료된 이벤트도 목록에 둔다")
	void given_endedCouponWithPending_when_recover_then_keepsIt() {
		when(activeCouponRegistry.findEndedBefore(CLEANUP_THRESHOLD)).thenReturn(List.of(1L));
		when(store.countPending(1L)).thenReturn(2L);

		worker.recover();

		verify(activeCouponRegistry, never()).remove(anyLong());
		verify(store, never()).expireAfterEnd(anyLong());
	}

	@Test
	@DisplayName("한 쿠폰의 정리가 실패해도 다른 쿠폰은 정리한다")
	void given_cleanupFailsForOne_when_recover_then_cleansOthers() {
		when(activeCouponRegistry.findEndedBefore(CLEANUP_THRESHOLD)).thenReturn(List.of(1L, 2L));
		when(store.countPending(1L)).thenThrow(new RuntimeException("redis down"));
		when(store.countPending(2L)).thenReturn(0L);

		assertDoesNotThrow(() -> worker.recover());

		verify(activeCouponRegistry).remove(2L);
		verify(activeCouponRegistry, never()).remove(1L);
	}
}
