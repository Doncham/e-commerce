package kr.hhplus.be.server.application.payment.dto.pg;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TossConfirmResponse(
	String paymentKey,
	String status,
	OffsetDateTime approvedAt // ex) 2022-01-01T00:00:00+09:00
) {
}