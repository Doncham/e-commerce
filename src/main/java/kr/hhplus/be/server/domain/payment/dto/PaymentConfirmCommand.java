package kr.hhplus.be.server.domain.payment.dto;

import kr.hhplus.be.server.application.payment.pg.PaymentGatewayType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
public class PaymentConfirmCommand {

	private Long paymentId;
	private Long orderId;

	private PaymentGatewayType gatewayType;

	private String paymentKey;
	private String pgOrderId;

	private Long amount;

	private String confirmIdempotencyKey;

	@Builder
	public PaymentConfirmCommand(Long paymentId, Long orderId, PaymentGatewayType gatewayType, String paymentKey,
		String pgOrderId, Long amount, String confirmIdempotencyKey) {
		this.paymentId = paymentId;
		this.orderId = orderId;
		this.gatewayType = gatewayType;
		this.paymentKey = paymentKey;
		this.pgOrderId = pgOrderId;
		this.amount = amount;
		this.confirmIdempotencyKey = confirmIdempotencyKey;
	}
}