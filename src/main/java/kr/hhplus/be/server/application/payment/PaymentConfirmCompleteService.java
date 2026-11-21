package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.hhplus.be.server.api.payment.request.PayResponse;
import kr.hhplus.be.server.application.inventory.InventoryService;
import kr.hhplus.be.server.application.payment.dto.PaymentCancelRequest;
import kr.hhplus.be.server.application.payment.dto.PaymentCancelResponse;
import kr.hhplus.be.server.application.point.PointService;
import kr.hhplus.be.server.domain.common.ReservationReleaseReason;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.order.exception.OrderNotFoundException;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.payment.PaymentStatus;
import kr.hhplus.be.server.domain.payment.dto.GatewayConfirmResult;
import kr.hhplus.be.server.domain.payment.dto.PaymentCancelJob;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import kr.hhplus.be.server.domain.payment.dto.PaymentDetailResponse;
import kr.hhplus.be.server.domain.payment.exception.PaymentNotFoundException;
import kr.hhplus.be.server.domain.paymentcancel.PaymentCancel;
import kr.hhplus.be.server.domain.paymentcancel.PaymentCancelStatus;
import kr.hhplus.be.server.domain.paymentcancel.exception.PaymentCancelPermanentException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.orderproduct.OrderProductRepository;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import kr.hhplus.be.server.infrastructure.persistence.paymentcancel.PaymentCancelRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentConfirmCompleteService {
	private final PaymentRepository paymentRepo;
	private final OrderRepository orderRepo;
	private final OrderProductRepository orderProductRepo;
	private final PaymentCancelRepository paymentCancelRepo;
	private final PaymentReservationProcessor reservationProcessor;
	private final PaymentOutboxPublisher outboxPublisher;
	private final PointService pointService;
	private final InventoryService inventoryService;
	private final Clock clock;


	@Transactional
	public PayResponse success(PaymentConfirmCommand command, GatewayConfirmResult.Success result) {
		Long orderId = command.getOrderId();

		Order order = orderRepo.findByIdForUpdate(orderId)
				.orElseThrow();

		Payment payment = paymentRepo.findByOrderIdForUpdate(orderId)
				.orElseThrow();

		if (!Objects.equals(payment.getPgOrderId(), command.getPgOrderId())) {
			log.info(
				"Ignore stale payment result. paymentId={}, expected={}, current={}",
				payment.getId(),
				command.getPgOrderId(),
				payment.getPgOrderId()
			);

			return PayResponse.of(order, payment);
		}

		// scheduler / API 재실행에 대한 멱등성
		if (payment.isSuccess()) {
			return PayResponse.of(order, payment);
		}

		if (!payment.isConfirming()) {
			throw new IllegalStateException(
				"Payment is not CONFIRMING. "
					+ "paymentId=" + payment.getId()
					+ ", status=" + payment.getStatus()
			);
		}

		/*
		 * 혹시 다른 paymentKey 결과를 잘못 적용하는 것 방지
		 */
		if (!Objects.equals(
			payment.getPaymentKey(),
			result.paymentKey()
		)) {
			throw new IllegalStateException(
				"Payment key mismatch."
			);
		}
		reservationProcessor.confirm(order);

		payment.paymentSuccess(
			result.approvedAt()
		);

		order.paid();

		// 결제 성공 Outbox 이벤트 insert
		return PayResponse.of(order, payment);

	}

	@Transactional
	public PayResponse fail(
		PaymentConfirmCommand command,
		GatewayConfirmResult.DefiniteFailure result
	) {
		Long orderId = command.getOrderId();
		Order order = orderRepo.findByIdForUpdate(orderId)
				.orElseThrow();

		Payment payment = paymentRepo.findByOrderIdForUpdate(orderId)
				.orElseThrow();

		// Payment 행은 재결제 시 재사용된다.
		// 이전 결제 시도의 늦은 응답이 새 결제의 상태·예약을 변경하지 않도록 차단한다.
		// 이 방어 로직이 왜 필요한지 에지케이스를 설명한 문서를 표시하면 좋을듯
		if (!Objects.equals(payment.getPgOrderId(), command.getPgOrderId())) {
			log.info(
				"Ignore stale payment result. paymentId={}, expected={}, current={}",
				payment.getId(),
				command.getPgOrderId(),
				payment.getPgOrderId()
			);

			return PayResponse.of(order, payment);
		}

		if (payment.getStatus() == PaymentStatus.FAILED) {
			return PayResponse.of(order, payment);
		}

		if (!payment.isConfirming()) {
			throw new IllegalStateException(
				"Payment is not CONFIRMING."
			);
		}

		reservationProcessor.release(order, ReservationReleaseReason.PAYMENT_FAILED);

		payment.failed(
			result.code() + ": " + result.message()
		);

		order.reopenDraft();

		return PayResponse.of(order, payment);
	}

	@Transactional
	public PayResponse expired(
		PaymentConfirmCommand command,
		GatewayConfirmResult.Expired result
	) {
		Long orderId = command.getOrderId();
		Long paymentId = command.getPaymentId();

		Order order = orderRepo.findByIdForUpdate(orderId)
				.orElseThrow();

		Payment payment = paymentRepo.findByIdForUpdate(paymentId)
				.orElseThrow();

		if (!Objects.equals(payment.getPgOrderId(), command.getPgOrderId())) {
			log.info(
				"Ignore stale payment result. paymentId={}, expected={}, current={}",
				payment.getId(),
				command.getPgOrderId(),
				payment.getPgOrderId()
			);

			return PayResponse.of(order, payment);
		}

		if (payment.getStatus() == PaymentStatus.EXPIRED) {
			return PayResponse.of(
				order,
				payment
			);
		}

		if (!payment.isConfirming()) {
			throw new IllegalStateException(
				"Payment is not CONFIRMING. "
					+ "paymentId=" + payment.getId()
					+ ", status=" + payment.getStatus()
			);
		}

		log.info("Payment is EXPIRED. "
					+ "paymentId=" + payment.getId()
					+ ", message" + result.message()
		);

		reservationProcessor.release(
			order,
			ReservationReleaseReason.PAYMENT_EXPIRED
		);

		payment.expired();

		order.reopenDraft();

		return PayResponse.of(
			order,
			payment
		);
	}

	@Transactional(readOnly = true)
	public PayResponse getCurrent(
		Long paymentId
	) {
		// 이거 fetch join 해야하는거 아닌가? DB 한번 더 접근하겠다.
		Payment payment = paymentRepo.findByIdWithOrder(paymentId)
				.orElseThrow();

		return PayResponse.of(
			payment.getOrder(),
			payment
		);
	}


	@Transactional(readOnly = true)
	public PaymentDetailResponse getPaymentDetail(Long paymentId) {
		// 나중에 JWT에 있는 userId와 payment.user.id 검증 필요
		Payment payment = paymentRepo.findByIdForPaymentDetailResponse(paymentId)
			.orElseThrow(() ->
				new PaymentNotFoundException(ErrorCode.PAYMENT_NOT_FOUND, paymentId));
		return PaymentDetailResponse.create(payment);
	}

	public String getFingerPrint(PaymentCancelRequest request) {
		Long paymentId = request.getPaymentId();
		List<Long> targetIds = verifyAndGetUniqueOrderProductIds(request.getOrderProductIds());
		return PaymentCancel.createFingerprint(paymentId, targetIds);
	}

	@Transactional
	public PaymentCancelJob prepareOrGetCancelJob(PaymentCancelRequest request) {
		Long paymentId = request.getPaymentId();
		Payment payment = getPaymentAndCheckCancelableForPrepare(paymentId);

		Long orderId = payment.getOrder().getId();
		getOrderAndCheckCancelableForPrepare(orderId);

		List<Long> targetIds = verifyAndGetUniqueOrderProductIds(request.getOrderProductIds());

		List<OrderProduct> orderProducts = orderProductRepo.findByIds(targetIds, orderId);
		if (orderProducts.size() != targetIds.size()) {
			throw new IllegalArgumentException("존재하지 않거나 해당 주문에 속하지 않는 주문상품이 포함되어 있습니다.");
		}

		validateAllCancelable(orderProducts);

		long cancelAmount = getCancelAmountTotalAndVerify(orderProducts);

		String fingerprint = PaymentCancel.createFingerprint(paymentId, targetIds);
		String snapshot = PaymentCancel.makeSnapshot(targetIds);
			PaymentCancel created = paymentCancelRepo.saveAndFlush(
				PaymentCancel.create(
					paymentId,
					cancelAmount,
					request.getIdemKey(),
					request.getReason(),
					fingerprint,
					snapshot
				)
			);

			return PaymentCancelJob.of(
				created,
				payment.getGatewayType(),
				payment.getPgOrderId(),
				String.valueOf(orderId)
			);
	}
	@Transactional
	public PaymentCancelJob getPaymentCancel(PaymentCancelRequest request, String fingerprint) {
		Long paymentId = request.getPaymentId();
		Payment payment = getPaymentAndCheckCancelableForPrepare(paymentId);
		Long orderId = payment.getOrder().getId();

		PaymentCancel existing = paymentCancelRepo.findByCancelFingerPrint(fingerprint)
			.orElseThrow(() -> new IllegalStateException("유니크 충돌 후 기존 PaymentCancel을 찾지 못했습니다."));

		return PaymentCancelJob.of(
			existing,
			payment.getGatewayType(),
			payment.getPgOrderId(),
			String.valueOf(orderId)
		);
	}

	private static void validateAllCancelable(List<OrderProduct> orderProducts) {
		boolean allCancelable = orderProducts.stream()
			.allMatch(OrderProduct::isCancelable);

		if (!allCancelable) {
			throw new IllegalArgumentException("이미 취소되었거나 취소 불가능한 주문상품이 포함되어 있습니다.");
		}
	}

	private static List<Long> verifyAndGetUniqueOrderProductIds(List<Long> requestedIds) {
		if (requestedIds == null || requestedIds.isEmpty()) {
			throw new IllegalArgumentException("취소할 주문상품이 없습니다.");
		}

		List<Long> uniqueOrderProductIds = requestedIds.stream()
			.distinct()
			.sorted()
			.toList();

		if (uniqueOrderProductIds.size() != requestedIds.size()) {
			throw new IllegalArgumentException("중복된 orderProductId가 포함되어 있습니다.");
		}
		return uniqueOrderProductIds;
	}

	// 락 잡는 순서 order -> payment로 변경하기, request DTO 수정 ㄱㄱ
	@Transactional
	public PaymentCancelResponse completeCancelPayment(Long paymentId) {
		PaymentCancel paymentCancel = getPaymentCancelAndCheckCancelable(paymentId);

		Payment payment = getPaymentAndCheckCancelableForComplete(paymentCancel.getPaymentId());

		Long orderId = payment.getOrder().getId();
		Order order = getOrderAndCheckCancelableForComplete(orderId);

		List<OrderProduct> allOrderProducts = orderProductRepo.findByOrderIdForUpdate(orderId);
		List<OrderProduct> targetProducts = getOrderProductsAndCheckCancelable(paymentCancel,
			allOrderProducts);

		verifyCancelAmount(targetProducts, paymentCancel);

		targetProducts.forEach(op -> op.cancel(paymentCancel));

		boolean isFullCancel = allOrderProducts.stream()
			.noneMatch(OrderProduct::isCancelable);

		payment.applyCancel(paymentCancel.getCancelAmount());
		order.applyCancelResult(isFullCancel);

		pointService.restorePoint(order.getUser().getId(), targetProducts, orderId);
		inventoryService.restoreInventory(targetProducts);

		paymentCancel.success();

		return PaymentCancelResponse.from(payment, paymentCancel, order, targetProducts, isFullCancel);
	}

	private static void verifyCancelAmount(List<OrderProduct> targetProducts, PaymentCancel paymentCancel) {
		long recalculatedAmount = targetProducts.stream()
			.mapToLong(OrderProduct::getCancelableAmount)
			.sum();

		if (recalculatedAmount != paymentCancel.getCancelAmount()) {
			throw new PaymentCancelPermanentException("취소 금액이 일치하지 않습니다.");
		}
	}

	private static List<OrderProduct> getOrderProductsAndCheckCancelable(PaymentCancel paymentCancel,
		List<OrderProduct> allOrderProducts) {
		List<Long> targetIds = paymentCancel.getTargetOrderProductIds();

		HashSet<Long> targetIdSet = new HashSet<>(targetIds);
		List<OrderProduct> targetProducts = allOrderProducts.stream()
			.filter(op -> targetIdSet.contains(op.getId()))
			.toList();

		boolean allCancelable = targetProducts.stream().allMatch(OrderProduct::isCancelable);
		if (!allCancelable) {
			throw new PaymentCancelPermanentException("취소 불가능한 주문상품이 포함되어 있습니다.");
		}

		if (targetProducts.size() != targetIdSet.size()) {
			throw new PaymentCancelPermanentException("일부 주문상품을 찾을 수 없습니다.");
		}
		return targetProducts;
	}


	private Order getOrderAndCheckCancelableForComplete(Long orderId) {
		Order order = orderRepo.findByIdForUpdate(orderId)
			.orElseThrow(() -> new PaymentCancelPermanentException("존재하지 않는 주문입니다. orderId=" + orderId));

		if (!order.canCancelAnyProduct()) {
			throw new PaymentCancelPermanentException("해당 주문은 취소할 수 없습니다. orderId=" + orderId);
		}
		return order;
	}

	private Payment getPaymentAndCheckCancelableForComplete(Long paymentId) {
		Payment payment = paymentRepo.findByIdForUpdate(paymentId)
			.orElseThrow(() -> new PaymentCancelPermanentException("존재하지 않는 payment 입니다. paymentId=" + paymentId));

		if (!payment.canStartCancel()) {
			throw new PaymentCancelPermanentException("해당 결제는 취소할 수 없습니다. paymentId=" + paymentId);
		}
		return payment;
	}

	private PaymentCancel getPaymentCancelAndCheckCancelable(Long paymentCancelId) {
		PaymentCancel paymentCancel = paymentCancelRepo.findByIdForUpdate(paymentCancelId)
			.orElseThrow(() -> new PaymentCancelPermanentException("존재하지 않는 paymentCancel 입니다. paymentCancelId=" + paymentCancelId));
		if (!paymentCancel.isPgCancelCompleted()) {
			throw new PaymentCancelPermanentException("외부 취소가 완료되지 않은 PaymentCancel 입니다.");
		}
		if (paymentCancel.getStatus() != PaymentCancelStatus.PROCESSING) {
			throw new PaymentCancelPermanentException(
				"완료 처리할 수 없는 PaymentCancel 상태입니다. status=" + paymentCancel.getStatus());
		}
		return paymentCancel;
	}

	private static long getCancelAmountTotalAndVerify(List<OrderProduct> cancelableOrderProducts) {
		long cancelAmountTotal = cancelableOrderProducts.stream()
			.mapToLong(OrderProduct::getCancelableAmount)
			.sum();
		if(cancelAmountTotal <= 0) {
			throw new IllegalArgumentException("PG 취소 금액이 0이하일 수 없습니다.");
		}
		return cancelAmountTotal;
	}

	private void getOrderAndCheckCancelableForPrepare(Long orderId) {
		Order order = orderRepo.findById(orderId)
			.orElseThrow(() ->
				new OrderNotFoundException(ErrorCode.ORDER_NOT_FOUND, orderId)
			);
		if (!order.canCancelAnyProduct()) {
			throw new IllegalArgumentException("해당 주문은 취소할 수 없습니다. orderId = " + orderId);
		}
	}

	private Payment getPaymentAndCheckCancelableForPrepare(Long paymentId) {
		Payment payment = paymentRepo.findById(paymentId)
			.orElseThrow(() ->
				new PaymentNotFoundException(ErrorCode.PAYMENT_NOT_FOUND, paymentId));
		if (!payment.canStartCancel()) {
			throw new IllegalArgumentException("해당 결제는 취소할 수 없습니다. paymentId = " + paymentId);
		}
		return payment;
	}


	@Transactional(readOnly = true)
	public PaymentCancelResponse buildSucceededCancelResponse(Long paymentCancelId) {
		PaymentCancel paymentCancel = paymentCancelRepo.findById(paymentCancelId)
			.orElseThrow(() ->
				new PaymentCancelPermanentException("존재하지 않는 paymentCancel 입니다. paymentCancelId=" + paymentCancelId));

		if (paymentCancel.getStatus() != PaymentCancelStatus.SUCCEEDED) {
			throw new PaymentCancelPermanentException(
				"성공 응답을 복원할 수 없는 PaymentCancel 상태입니다. status=" + paymentCancel.getStatus()
			);
		}

		Payment payment = paymentRepo.findById(paymentCancel.getPaymentId())
			.orElseThrow(() ->
				new PaymentNotFoundException(ErrorCode.PAYMENT_NOT_FOUND, paymentCancel.getPaymentId()));

		Long orderId = payment.getOrder().getId();
		Order order = orderRepo.findById(orderId)
			.orElseThrow(() ->
				new OrderNotFoundException(ErrorCode.ORDER_NOT_FOUND, orderId));

		List<OrderProduct> targetProducts = orderProductRepo.findByPaymentCancelId(paymentCancel.getId());

		boolean fullCancel = payment.getStatus() == PaymentStatus.CANCELLED;

		return PaymentCancelResponse.from(payment, paymentCancel, order, targetProducts, fullCancel);
	}

}
