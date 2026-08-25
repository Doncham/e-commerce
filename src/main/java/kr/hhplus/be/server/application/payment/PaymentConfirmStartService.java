package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.hhplus.be.server.api.payment.request.PayRequest;
import kr.hhplus.be.server.api.payment.request.PayResponse;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import kr.hhplus.be.server.infrastructure.persistence.user.UserRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentConfirmStartService {

	private final UserRepository userRepo;
	private final OrderRepository orderRepo;
	private final PaymentRepository paymentRepo;

	private final Clock clock;

	@Transactional
	public ConfirmStartResult start(
		PayRequest request
	) {
		Long userId = request.getUserId();

		// 2. order Lock
		Order order = orderRepo
			.findByIdForUpdate(request.getOrderId())
			.orElseThrow(() ->
				BusinessException.of(
					ErrorCode.ORDER_NOT_FOUND,
					"Order not found. orderId="
						+ request.getOrderId()
				)
			);

		validateOwner(order, userId);

		// 3. payment Lock
		Payment payment = paymentRepo
			.findByOrderIdForUpdate(order.getId())
			.orElseThrow(() ->
				BusinessException.of(
					ErrorCode.PAYMENT_NOT_FOUND,
					"Payment not found. orderId="
						+ order.getId()
				)
			);

		// 4. 이미 성공한 payment의 경우 바로 응답 반환
		if (payment.isSuccess()) {
			return ConfirmStartResult.completed(
				PayResponse.of(order, payment)
			);
		}


		// 5. 같은 Payment가 이미 CONFIRMING
		if (payment.isConfirming()) {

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
				"Different confirm request already exists. "
					+ "paymentId=" + payment.getId()
			);
		}


		// 7. 반드시 READY여야 함.
		if (!payment.isReady()) {
			throw BusinessException.of(
				ErrorCode.PAYMENT_NOT_CONFIRMABLE,
				"Payment cannot start confirmation. "
					+ "paymentId=" + payment.getId()
					+ ", status=" + payment.getStatus()
			);
		}

		if (!order.isPaymentPending()) {
			throw new IllegalStateException(
				"READY payment requires PAYMENT_PENDING order. "
					+ "orderId=" + order.getId()
					+ ", orderStatus=" + order.getStatus()
			);
		}


		// 8. PG 호출 전에 payment에 호출 정보 저장
		payment.startConfirm(
			request.getPaymentKey(),
			request.getConfirmIdempotencyKey(),
			LocalDateTime.now(clock)
		);

		PaymentConfirmCommand command =
			new PaymentConfirmCommand(
				payment.getId(),
				order.getId(),
				payment.getGatewayType(),
				payment.getPaymentKey(),
				payment.getPgOrderId(),
				payment.getAmount(),
				payment.getConfirmIdempotencyKey()
			);

		return ConfirmStartResult.started(command);
	}

	private void validateOwner(
		Order order,
		Long userId
	) {
		if (!order.getUser()
			.getId()
			.equals(userId)) {

			throw BusinessException.of(
				ErrorCode.ORDER_NOT_FOUND,
				"Order not found."
			);
		}
	}
}