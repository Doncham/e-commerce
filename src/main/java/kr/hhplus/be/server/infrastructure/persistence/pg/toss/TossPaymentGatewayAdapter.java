package kr.hhplus.be.server.infrastructure.persistence.pg.toss;

import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;

import kr.hhplus.be.server.api.payment.request.PaymentGatewayRequest;
import kr.hhplus.be.server.api.payment.response.PaymentGatewayResponse;
import kr.hhplus.be.server.application.payment.dto.pg.TossConfirmResponse;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelRequest;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelResponse;
import kr.hhplus.be.server.domain.payment.PaymentGatewayPort;
import kr.hhplus.be.server.domain.payment.dto.GatewayConfirmResult;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception.TossApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class TossPaymentGatewayAdapter implements PaymentGatewayPort {

	private final TossPaymentClient tossPaymentClient;

	@Override
	public PaymentGatewayResponse requestPayment(PaymentGatewayRequest request) {
		return null;
	}

	@Override
	public PaymentGatewayCancelResponse cancel(PaymentGatewayCancelRequest request) {
		return null;
	}

	@Override
	public GatewayConfirmResult confirm(
		PaymentConfirmCommand command
	) {
		try {
			TossConfirmResponse response =
				tossPaymentClient.confirm(command);

			return mapSuccess(response);

		} catch (TossApiException e) {

			return mapApiError(e);

		} catch (ResourceAccessException e) {

			/*
			 * ReadTimeout
			 * ConnectTimeout
			 * Connection reset
			 *
			 * 요청이 PG에서 처리됐는지
			 * 확실히 판단할 수 없으므로
			 * FAILED 처리하지 않는다.
			 */
			log.warn(
				"Toss payment confirmation network error. "
					+ "paymentId={}, paymentKey={}",
				command.getPaymentId(),
				command.getPaymentKey(),
				e
			);

			return new GatewayConfirmResult.Unknown(
				"Toss payment confirmation outcome is unknown."
			);

		} catch (Exception e) {

			/*
			 * 우리가 예상하지 못한 Adapter 오류도
			 * 결제 FAILED로 바꾸면 안 된다.
			 */
			log.error(
				"Unexpected Toss payment confirmation error. "
					+ "paymentId={}, paymentKey={}",
				command.getPaymentId(),
				command.getPaymentKey(),
				e
			);

			return new GatewayConfirmResult.Unknown(
				"Unexpected error while confirming Toss payment."
			);
		}
	}

	private GatewayConfirmResult mapSuccess(
		TossConfirmResponse response
	) {
		/*
		 * 현재 프로젝트는 즉시 승인되는
		 * 일반 결제만 지원한다고 가정.
		 *
		 * Toss DONE = 승인 완료
		 */
		if (!"DONE".equals(response.status())) {

			log.warn(
				"Unexpected Toss success response status. "
					+ "paymentKey={}, status={}",
				response.paymentKey(),
				response.status()
			);

			return new GatewayConfirmResult.Unknown(
				"Unexpected Toss payment status: "
					+ response.status()
			);
		}

		if (response.approvedAt() == null) {
			return new GatewayConfirmResult.Unknown(
				"Toss DONE payment has no approvedAt."
			);
		}

		return new GatewayConfirmResult.Success(
			response.paymentKey(),
			response.approvedAt().toLocalDateTime()
		);
	}

	private GatewayConfirmResult mapApiError(TossApiException e) {
		String code = e.getCode();
		String message = e.getErrorMessage();

		return switch (code) {

			/*
			 * =========================
			 * 결제 자체가 확실히 실패
			 * =========================
			 */

			case "REJECT_CARD_PAYMENT",
				"REJECT_ACCOUNT_PAYMENT",
				"REJECT_CARD_COMPANY",
				"EXCEED_MAX_AUTH_COUNT",
				"NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN_BELOW_AMOUNT" ->

				new GatewayConfirmResult.DefiniteFailure(
					code,
					message
				);


			/*
			 * =========================
			 * 결제 세션 만료
			 * =========================
			 */

			case "NOT_FOUND_PAYMENT_SESSION" ->

				new GatewayConfirmResult.Expired(
					code,
					message
				);


			/*
			 * =========================
			 * Toss가 명시적으로
			 * 일시적 오류라고 알려준 경우
			 * =========================
			 */

			case "PROVIDER_ERROR",
				"FAILED_INTERNAL_SYSTEM_PROCESSING",
				"FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING",
				"FAILED_CARD_COMPANY_RESPONSE",
				"IDEMPOTENT_REQUEST_PROCESSING" ->

				new GatewayConfirmResult.RetryableFailure(
					code,
					message
				);


			/*
			 * =========================
			 * 이미 처리됐을 가능성이 있음
			 *
			 * 바로 FAILED 처리 금지.
			 * 조회/reconciliation 필요
			 * =========================
			 */

			case "ALREADY_PROCESSED_PAYMENT" ->

				new GatewayConfirmResult.Unknown(
					code + ": " + message
				);


			/*
			 * =========================
			 * 나머지는 보수적으로 Unknown
			 * =========================
			 *
			 * 새로운 Toss 에러 코드가 추가됐는데
			 * 실수로 FAILED 처리하는 것보다
			 * CONFIRMING을 유지하는 것이 안전하다.
			 */

			default -> {
				log.error(
					"Unclassified Toss payment error. "
						+ "status={}, code={}, message={}",
					e.getHttpStatus(),
					code,
					message
				);

				yield new GatewayConfirmResult.Unknown(
					code + ": " + message
				);
			}
		};
	}
}