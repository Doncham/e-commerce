package kr.hhplus.be.server.infrastructure.persistence.pg.toss;

import java.time.Clock;

import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;

import kr.hhplus.be.server.application.payment.pg.PaymentGatewayRequest;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayResponse;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto.TossConfirmResponse;
import kr.hhplus.be.server.domain.payment.PaymentGatewayType;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelRequest;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelResponse;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayPort;
import kr.hhplus.be.server.application.payment.pg.GatewayConfirmResult;
import kr.hhplus.be.server.application.payment.pg.GatewayPaymentSnapshot;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception.TossApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class TossPaymentGatewayAdapter implements PaymentGatewayPort {

	private final TossPaymentClient tossPaymentClient;
	private final Clock clock;

	@Override
	public boolean supports(PaymentGatewayType gatewayType) {
		return gatewayType == PaymentGatewayType.TOSS;
	}

	@Override
	public PaymentGatewayResponse requestPayment(PaymentGatewayRequest request) {
		// 미구현 기능을 정상 처리한 것처럼 null로 반환하지 않는다.
		throw new UnsupportedOperationException("requestPayment is not implemented");
	}

	@Override
	public PaymentGatewayCancelResponse cancel(PaymentGatewayCancelRequest request) {
		throw new UnsupportedOperationException("cancel is not implemented");
	}

	@Override
	public GatewayConfirmResult confirm(
		PaymentConfirmCommand command
	) {
		try {
			TossConfirmResponse response = tossPaymentClient.confirm(command);
			return mapSuccess(response, command);
		} catch (TossApiException e) {
			return mapApiError(e);
		} catch (ResourceAccessException e) {
			// ReadTimeout, ConnectTimeout, Connection reset
			// 요청이 PG에서 처리됐는지 확실히 판단할 수 없으므로 FAILED 처리하지 않는다
			log.warn(
				"Toss payment confirmation network error. paymentId={}, paymentKey={}",
				command.getPaymentId(), command.getPaymentKey(), e
			);

			return new GatewayConfirmResult.Unknown("Toss payment confirmation outcome is unknown.");
		} catch (Exception e) {
			// 우리가 예상하지 못한 Adapter 오류도 결제 FAILED로 바꾸면 안 된다.
			log.error(
				"Unexpected Toss payment confirmation error. paymentId={}, paymentKey={}",
				command.getPaymentId(), command.getPaymentKey(), e
			);

			return new GatewayConfirmResult.Unknown("Unexpected error while confirming Toss payment.");
		}
	}

	@Override
	public GatewayPaymentSnapshot lookup(PaymentConfirmCommand command) {
		TossConfirmResponse response = tossPaymentClient.lookup(command.getPaymentKey());
		return toSnapshot(response, command);
		// 조회 오류는 여기서 mapApiError()로 바꾸지 않는다.
		// 스케줄러가 예외를 잡고 CONFIRMING을 유지한 채 다음 조회를 기다린다.
	}

	private GatewayConfirmResult mapSuccess(
		TossConfirmResponse response, PaymentConfirmCommand command
	) {
		var snapshot = toSnapshot(response, command);

		if (!"DONE".equals(snapshot.status())) {
			log.warn("Unexpected Toss confirmation status. paymentId={}, status={}",
				command.getPaymentId(), snapshot.status());
			return new GatewayConfirmResult.Unknown("Unexpected Toss payment status: " + snapshot.status());
		}
		if (snapshot.approvedAt() == null) {
			log.error("Toss DONE payment has no approvedAt. paymentId={}", command.getPaymentId());
			return new GatewayConfirmResult.Unknown("Toss DONE payment has no approvedAt.");
		}
		return new GatewayConfirmResult.Success(snapshot.paymentKey(), snapshot.approvedAt());
	}

	private GatewayPaymentSnapshot toSnapshot(
		TossConfirmResponse response, PaymentConfirmCommand command
	) {
		var failure = response.failure();
		var snapshot = GatewayPaymentSnapshot.builder()
			.status(response.status())
			.paymentKey(response.paymentKey())
			.pgOrderId(response.orderId())
			.amount(response.totalAmount())
			.approvedAt(
				response.approvedAt() == null ? null
					: response.approvedAt()
					.atZoneSameInstant(clock.getZone())
					.toLocalDateTime()
			)
			.failureCode(failure == null ? null : failure.code())
			.failureMessage(failure == null ? null : failure.message())
			.build();

		snapshot.validateAgainst(command);
		return snapshot;
	}

	private GatewayConfirmResult mapApiError(TossApiException e) {
		String code = e.getCode();
		String message = e.getErrorMessage();
		if (code == null) {
			log.error("Toss error has no code. status={}", e.getHttpStatus());
			return new GatewayConfirmResult.Unknown("Toss error code is missing.");
		}

		return switch (code) {
			// 결제 자체가 확실히 실패
			case "REJECT_CARD_PAYMENT", "REJECT_ACCOUNT_PAYMENT", "REJECT_CARD_COMPANY",
				"EXCEED_MAX_AUTH_COUNT", "NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN_BELOW_AMOUNT" ->
				new GatewayConfirmResult.DefiniteFailure(code, message);

			// Toss가 명시적으로, 일시적 오류라고 알려준 경우
			case "PROVIDER_ERROR", "FAILED_INTERNAL_SYSTEM_PROCESSING", "FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING",
				"FAILED_CARD_COMPANY_RESPONSE", "IDEMPOTENT_REQUEST_PROCESSING" ->
				new GatewayConfirmResult.RetryableFailure(code, message);

			// 이미 처리됐을 가능성이 있음. 바로 FAILED 처리 금지. 조회/reconciliation 필요
			case "ALREADY_PROCESSED_PAYMENT", "NOT_FOUND_PAYMENT_SESSION" ->
				new GatewayConfirmResult.Unknown(code + ": " + message);

			// 나머지는 보수적으로 Unknown,
			// 새로운 Toss 에러 코드가 추가됐는데 실수로 FAILED 처리하는 것보다 CONFIRMING을 유지하는 것이 안전하다.
			default -> {
				log.error(
					"Unclassified Toss payment error. status={}, code={}, message={}",
					e.getHttpStatus(), code, message
				);

				yield new GatewayConfirmResult.Unknown(code + ": " + message);
			}
		};
	}
}