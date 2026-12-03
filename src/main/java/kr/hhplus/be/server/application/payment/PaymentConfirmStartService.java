package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.hhplus.be.server.api.payment.request.PayRequest;
import kr.hhplus.be.server.api.payment.request.PayResponse;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ConsistencyException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentConfirmStartService {

	private final OrderRepository orderRepo;
	private final PaymentRepository paymentRepo;

	private final Clock clock;

	@Transactional
	public ConfirmStartResult start(PayRequest request) {

		// 2. order Lock
		Order order = getOrderForUpdate(request.getOrderId());

		validateOwner(order, request.getUserId());

		// 3. payment Lock
		Payment payment = getPaymentForUpdate(order.getId());

		// Order-Payment 상태 조합의 정합성 검증
		validateConsistency(order, payment);

		// 4. 이미 성공한 payment의 경우 바로 응답 반환
		if (payment.isSuccess()) {
			return ConfirmStartResult.completed(
				PayResponse.of(order, payment)
			);
		}

		// 5. 같은 Payment가 이미 CONFIRMING
		if (payment.isConfirming()) {
			return confirmProcessing(request, order, payment);
		}

		// 7. 반드시 READY여야 함.
		validateConfirmable(payment);

		// 8. PG 호출 전에 payment에 호출 정보 저장
		payment.startConfirm(
			request.getPaymentKey(),
			request.getConfirmIdempotencyKey(),
			LocalDateTime.now(clock)
		);

		PaymentConfirmCommand command =
			createConfirmCommand(payment);

		return ConfirmStartResult.started(command);
	}

	private Order getOrderForUpdate(Long orderId) {
		return orderRepo.findByIdForUpdate(orderId)
			.orElseThrow(() ->
				BusinessException.of(
					ErrorCode.ORDER_NOT_FOUND,
					"Order not found."
				)
			);
	}

	private Payment getPaymentForUpdate(Long orderId) {
		return paymentRepo.findByOrderIdForUpdate(orderId)
			.orElseThrow(() ->
				BusinessException.of(
					ErrorCode.PAYMENT_NOT_FOUND,
					"Payment not found."
				)
			);
	}

	private void validateOwner(Order order, Long userId) {
		if (!order.getUser().getId().equals(userId)) {
			throw BusinessException.of(
				ErrorCode.ORDER_NOT_FOUND,
				"Order not found."
			);
		}
	}

	private void validateConsistency(
		Order order,
		Payment payment
	) {
		if (payment.isSuccess() && !order.isPaid()) {
			throw ConsistencyException.of(
				ErrorCode.PAYMENT_CONSISTENCY_ERROR,
				"SUCCESS payment requires PAID order"
					+ "orderId=" + order.getId()
					+ ", paymentId=" + payment.getId()
			);
		}

		if ((payment.isReady() || payment.isConfirming())
			&& !order.isPaymentPending()) {

			throw ConsistencyException.of(
				ErrorCode.PAYMENT_CONSISTENCY_ERROR,
				"READY/CONFIRMING payment requires PAYMENT_PENDING order"
					+ "orderId=" + order.getId()
					+ ", paymentId=" + payment.getId()
			);
		}
	}

	private void validateConfirmable(Payment payment) {
		if (!payment.isReady()) {
			throw BusinessException.of(
				ErrorCode.PAYMENT_NOT_CONFIRMABLE,
				"Payment cannot start confirmation."
			);
		}
	}

	private ConfirmStartResult confirmProcessing(
		PayRequest request,
		Order order,
		Payment payment
	) {
		if (payment.hasSameConfirmRequest(
			request.getPaymentKey(),
			request.getConfirmIdempotencyKey()
		)) {

			// 동일 payment에 대한 approval 재요청에 대해서는
			// PG를 호출하지 않는다. 원본 요청 or 스케줄러에 맡김.
			return ConfirmStartResult.processing(
				PayResponse.of(order, payment)
			);
		}

		throw BusinessException.of(
			ErrorCode.PAYMENT_CONFIRMING,
			"Different confirm request already exists."
		);
	}

	private PaymentConfirmCommand createConfirmCommand(
		Payment payment
	) {
		return PaymentConfirmCommand.builder()
			.paymentId(payment.getId())
			.orderId(payment.getOrder().getId())
			.gatewayType(payment.getGatewayType())
			.paymentKey(payment.getPaymentKey())
			.pgOrderId(payment.getPgOrderId())
			.amount(payment.getAmount())
			.confirmIdempotencyKey(payment.getConfirmIdempotencyKey())
			.build();
	}
}