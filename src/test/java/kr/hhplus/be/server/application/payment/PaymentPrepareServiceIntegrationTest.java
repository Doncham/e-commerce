package kr.hhplus.be.server.application.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import kr.hhplus.be.server.TestFixture;
import kr.hhplus.be.server.api.payment.request.PaymentPrepareRequest;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayType;
import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.inventoryReserve.InventoryReservation;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.order.OrderStatus;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.point.Point;
import kr.hhplus.be.server.domain.pointReservation.PointReservation;
import kr.hhplus.be.server.domain.pointReservation.PointReserveStatus;
import kr.hhplus.be.server.domain.product.Product;
import kr.hhplus.be.server.domain.user.User;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;
import kr.hhplus.be.server.infrastructure.persistence.inventoryReserve.InventoryReserveRepository;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import kr.hhplus.be.server.infrastructure.persistence.point.PointRepository;
import kr.hhplus.be.server.infrastructure.persistence.pointReservation.PointReservationRepository;
import kr.hhplus.be.server.infrastructure.persistence.product.ProductRepository;
import kr.hhplus.be.server.infrastructure.persistence.user.UserRepository;


@SpringBootTest
@ActiveProfiles("test")
class PaymentPrepareServiceIntegrationTest {

	@Autowired private PaymentPrepareService service;
	@Autowired private OrderRepository orderRepo;
	@Autowired private PaymentRepository paymentRepo;
	@Autowired private UserRepository userRepo;
	@Autowired private ProductRepository productRepo;
	@Autowired private InventoryRepository inventoryRepo;
	@Autowired private InventoryReserveRepository inventoryReserveRepo;
	@Autowired private PointRepository pointRepo;
	@Autowired private PointReservationRepository pointReservationRepo;

	private User user;
	private Product product;
	private Inventory inventory;
	private Point point;
	private Order order;
	private String prepareIdempotencyKey;

	@BeforeEach
	void setUp() {
		prepareIdempotencyKey = UUID.randomUUID().toString();
		user = userRepo.save(TestFixture.user(UUID.randomUUID() + "@test.com", "결제 테스트 사용자"));
		product = productRepo.save(TestFixture.product("결제 테스트 상품", 1_000L));
		inventory = inventoryRepo.save(TestFixture.inventory(product, 10L));

		Point createdPoint = TestFixture.point(user.getId());
		createdPoint.increaseBalance(1_000L);
		point = pointRepo.save(createdPoint);

		// 저장 전 배송 스냅샷을 채워 shipping_address NOT NULL 제약을 만족시킨다.
		// Address는 Order의 연관 엔티티가 아니라 ShippingInfo의 입력이므로 저장하지 않는다.
		order = orderRepo.save(TestFixture.createdOrder(
			user,
			TestFixture.shippingFrom(TestFixture.address(user)),
			UUID.randomUUID().toString(),
			List.of(TestFixture.orderProduct(product), TestFixture.orderProduct(product)),
			0L, "결제 테스트", 0L
		));
	}

	@Test
	@DisplayName("최초 결제 준비는 재고와 포인트를 예약하고 결제 대기 주문과 READY 결제를 저장한다")
	void givenDraftOrder_whenPreparePayment_thenPersistPaymentAndReservations() {
		// given: 상품 총액 2,000원, 포인트 잔액 1,000원 중 300원 사용
		PaymentPrepareRequest request = createRequest(300L);

		// when
		service.preparePayment(request, prepareIdempotencyKey);

		// then: 서비스 트랜잭션이 커밋된 뒤 DB에서 다시 조회한다.
		Order savedOrder = orderRepo.findById(order.getId()).orElseThrow();
		assertEquals(OrderStatus.PAYMENT_PENDING, savedOrder.getStatus());
		assertEquals(Long.valueOf(2_000L), savedOrder.getItemTotal());
		assertEquals(Long.valueOf(300L), savedOrder.getPointUsedTotal());
		assertEquals(Long.valueOf(1_700L), savedOrder.getPaymentAmount());

		List<Payment> payments = findPayments();
		assertEquals(1, payments.size());
		Payment savedPayment = payments.get(0);
		assertTrue(savedPayment.isReady());
		assertEquals(Long.valueOf(1_700L), savedPayment.getAmount());
		assertEquals(prepareIdempotencyKey, savedPayment.getPrepareIdempotencyKey());
		assertTrue(savedPayment.hasSamePrepareIdempotencyKey(prepareIdempotencyKey));
		assertNull(savedPayment.getConfirmIdempotencyKey()); // PG 승인 전에는 승인 키가 없다.

		assertReservedAmounts(300L);
	}

