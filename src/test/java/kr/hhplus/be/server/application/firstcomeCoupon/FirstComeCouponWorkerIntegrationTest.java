package kr.hhplus.be.server.application.firstcomeCoupon;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.hhplus.be.server.application.firstcomeCoupon.worker.FirstComeCouponWorker;
import kr.hhplus.be.server.domain.usercoupon.UserCoupon;
import kr.hhplus.be.server.infrastructure.persistence.redis.CouponRedisKeys;
import kr.hhplus.be.server.infrastructure.persistence.userCoupon.UserCouponRepository;

@SpringBootTest
@ActiveProfiles("test")
class FirstComeCouponWorkerIntegrationTest {

	private static final int COUPON_ID = 1;
	private static final long USER_ID = 100L;

	@Autowired
	private FirstComeCouponWorker worker;

	@Autowired
	private StringRedisTemplate redis;

	@MockitoBean
	private UserCouponRepository userCouponRepository;

	@BeforeEach
	void setUp() {
		deleteTestKeys();

		// 종료 시각이 먼 미래인 진행 중 이벤트
		redis.opsForZSet().add(
			CouponRedisKeys.eventCouponKey(),
			String.valueOf(COUPON_ID),
			4_000_000_000_000.0
		);
	}

	@AfterEach
	void tearDown() {
		deleteTestKeys();
	}

	@Test
	@DisplayName("발급 성공 시 완료 처리하고 다음 실행에서는 재발급하지 않는다")
	void given_pendingRequest_when_recoverTwice_then_issuesOnlyOnce() {
		// given
		addClaimableRequest(USER_ID);

		// when
		worker.recover();

		// then
		verify(userCouponRepository).saveAndFlush(any(UserCoupon.class));
		assertThat(scoreOf(USER_ID)).isEqualTo(1.0);

		// when
		worker.recover();

		// then: 완료된 요청은 다시 처리하지 않는다
		verify(userCouponRepository, times(1))
			.saveAndFlush(any(UserCoupon.class));
	}

	@Test
	@DisplayName("중복 예외가 발생해도 이미 발급된 요청이면 완료 처리한다")
	void given_alreadyIssuedRequest_when_recover_then_marksCompleted() {
		// given
		addClaimableRequest(USER_ID);

		doThrow(new DataIntegrityViolationException("duplicate"))
			.when(userCouponRepository)
			.saveAndFlush(any(UserCoupon.class));

		when(userCouponRepository.existsByCouponIdAndUserId(
			COUPON_ID,
			USER_ID
		)).thenReturn(true);

		// when
		worker.recover();

		// then
		verify(userCouponRepository).saveAndFlush(any(UserCoupon.class));
		verify(userCouponRepository).existsByCouponIdAndUserId(
			COUPON_ID,
			USER_ID
		);

		assertThat(scoreOf(USER_ID)).isEqualTo(1.0);
	}

	@Test
	@DisplayName("발급 실패 시 미완료로 남기고 임대 만료 후 재처리한다")
	void given_issueFails_when_leaseExpiresAndRecover_then_retriesAndCompletes() {
		// given
		addClaimableRequest(USER_ID);

		// 첫 번째 저장은 실패, 두 번째 저장은 성공
		when(userCouponRepository.saveAndFlush(any(UserCoupon.class)))
			.thenThrow(new RuntimeException("db down"))
			.thenAnswer(invocation -> invocation.getArgument(0));

		// when
		worker.recover();

		// then: 완료 상태가 아니라 선점 시 설정한 임대 시각이 남는다
		assertThat(scoreOf(USER_ID)).isGreaterThan(2.0);
		verify(userCouponRepository, times(1))
			.saveAndFlush(any(UserCoupon.class));

		// given: 기다리는 대신 score를 과거로 바꿔 임대 만료를 재현한다
		addClaimableRequest(USER_ID);

		// when
		worker.recover();

		// then
		verify(userCouponRepository, times(2))
			.saveAndFlush(any(UserCoupon.class));

		assertThat(scoreOf(USER_ID)).isEqualTo(1.0);
	}

	private void addClaimableRequest(long userId) {
		// Lua의 조회 범위는 2 <= score <= Redis 현재 시각 - 1분이다.
		redis.opsForZSet().add(
			CouponRedisKeys.reqKey(COUPON_ID),
			String.valueOf(userId),
			2.0
		);
	}

	private Double scoreOf(long userId) {
		return redis.opsForZSet().score(
			CouponRedisKeys.reqKey(COUPON_ID),
			String.valueOf(userId)
		);
	}

	private void deleteTestKeys() {
		redis.opsForZSet().remove(
			CouponRedisKeys.eventCouponKey(),
			String.valueOf(COUPON_ID)
		);

		redis.delete(List.of(
			CouponRedisKeys.reqKey(COUPON_ID)
		));
	}
}