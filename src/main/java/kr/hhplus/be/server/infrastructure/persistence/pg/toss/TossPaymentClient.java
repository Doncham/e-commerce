package kr.hhplus.be.server.infrastructure.persistence.pg.toss;

import java.io.IOException;

import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto.TossConfirmRequest;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto.TossConfirmResponse;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto.TossErrorResponse;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception.TossApiException;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TossPaymentClient {

	private final RestClient tossRestClient;
	private final ObjectMapper objectMapper;

	public TossConfirmResponse confirm(PaymentConfirmCommand command) {
		var response = tossRestClient.post()
			.uri("/v1/payments/confirm")
			// API 서버와 복구 서버 모두 저장된 동일 키로 승인 요청한다.
			.header("Idempotency-Key", command.getConfirmIdempotencyKey())
			.contentType(MediaType.APPLICATION_JSON)
			.accept(MediaType.APPLICATION_JSON)
			.body(TossConfirmRequest.from(command))
			.retrieve()
			.onStatus(HttpStatusCode::isError, this::handleError)
			.body(TossConfirmResponse.class);

		return requireBody(response);
	}

	public TossConfirmResponse lookup(String paymentKey) {
		TossConfirmResponse response = tossRestClient.get()
			.uri("/v1/payments/{paymentKey}", paymentKey)
			.accept(MediaType.APPLICATION_JSON)
			.retrieve()
			.onStatus(HttpStatusCode::isError, this::handleError)
			.body(TossConfirmResponse.class);

		return requireBody(response);
	}

	private TossConfirmResponse requireBody(TossConfirmResponse response) {
		if (response == null) {
			throw new IllegalStateException("Toss returned an empty payment response");
		}
		return response;
	}

	private void handleError(HttpRequest request, ClientHttpResponse response) throws IOException {
		int status = response.getStatusCode().value();
		TossErrorResponse error;

		try {
			error = objectMapper.readValue(response.getBody(), TossErrorResponse.class);
		} catch (Exception e) {
			throw new TossApiException(status, "UNKNOWN_TOSS_ERROR",
				"Failed to parse Toss error response.");
		}

		if (error == null || error.code() == null || error.code().isBlank()) {
			throw new TossApiException(status, "UNKNOWN_TOSS_ERROR",
				"Toss error response has no error code.");
		}
		throw new TossApiException(status, error.code(), error.message());
	}

}