	@Test
	@DisplayName("동일 키로 재시도하면 결제와 예약을 추가 생성하거나 중복 예약하지 않는다")
	void givenSamePrepareIdempotencyKey_whenPreparePaymentAgain_thenKeepPaymentAndReservations() {
		// given
		PaymentPrepareRequest request = createRequest(300L);
		service.preparePayment(request, prepareIdempotencyKey);
		Payment firstPayment = findPayments().get(0);
		Long paymentId = firstPayment.getId();
		LocalDateTime expiresAt = firstPayment.getExpiresAt();
		Long inventoryReservationId = findInventoryReservations().get(0).getId();
		Long pointReservationId = findPointReservations().get(0).getId();

		// when
		service.preparePayment(request, prepareIdempotencyKey);

		// then
		List<Payment> payments = findPayments();
		assertEquals(1, payments.size());
		Payment retriedPayment = payments.get(0);
		assertEquals(paymentId, retriedPayment.getId());
		assertTrue(retriedPayment.isReady());
		assertEquals(prepareIdempotencyKey, retriedPayment.getPrepareIdempotencyKey());
		assertNull(retriedPayment.getConfirmIdempotencyKey());
		assertEquals(expiresAt, retriedPayment.getExpiresAt()); // 동일 요청은 유효기간도 연장하지 않는다.

		assertReservedAmounts(300L);
		assertEquals(inventoryReservationId, findInventoryReservations().get(0).getId());
		assertEquals(pointReservationId, findPointReservations().get(0).getId());

		Order savedOrder = orderRepo.findById(order.getId()).orElseThrow();
		assertEquals(OrderStatus.PAYMENT_PENDING, savedOrder.getStatus());
		assertEquals(Long.valueOf(300L), savedOrder.getPointUsedTotal());
		assertEquals(Long.valueOf(1_700L), savedOrder.getPaymentAmount());
	}

	@Test
	@DisplayName("포인트가 부족하면 먼저 수행된 재고 예약과 예약 행 저장까지 모두 롤백한다")
	void givenInsufficientPoint_whenPreparePayment_thenRollbackInventoryReservation() {
		// given: 잔액 1,000원보다 많은 1,100원을 요청한다. 상품 총액보다는 작다.
		PaymentPrepareRequest request = createRequest(1_100L);

		// when: 재고 예약 이후 포인트 검증에서 실패한다.
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> service.preparePayment(request, prepareIdempotencyKey)
		);

		// then: 실패한 서비스 트랜잭션 밖에서 조회해야 실제 롤백을 확인할 수 있다.
		assertTrue(error.getMessage().contains("Insufficient point"));
		Inventory savedInventory = inventoryRepo.findById(inventory.getId()).orElseThrow();
		assertEquals(10L, savedInventory.getStock());
		assertEquals(0L, savedInventory.getReserved());
		assertTrue(findInventoryReservations().isEmpty());

		Point savedPoint = pointRepo.findById(point.getId()).orElseThrow();
		assertEquals(Long.valueOf(1_000L), savedPoint.getBalance());
		assertEquals(Long.valueOf(0L), savedPoint.getReserved());
		assertTrue(findPointReservations().isEmpty());
		assertTrue(findPayments().isEmpty());

