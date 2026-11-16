package kr.hhplus.be.server.application.payment;

import org.springframework.stereotype.Service;

import kr.hhplus.be.server.api.payment.request.PayRequest;
import kr.hhplus.be.server.api.payment.request.PayResponse;
import kr.hhplus.be.server.api.payment.request.PaymentPrepareRequest;
import kr.hhplus.be.server.api.payment.response.PaymentPrepareResponse;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.PaymentGatewayRouter;
import kr.hhplus.be.server.domain.payment.PaymentGatewayPort;
import kr.hhplus.be.server.domain.payment.dto.GatewayConfirmResult;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentFacade {

	private final PaymentPrepareService paymentPrepareService;

	private final PaymentConfirmStartService paymentConfirmStartService;

	private final PaymentConfirmCompleteService paymentConfirmCompleteService;

	private final PaymentGatewayRouter paymentGatewayRouter;

	public PaymentPrepareResponse paymentPrepare(PaymentPrepareRequest request, String idempotencyKey)  {
		return paymentPrepareService.preparePayment(request, idempotencyKey);
	}
	public PayResponse approve(PayRequest request) {

		// TX1
		// CONFIRMING이 commit된다.
		ConfirmStartResult confirmStartResult =
			paymentConfirmStartService.start(request);

		// 이미 SUCCESS
		if (confirmStartResult.isCompleted()) {
			return confirmStartResult.getResponse();
		}

		// 동일 approval 요청이 이미 처리 중.
		// 새로운 PG 호출 X
		if (confirmStartResult.isProcessing()) {
			return confirmStartResult.getResponse();
		}

		PaymentConfirmCommand command =
			confirmStartResult.getCommand();

		PaymentGatewayPort gateway =
			paymentGatewayRouter.route(command.getGatewayType());

		/*
		 * PG 호출
		 * 여기에는 DB transaction이 없다.
		 */
		GatewayConfirmResult result =
			confirmWithSingleRetry(gateway, command);

		/*
		 * TX2
		 */
		if (result instanceof GatewayConfirmResult.Success success) {
			return paymentConfirmCompleteService
				.success(command.getOrderId(), success);
		}

		/*
		 * PG가 "확실히 실패했다"고
		 * 알려준 경우에만 FAILED.
		 */
		if (result instanceof GatewayConfirmResult.DefiniteFailure failure) {
			return paymentConfirmCompleteService
				.failure(command.getPaymentId(), failure);
		}

		if (result instanceof GatewayConfirmResult.Expired expired) {

			return paymentConfirmCompleteService
				.expired(command.getPaymentId(), expired);
		}

		/*
		 * retryable/unknown
		 *
		 * 절대로 FAILED로 만들지 않는다.
		 *
		 * Payment는 TX1에서 저장한
		 * CONFIRMING 그대로 남는다.
		 *
		 * 이후 scheduler가 처리.
		 */
		return paymentConfirmCompleteService
			.getCurrent(command.getPaymentId());
	}

	private GatewayConfirmResult confirmWithSingleRetry(
		PaymentGatewayPort gateway,
		PaymentConfirmCommand command
	) {
		GatewayConfirmResult first = gateway.confirm(command);

		if (!(first instanceof GatewayConfirmResult.RetryableFailure)) {
			return first;
		}
		// 여기는 Retryable함.
		// 동일 paymentKey, pgOrderId, amount, confirmIdempotencyKey로 retry
		return gateway.confirm(command);
	}
}
