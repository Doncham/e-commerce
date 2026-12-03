package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.time.LocalDateTime;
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
import kr.hhplus.be.server.application.payment.pg.GatewayConfirmResult;
import kr.hhplus.be.server.application.payment.pg.GatewayPaymentSnapshot;
import kr.hhplus.be.server.domain.payment.dto.PaymentCancelJob;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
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
		return finish(command, PaymentStatus.SUCCESS, result.paymentKey(), result.approvedAt(), null);
	}

	@Transactional
	public PayResponse fail(PaymentConfirmCommand command, GatewayConfirmResult.DefiniteFailure result) {
		return finish(command, PaymentStatus.FAILED, null, null,
			result.code() + ": " + result.message());
	}

	@Transactional
	public PayResponse expired(PaymentConfirmCommand command, GatewayConfirmResult.Expired result) {
		return finish(command, PaymentStatus.EXPIRED, null, null,
			result.code() + ": " + result.message());
	}

	@Transactional
	public void reconcile(PaymentConfirmCommand command, GatewayPaymentSnapshot result) {
		// paymentKey / pgOrderId / amount 비교
		result.validateAgainst(command);
		switch (result.status()) {
			case "DONE" -> finish(command, PaymentStatus.SUCCESS,
				result.paymentKey(), result.approvedAt(), null);
			case "ABORTED" -> finish(command, PaymentStatus.FAILED, null, null,
				failureReason(result));
			case "EXPIRED" -> finish(command, PaymentStatus.EXPIRED, null, null,
				failureReason(result));
			default -> log.warn("PG state requires separate handling. paymentId={}, status={}",
				command.getPaymentId(), result.status());
			// READY/가상계좌 입금 대기/취소 상태는 실패로 바꾸지 않는다.
		}
	}

	private String failureReason(GatewayPaymentSnapshot result) {
		return result.failureCode() == null ? "PG status: " + result.status()
			: result.failureCode() + ": " + result.failureMessage();
	}

	private PayResponse finish(
		PaymentConfirmCommand command, PaymentStatus status,
		String paymentKey, LocalDateTime approvedAt, String reason
	) {
		var order = orderRepo.findByIdForUpdate(command.getOrderId()).orElseThrow();
		var payment = paymentRepo.findByOrderIdForUpdate(order.getId()).orElseThrow();

		// Payment 행은 재결제에 재사용된다. 이전 시도의 결과로 새 예약을 변경하지 않는다.
		if (!Objects.equals(payment.getId(), command.getPaymentId())
			|| !Objects.equals(payment.getPgOrderId(), command.getPgOrderId())) {
			log.warn("Ignored stale payment result. paymentId={}, target={}",
				command.getPaymentId(), status);
			// 이 상태가 error log까지 찍을 상태인가? 뭔 상황임?
			if (status == PaymentStatus.SUCCESS) {
				log.error("Old attempt succeeded; manual review required. pgOrderId={}",
					command.getPgOrderId());
			}
			return PayResponse.of(order, payment);
		}
		if (!payment.hasSameConfirmRequest(command.getPaymentKey(), command.getConfirmIdempotencyKey())
			|| payment.getAmount().longValue() != command.getAmount()) {
			throw new IllegalStateException("Payment command mismatch");
		}

		// 다른 서버가 먼저 확정했다면 부수효과를 반복하지 않는다.
		if (!payment.isConfirming()) {
			if (payment.getStatus() != status) {
				log.error("Conflicting payment result; manual review required. paymentId={}, current={}, target={}",
					payment.getId(), payment.getStatus(), status);
			}
			return PayResponse.of(order, payment);
		}
		if (!order.isPaymentPending()) {
			throw new IllegalStateException("CONFIRMING payment requires PAYMENT_PENDING order");
		}

		switch (status) {
			case SUCCESS -> {
				if (!Objects.equals(payment.getPaymentKey(), paymentKey) || approvedAt == null) {
					throw new IllegalStateException("Invalid approval result");
				}
				reservationProcessor.confirm(order);
				payment.paymentSuccess(approvedAt);
				order.paid();
				// 인기상품 집계는 주문 확정과 같은 TX에서 아웃박스에 저장하고, 스케줄러가 비동기로 반영한다.
				outboxPublisher.publishPopularIncrement(order, approvedAt);
			}
			case FAILED -> {
				reservationProcessor.release(order, ReservationReleaseReason.PAYMENT_FAILED);
				payment.failed(reason);
				order.reopenDraft();
			}
			case EXPIRED -> {
				reservationProcessor.release(order, ReservationReleaseReason.PAYMENT_EXPIRED);
				payment.expired();
				order.reopenDraft();
			}
			default -> throw new IllegalArgumentException("Unsupported terminal status");
		}
		return PayResponse.of(order, payment);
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

	@Transactional
	public void complete(
		PaymentConfirmCommand command,
		GatewayConfirmResult result
	) {

		if (result instanceof GatewayConfirmResult.Success success) {
			success(command, success);
			return;
		}

		// PG가 "확실히 실패했다"고 알려준 경우에만 FAILED.
		if (result instanceof GatewayConfirmResult.DefiniteFailure failure) {
			fail(command, failure);
			return;
		}

		if (result instanceof GatewayConfirmResult.Expired expired) {
			expired(command, expired);
			return;
		}
	}
}
