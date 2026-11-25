package kr.hhplus.be.server.application.payment.dto.pg;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TossConfirmResponse(
	String paymentKey,
	String orderId,
	String status,
	Long totalAmount,
	OffsetDateTime approvedAt,
	Failure failure
) {
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Failure(String code, String message) {}
}