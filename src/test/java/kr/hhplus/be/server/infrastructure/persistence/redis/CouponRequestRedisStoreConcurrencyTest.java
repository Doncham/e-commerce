package kr.hhplus.be.server.infrastructure.persistence.redis;

import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.test.context.ActiveProfiles;

/**
 * 여러 워커(스레드)가 동시에 선점해도 같은 요청을 두 번 가져가지 않는지 실제 Redis로 확인한다.
 * 선점 스크립트(coupon-claim.lua)가 조회와 임대 설정을 한 번에 처리하기 때문에 성립해야 하는 성질이다.
 */
@SpringBootTest
@ActiveProfiles("test")
class CouponRequestRedisStoreConcurrencyTest {

	private static final long COUPON_ID = 9101L;
	private static final int REQUEST_COUNT = 2_000;
	private static final int WORKER_COUNT = 8;
	private static final int CLAIM_SIZE = 100;

	@Autowired
	private CouponRequestRedisStore store;

	@Autowired
	private StringRedisTemplate redis;

	@BeforeEach
	void setUp() {
		redis.delete(CouponRedisKeys.reqKey(COUPON_ID));
	}

	@AfterEach
	void tearDown() {
		redis.delete(CouponRedisKeys.reqKey(COUPON_ID));
	}

	@Test
	@DisplayName("워커 여러 개가 동시에 선점해도 모든 요청을 정확히 한 번씩만 가져간다")
	void given_manyWorkers_when_claimConcurrently_then_everyRequestClaimedExactlyOnce() throws Exception {
		seedOldRequests(REQUEST_COUNT);

		ConcurrentLinkedQueue<String> claimed = new ConcurrentLinkedQueue<>();
		long elapsedMillis = runWorkers(claimed);

		// 동시에 여러 워커가 실행되더라도 중복으로 memberId를 가져오지 않는다.
		List<String> all = new ArrayList<>(claimed);
		Set<String> distinct = new HashSet<>(all);
		int duplicates = all.size() - distinct.size();

		System.out.printf(
			"[concurrent-claim] workers=%d, requests=%d, claimed=%d, distinct=%d, duplicates=%d, elapsedMs=%d%n",
			WORKER_COUNT, REQUEST_COUNT, all.size(), distinct.size(), duplicates, elapsedMillis
		);

		assertThat(duplicates).isZero();
		assertThat(distinct).hasSize(REQUEST_COUNT);
	}

	@Test
	@DisplayName("선점된 요청은 임대 중이라 모든 워커가 끝난 뒤 다시 선점해도 비어 있다")
	void given_allClaimed_when_claimAgain_then_leaseBlocksReclaim() throws Exception {
		seedOldRequests(REQUEST_COUNT);
		runWorkers(new ConcurrentLinkedQueue<>());

		assertThat(store.claim(COUPON_ID, CLAIM_SIZE)).isEmpty();

		// 모든 요청의 score가 임대 만료 시각(현재 시각 이후)으로 바뀌었다.
		long now = redisNowMillis();
		Set<TypedTuple<String>> scores = redis.opsForZSet()
			.rangeWithScores(CouponRedisKeys.reqKey(COUPON_ID), 0, -1);
		assertThat(scores).hasSize(REQUEST_COUNT);
		assertThat(scores).allSatisfy(tuple -> assertThat(tuple.getScore()).isGreaterThan((double) now));
	}

	// 모든 워커를 같은 시점에 시작시키고, 더 가져갈 요청이 없을 때까지 선점을 반복한다.
	private long runWorkers(ConcurrentLinkedQueue<String> claimed) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(WORKER_COUNT);
		CountDownLatch ready = new CountDownLatch(WORKER_COUNT);
		CountDownLatch start = new CountDownLatch(1);

		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < WORKER_COUNT; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					while (true) {
						List<String> batch = store.claim(COUPON_ID, CLAIM_SIZE);
						if (batch.isEmpty()) {
							return null;
						}
						claimed.addAll(batch);
					}
				}));
			}
			// 모든 스레드가 준비될 때까지 대기
			ready.await();
			long begin = System.nanoTime();
			start.countDown();
			for (Future<?> future : futures) {
				future.get(60, TimeUnit.SECONDS);
			}
			return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
		} finally {
			pool.shutdownNow();
		}
	}

	// 선점 지연(60초)을 넘긴 요청을 한꺼번에 넣는다.
	private void seedOldRequests(int count) {
		double oldScore = redisNowMillis() - 61_000;
		Set<TypedTuple<String>> tuples = new HashSet<>();
		for (int i = 1; i <= count; i++) {
			tuples.add(new DefaultTypedTuple<>(String.valueOf(i), oldScore));
		}
		redis.opsForZSet().add(CouponRedisKeys.reqKey(COUPON_ID), tuples);
	}

	private long redisNowMillis() {
		return redis.execute(new DefaultRedisScript<>(
			"local t = redis.call('TIME') "
				+ "return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)",
			Long.class
		), List.of());
	}
}
