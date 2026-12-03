package kr.hhplus.be.server.api.firstcomecoupon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.hhplus.be.server.application.firstcomeCoupon.FirstComeCouponEventService;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ErrorCode;

// 관리자용: 선착순 이벤트를 시작한다.
@RestController
@RequestMapping("/api/v1/first-come-coupons")
public class FirstComeCouponEventController {

	private final FirstComeCouponEventService eventService;
	private final String internalToken;

	public FirstComeCouponEventController(
		FirstComeCouponEventService eventService,
		@Value("${app.internal.token:}") String internalToken
	) {
		this.eventService = eventService;
		this.internalToken = internalToken;
	}

	@PostMapping("/{couponId}/start")
	public ResponseEntity<Void> start(
		@PathVariable long couponId,
		@RequestHeader(value = "X-Internal-Token", required = false) String token
	) {
		validateToken(token);

		eventService.start(couponId);

		return ResponseEntity.noContent().build();
	}

	private void validateToken(String token) {
		// 토큰이 설정되지 않은 서버에서는 모든 요청을 거절한다.
		if (internalToken.isBlank() || token == null ||
			!MessageDigest.isEqual(
				internalToken.getBytes(StandardCharsets.UTF_8),
				token.getBytes(StandardCharsets.UTF_8)
			)
		) {
			throw BusinessException.of(ErrorCode.INVALID_INTERNAL_TOKEN);
		}
	}
}
