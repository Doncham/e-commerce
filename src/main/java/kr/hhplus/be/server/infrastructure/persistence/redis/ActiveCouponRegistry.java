package kr.hhplus.be.server.infrastructure.persistence.redis;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 워커가 복구를 확인할 선착순 쿠폰 목록(coupon:event:keys). ZSET이며 member는 couponId,
 * score는 이벤트 종료 시각(epoch ms)이다. 접수 스크립트도 이 score로 종료를 판단한다.
 * 목록이 만료되면 미완료 요청을 찾지 못하므로 TTL을 두지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ActiveCouponRegistry {

	private final StringRedisTemplate redis;

	// 다시 등록하면 종료 시각만 바뀐다.
	public void register(long couponId, long endAtMillis) {
		redis.opsForZSet().add(
			CouponRedisKeys.eventCouponKey(),
			String.valueOf(couponId),
			endAtMillis
		);
	}

	public List<Long> getActiveCouponIds() {
		return toCouponIds(redis.opsForZSet().range(CouponRedisKeys.eventCouponKey(), 0, -1));
	}

	// 종료 시각이 thresholdMillis 이하인 쿠폰
	public List<Long> findEndedBefore(long thresholdMillis) {
		return toCouponIds(redis.opsForZSet().rangeByScore(
			CouponRedisKeys.eventCouponKey(),
			Double.NEGATIVE_INFINITY,
			thresholdMillis
		));
	}

	public void remove(long couponId) {
		redis.opsForZSet().remove(CouponRedisKeys.eventCouponKey(), String.valueOf(couponId));
	}

	private List<Long> toCouponIds(Collection<String> members) {
		if (members == null || members.isEmpty()) {
			return List.of();
		}

		List<Long> couponIds = new ArrayList<>(members.size());
		for (String member : members) {
			try {
				long couponId = Long.parseLong(member);
				if (couponId > 0) {
					couponIds.add(couponId);
				}
			} catch (NumberFormatException ignore) {
				// 잘못된 값 하나가 다른 쿠폰의 복구를 막지 않도록 건너뛴다.
				log.error("이상한 이벤트 쿠폰 번호가 존재합니다. couponId={}", member);
			}
		}
		return couponIds;
	}
}