		Order savedOrder = orderRepo.findById(order.getId()).orElseThrow();
		assertEquals(OrderStatus.DRAFT, savedOrder.getStatus());
		assertEquals(Long.valueOf(0L), savedOrder.getPointUsedTotal());
		assertEquals(Long.valueOf(2_000L), savedOrder.getPaymentAmount());
	}

	private PaymentPrepareRequest createRequest(long pointUseAmount) {
		// 생성자/빌더가 확인되면 이 메서드만 실제 DTO 생성 코드로 교체한다.
		PaymentPrepareRequest request = mock(PaymentPrepareRequest.class);
		when(request.getUserId()).thenReturn(user.getId());
		when(request.getOrderId()).thenReturn(order.getId());
		when(request.getPointUseAmount()).thenReturn(pointUseAmount);
		when(request.getGatewayType()).thenReturn(PaymentGatewayType.TOSS);
		return request;
	}

	private void assertReservedAmounts(long pointAmount) {
		Inventory savedInventory = inventoryRepo.findById(inventory.getId()).orElseThrow();
		assertEquals(10L, savedInventory.getStock());
		assertEquals(2L, savedInventory.getReserved());

		List<InventoryReservation> inventoryReservations = findInventoryReservations();
		assertEquals(1, inventoryReservations.size());
		InventoryReservation inventoryReservation = inventoryReservations.get(0);
		assertTrue(inventoryReservation.isReserved());
		assertEquals(inventory.getId(), inventoryReservation.getInventoryId());
		assertEquals(product.getId(), inventoryReservation.getProductId());
		assertEquals(Long.valueOf(2L), inventoryReservation.getQty());

		Point savedPoint = pointRepo.findById(point.getId()).orElseThrow();
		assertEquals(Long.valueOf(1_000L), savedPoint.getBalance());
		assertEquals(Long.valueOf(pointAmount), savedPoint.getReserved());
		assertEquals(1_000L - pointAmount, savedPoint.availablePoint());

		List<PointReservation> pointReservations = findPointReservations();
		assertEquals(1, pointReservations.size());
		PointReservation pointReservation = pointReservations.get(0);
		assertEquals(PointReserveStatus.RESERVED, pointReservation.getStatus());
		assertEquals(user.getId(), pointReservation.getUserId());
		assertEquals(Long.valueOf(pointAmount), pointReservation.getAmount());
	}

	private List<Payment> findPayments() {
		// prepare 키로 테스트 결제를 구분한다. 승인 키나 LAZY order를 읽지 않는다.
		return paymentRepo.findAll().stream()
			.filter(payment -> payment.hasSamePrepareIdempotencyKey(prepareIdempotencyKey))
			.toList();
	}

	private List<InventoryReservation> findInventoryReservations() {
		return inventoryReserveRepo.findAll().stream()
			.filter(reservation -> order.getId().equals(reservation.getOrderId()))
			.toList();
	}

	private List<PointReservation> findPointReservations() {
		return pointReservationRepo.findAll().stream()
			.filter(reservation -> order.getId().equals(reservation.getOrderId()))
			.toList();
	}

	@AfterEach
	void cleanUp() {
		// 테스트 자체를 트랜잭션으로 감싸지 않으므로 생성한 데이터만 FK 순서대로 삭제한다.
		if (prepareIdempotencyKey != null) {
			findPayments().forEach(payment -> paymentRepo.deleteById(payment.getId()));
		}
		if (order != null) {
			findPointReservations().forEach(reservation -> pointReservationRepo.deleteById(reservation.getId()));
			findInventoryReservations().forEach(reservation -> inventoryReserveRepo.deleteById(reservation.getId()));
			orderRepo.deleteById(order.getId()); // cascade=ALL로 OrderProduct도 삭제한다.
		}
		if (inventory != null) inventoryRepo.deleteById(inventory.getId());
		if (point != null) pointRepo.deleteById(point.getId());
		if (product != null) productRepo.deleteById(product.getId());
		if (user != null) userRepo.deleteById(user.getId());
	}
}
