package kr.hhplus.be.server.infrastructure.persistence.redis;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 워커가 복구를 확인할 선착순 쿠폰 목록(coupon:event:keys).
 * 목록이 만료되면 미완료 요청을 찾지 못하므로 TTL을 두지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ActiveCouponRegistry {

	private final StringRedisTemplate redis;

	public void register(long couponId) {
		redis.opsForSet().add(
			CouponRedisKeys.eventCouponKey(),
			String.valueOf(couponId)
		);
	}

	public List<Long> getActiveCouponIds() {
		Set<String> members = redis.opsForSet().members(CouponRedisKeys.eventCouponKey());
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
				log.error("이상한 이벤트 쿠폰 번호가 존재합니다. coupponId={}", member);
			}
		}
		return couponIds;
	}
}
