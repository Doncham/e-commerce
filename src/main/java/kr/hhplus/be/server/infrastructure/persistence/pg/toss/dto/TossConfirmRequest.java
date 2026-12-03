package kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto;

import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;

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