package kr.hhplus.be.server.infrastructure.persistence.pg.toss;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.hhplus.be.server.application.payment.dto.pg.TossConfirmRequest;
import kr.hhplus.be.server.application.payment.dto.pg.TossConfirmResponse;
import kr.hhplus.be.server.application.payment.dto.pg.TossErrorResponse;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception.TossApiException;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TossPaymentClient {

	private final RestClient tossRestClient;
	private final ObjectMapper objectMapper;

	public TossConfirmResponse confirm(
		PaymentConfirmCommand command
	) {
		TossConfirmRequest request =
			TossConfirmRequest.from(command);

		return tossRestClient.post()
			.uri("/v1/payments/confirm")

			/*
			 * 동일 승인 요청은 항상
			 * 동일 confirmIdempotencyKey 사용
			 */
			.header(
				"Idempotency-Key",
				command.getConfirmIdempotencyKey()
			)

			.contentType(MediaType.APPLICATION_JSON)
			.body(request)

			.retrieve()

			.onStatus(
				HttpStatusCode::isError,
				(httpRequest, response) -> {

					TossErrorResponse error;

					try {
						error =
							objectMapper.readValue(
								response.getBody(),
								TossErrorResponse.class
							);
					} catch (Exception e) {

						throw new TossApiException(
							response
								.getStatusCode()
								.value(),
							"UNKNOWN_TOSS_ERROR",
							"Failed to parse Toss error response."
						);
					}

					throw new TossApiException(
						response
							.getStatusCode()
							.value(),
						error.code(),
						error.message()
					);
				}
			)
			.body(TossConfirmResponse.class);
	}
}