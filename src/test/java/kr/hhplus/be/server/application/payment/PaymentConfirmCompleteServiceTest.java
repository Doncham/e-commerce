package kr.hhplus.be.server.application.payment;

import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;

import kr.hhplus.be.server.application.inventory.InventoryService;
import kr.hhplus.be.server.application.payment.pg.GatewayConfirmResult;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.application.point.PointService;
import kr.hhplus.be.server.domain.common.ReservationReleaseReason;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.payment.PaymentStatus;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.orderproduct.OrderProductRepository;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import kr.hhplus.be.server.infrastructure.persistence.paymentcancel.PaymentCancelRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentConfirmCompleteServiceTest {

	private static final long ORDER_ID = 1L;
	private static final long PAYMENT_ID = 10L;
	private static final String PG_ORDER_ID = "pg-order-1";
	private static final String PAYMENT_KEY = "payment-key-1";
	private static final String IDEMPOTENCY_KEY = "confirm-key-1";
	private static final long AMOUNT = 10_000L;
	private static final LocalDateTime APPROVED_AT = LocalDateTime.of(2026, 12, 3, 12, 0);

	@Mock PaymentRepository paymentRepo;
	@Mock OrderRepository orderRepo;
	@Mock OrderProductRepository orderProductRepo;
	@Mock PaymentCancelRepository paymentCancelRepo;
	@Mock PaymentReservationProcessor reservationProcessor;
	@Mock PaymentOutboxPublisher outboxPublisher;
	@Mock PointService pointService;
	@Mock InventoryService inventoryService;
	@Mock Clock clock;

	@Mock Order order;
	@Mock Payment payment;

	private PaymentConfirmCompleteService service;
	private PaymentConfirmCommand command;

	@BeforeEach
	void setUp() {
		service = new PaymentConfirmCompleteService(
			paymentRepo, orderRepo, orderProductRepo, paymentCancelRepo,
			reservationProcessor, outboxPublisher, pointService, inventoryService, clock
		);

		command = PaymentConfirmCommand.builder()
			.paymentId(PAYMENT_ID)
			.orderId(ORDER_ID)
			.paymentKey(PAYMENT_KEY)
			.pgOrderId(PG_ORDER_ID)
			.amount(AMOUNT)
			.confirmIdempotencyKey(IDEMPOTENCY_KEY)
			.build();

		when(orderRepo.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
		when(paymentRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(payment));
		when(order.getId()).thenReturn(ORDER_ID);
		when(order.isPaymentPending()).thenReturn(true);

		when(payment.getId()).thenReturn(PAYMENT_ID);
		when(payment.getOrder()).thenReturn(order);
		when(payment.getPgOrderId()).thenReturn(PG_ORDER_ID);
		when(payment.getPaymentKey()).thenReturn(PAYMENT_KEY);
		when(payment.getAmount()).thenReturn(AMOUNT);
		when(payment.hasSameConfirmRequest(PAYMENT_KEY, IDEMPOTENCY_KEY)).thenReturn(true);
		when(payment.isConfirming()).thenReturn(true);
		when(payment.getStatus()).thenReturn(PaymentStatus.CONFIRMING);
	}

	@Test
	@DisplayName("결제 성공을 확정하면 인기상품 집계 아웃박스 이벤트를 같은 트랜잭션에서 저장한다")
	void given_confirmingPayment_when_success_then_publishesPopularIncrement() {
		service.success(command, new GatewayConfirmResult.Success(PAYMENT_KEY, APPROVED_AT));

		InOrder inOrder = inOrder(reservationProcessor, payment, order, outboxPublisher);
		inOrder.verify(reservationProcessor).confirm(order);
		inOrder.verify(payment).paymentSuccess(APPROVED_AT);
		inOrder.verify(order).paid();
		inOrder.verify(outboxPublisher).publishPopularIncrement(order, APPROVED_AT);
	}

	@Test
	@DisplayName("결제 실패를 확정하면 인기상품 집계 이벤트를 저장하지 않는다")
	void given_confirmingPayment_when_fail_then_doesNotPublishPopularIncrement() {
		service.fail(command, new GatewayConfirmResult.DefiniteFailure("REJECT", "거절"));

		verify(reservationProcessor).release(order, ReservationReleaseReason.PAYMENT_FAILED);
		verifyNoInteractions(outboxPublisher);
	}

	@Test
	@DisplayName("이미 확정된 결제가 다시 성공으로 들어와도 이벤트를 중복 저장하지 않는다")
	void given_alreadyConfirmed_when_success_then_doesNotPublishAgain() {
		when(payment.isConfirming()).thenReturn(false);
		when(payment.getStatus()).thenReturn(PaymentStatus.SUCCESS);

		service.success(command, new GatewayConfirmResult.Success(PAYMENT_KEY, APPROVED_AT));

		verifyNoInteractions(outboxPublisher);
	}
}
