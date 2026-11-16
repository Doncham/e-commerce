package kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception;

import lombok.Getter;

@Getter
public class TossApiException extends RuntimeException {

	private final int httpStatus;
	private final String code;
	private final String errorMessage;

	public TossApiException(
		int httpStatus,
		String code,
		String errorMessage
	) {
		super(
			"Toss API error. "
				+ "status=" + httpStatus
				+ ", code=" + code
				+ ", message=" + errorMessage
		);

		this.httpStatus = httpStatus;
		this.code = code;
		this.errorMessage = errorMessage;
	}
}