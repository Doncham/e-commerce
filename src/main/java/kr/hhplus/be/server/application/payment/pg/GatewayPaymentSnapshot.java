package kr.hhplus.be.server.application.payment.pg;

import java.time.LocalDateTime;
import java.util.Objects;

import lombok.Builder;

@Builder
public record GatewayPaymentSnapshot(
	String status,
	String paymentKey,
	String pgOrderId,
	Long amount,
	LocalDateTime approvedAt,
	String failureCode,
	String failureMessage
) {
	public void validateAgainst(PaymentConfirmCommand command) {
		if (status == null || status.isBlank()
			|| paymentKey == null || pgOrderId == null || amount == null
			|| !Objects.equals(paymentKey, command.getPaymentKey())
			|| !Objects.equals(pgOrderId, command.getPgOrderId())
			|| amount.longValue() != command.getAmount()) {
			throw new IllegalStateException("PG payment identity/amount mismatch");
		}
	}
}