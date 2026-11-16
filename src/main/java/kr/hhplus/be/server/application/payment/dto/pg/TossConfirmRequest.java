package kr.hhplus.be.server.application.payment.dto.pg;

import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;

public record TossConfirmRequest(
	String paymentKey,
	String orderId,
	Long amount
) {

	public static TossConfirmRequest from(
		PaymentConfirmCommand command
	) {
		return new TossConfirmRequest(
			command.getPaymentKey(),
			command.getPgOrderId(),
			command.getAmount()
		);
	}
}