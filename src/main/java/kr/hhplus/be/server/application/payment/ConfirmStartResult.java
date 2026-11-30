package kr.hhplus.be.server.application.payment;

import kr.hhplus.be.server.api.payment.request.PayResponse;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConfirmStartResult {
	private enum Type {
		STARTED,
		PROCESSING,
		COMPLETED
	}

	private Type type;

	private PaymentConfirmCommand command;
	private PayResponse response;

	public boolean isStarted() {
		return type == Type.STARTED;
	}

	public boolean isProcessing() {
		return type == Type.PROCESSING;
	}

	public boolean isCompleted() {
		return type == Type.COMPLETED;
	}

	public static ConfirmStartResult started(
		PaymentConfirmCommand command
	) {
		return new ConfirmStartResult(
			Type.STARTED,
			command,
			null
		);
	}

	public static ConfirmStartResult processing(
		PayResponse response
	) {
		return new ConfirmStartResult(
			Type.PROCESSING,
			null,
			response
		);
	}

	public static ConfirmStartResult completed(
		PayResponse response
	) {
		return new ConfirmStartResult(
			Type.COMPLETED,
			null,
			response
		);
	}
}
