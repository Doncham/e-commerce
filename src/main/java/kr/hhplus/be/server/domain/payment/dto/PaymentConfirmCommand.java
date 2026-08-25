package kr.hhplus.be.server.domain.payment.dto;

import kr.hhplus.be.server.application.payment.pg.PaymentGatewayType;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class PaymentConfirmCommand {

	private Long paymentId;
	private Long orderId;

	private PaymentGatewayType gatewayType;

	private String paymentKey;
	private String pgOrderId;

	private Long amount;

	private String confirmIdempotencyKey;
}