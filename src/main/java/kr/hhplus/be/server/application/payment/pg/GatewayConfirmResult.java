package kr.hhplus.be.server.application.payment.pg;

import java.time.LocalDateTime;

public sealed interface GatewayConfirmResult {

	record Success(
		String paymentKey,
		LocalDateTime approvedAt
	) implements GatewayConfirmResult {}

	record DefiniteFailure(
		String code,
		String message
	) implements GatewayConfirmResult {}

	record RetryableFailure(
		String code,
		String message
	) implements GatewayConfirmResult {}

	record Expired(
		String code,
		String message
	) implements GatewayConfirmResult {}

	record Unknown(
		String message
	) implements GatewayConfirmResult {}
}
