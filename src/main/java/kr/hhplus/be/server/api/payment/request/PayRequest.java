package kr.hhplus.be.server.api.payment.request;

import kr.hhplus.be.server.application.payment.pg.PaymentGatewayType;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class PayRequest {
	private Long userId;
	private Long orderId;
	private String paymentKey;
	private String confirmIdempotencyKey;

	private PayRequest(
		Long userId,
		Long orderId,
		String paymentKey,
		String confirmIdempotencyKey
	) {
		this.userId = userId;
		this.orderId = orderId;
		this.paymentKey = paymentKey;
		this.confirmIdempotencyKey = confirmIdempotencyKey;
	}

	public static PayRequest of(
		Long userId,
		Long orderId,
		String paymentKey,
		String confirmIdempotencyKey
	) {
		return new PayRequest(userId, orderId, paymentKey, confirmIdempotencyKey);
	}
}
