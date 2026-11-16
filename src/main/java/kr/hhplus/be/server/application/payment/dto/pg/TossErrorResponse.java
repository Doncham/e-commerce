package kr.hhplus.be.server.application.payment.dto.pg;

public record TossErrorResponse(
	String code,
	String message
) {
}