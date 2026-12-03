package kr.hhplus.be.server.application.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import kr.hhplus.be.server.TestFixture;
import kr.hhplus.be.server.domain.common.ReservationReleaseReason;
import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.inventoryReserve.InventoryReservation;
import kr.hhplus.be.server.domain.inventoryReserve.InventoryReserveStatus;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.product.Product;
import kr.hhplus.be.server.domain.user.User;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;
import kr.hhplus.be.server.infrastructure.persistence.inventoryReserve.InventoryReserveRepository;


@ExtendWith(MockitoExtension.class)
class InventoryReservationServiceTest {

	private static final Long ORDER_ID = 1L;
	private static final Long PRODUCT_ID = 100L;
	private static final Long INVENTORY_ID = 10L;

	@Mock
	private InventoryReserveRepository invReserveRepo;

	@Mock
	private InventoryRepository invRepo;

	@InjectMocks
	private InventoryReservationService service;

	private Product product;
	private Inventory inventory;
	private Order order;

	@BeforeEach
	void setUp() {
		product = createProduct(PRODUCT_ID);
		inventory = createInventory(INVENTORY_ID, product, 10L);
		// OrderProduct는 수량 1개당 1행이므로 같은 상품을 세 번 전달한다.
		order = createOrder(product, product, product);
	}

	@Test
	@DisplayName("예약이 없으면 주문 수량만큼 재고를 예약하고 예약 행을 저장한다")
	void givenNoReservation_whenReserveOrKeep_thenCreateReservation() {
		// given
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of());
		when(invRepo.findByProductIdInForUpdate(List.of(PRODUCT_ID)))
			.thenReturn(List.of(inventory));

		// when
		service.reserveOrKeep(order);

		// then
		assertEquals(10L, inventory.getStock());
		assertEquals(3L, inventory.getReserved());
		assertEquals(7L, inventory.availableStock());

		ArgumentCaptor<InventoryReservation> captor =
			ArgumentCaptor.forClass(InventoryReservation.class);
		verify(invReserveRepo).save(captor.capture());

		InventoryReservation saved = captor.getValue();
		assertEquals(ORDER_ID, saved.getOrderId());
		assertEquals(INVENTORY_ID, saved.getInventoryId());
		assertEquals(PRODUCT_ID, saved.getProductId());
		assertEquals(Long.valueOf(3L), saved.getQty());
		assertTrue(saved.isReserved());
	}

	@Test
	@DisplayName("활성 예약이 주문과 같으면 과거 해제 예약을 무시하고 기존 예약을 유지한다")
	void givenMatchingReservedAndOldReleased_whenReserveOrKeep_thenKeepReservation() {
		// given
		InventoryReservation reserved = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 3L, PRODUCT_ID
		);
		InventoryReservation oldReleased = InventoryReservation.reserve(
			ORDER_ID, 20L, 1L, 200L
		);
		oldReleased.release(ReservationReleaseReason.ORDER_CHANGED);
		inventory.reserveStock(3L);
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID))
			.thenReturn(List.of(reserved, oldReleased));

		// when
		service.reserveOrKeep(order);

		// then
		assertEquals(3L, inventory.getReserved());
		assertEquals(Long.valueOf(3L), reserved.getQty());
		assertTrue(reserved.isReserved());
		assertTrue(oldReleased.isReleased());
		verifyNoInteractions(invRepo);
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("해제된 예약은 현재 주문 수량으로 재사용하고 해제 사유를 초기화한다")
	void givenReleasedReservation_whenReserveOrKeep_thenReactivateWithCurrentQuantity() {
		// given
		InventoryReservation released = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 1L, PRODUCT_ID
		);
		released.release(ReservationReleaseReason.ORDER_CHANGED);
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of(released));
		when(invRepo.findByProductIdInForUpdate(List.of(PRODUCT_ID)))
			.thenReturn(List.of(inventory));

		// when
		service.reserveOrKeep(order);

		// then
		assertEquals(10L, inventory.getStock());
		assertEquals(3L, inventory.getReserved());
		assertTrue(released.isReserved());
		assertEquals(Long.valueOf(3L), released.getQty());
		assertNull(released.getReleaseReason());
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("확정된 예약이 있으면 결제 준비를 거절한다")
	void givenConfirmedReservation_whenReserveOrKeep_thenThrowIllegalStateException() {
		// given
		InventoryReservation confirmed = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 3L, PRODUCT_ID
		);
		confirmed.confirm();
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of(confirmed));

		// when
		assertThrows(IllegalStateException.class, () -> service.reserveOrKeep(order));

		// then
		assertTrue(confirmed.isConfirmed());
		verifyNoInteractions(invRepo);
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("활성 예약 수량이 주문 수량과 다르면 기존 예약을 변경하지 않고 거절한다")
	void givenMismatchedReservedQuantity_whenReserveOrKeep_thenThrowIllegalStateException() {
		// given
		InventoryReservation reserved = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 2L, PRODUCT_ID
		);
		inventory.reserveStock(2L);
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of(reserved));

		// when
		assertThrows(IllegalStateException.class, () -> service.reserveOrKeep(order));

		// then
		assertEquals(2L, inventory.getReserved());
		assertEquals(Long.valueOf(2L), reserved.getQty());
		assertTrue(reserved.isReserved());
		verifyNoInteractions(invRepo);
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("한 상품의 가용 재고가 부족하면 모든 상품의 예약 수량을 변경하지 않는다")
	void givenInsufficientAvailableStock_whenReserveOrKeep_thenRejectWithoutChangingInventories() {
		// given
		Product anotherProduct = createProduct(200L);
		Inventory insufficient = createInventory(20L, anotherProduct, 10L);
		insufficient.reserveStock(8L); // 총재고는 10개지만 가용 재고는 2개다.
		Order multipleProductOrder = createOrder(
			product, product, product,
			anotherProduct, anotherProduct, anotherProduct
		);
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of());
		when(invRepo.findByProductIdInForUpdate(List.of(PRODUCT_ID, 200L)))
			.thenReturn(List.of(inventory, insufficient));

		// when
		BusinessException error = assertThrows(
			BusinessException.class, () -> service.reserveOrKeep(multipleProductOrder)
		);

		// then
		assertTrue(error.getMessage().contains("Insufficient stock"));
		assertEquals(0L, inventory.getReserved());
		assertEquals(8L, insufficient.getReserved());
		assertEquals(10L, inventory.getStock());
		assertEquals(10L, insufficient.getStock());
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("주문 상품의 재고가 누락되면 예약을 생성하지 않고 거절한다")
	void givenMissingInventory_whenReserveOrKeep_thenThrowIllegalStateException() {
		// given
		when(invReserveRepo.findByOrderIdForUpdate(ORDER_ID)).thenReturn(List.of());
		when(invRepo.findByProductIdInForUpdate(List.of(PRODUCT_ID))).thenReturn(List.of());

		// when
		assertThrows(IllegalStateException.class, () -> service.reserveOrKeep(order));

		// then
		verify(invReserveRepo, never()).save(any(InventoryReservation.class));
	}

	@Test
	@DisplayName("예약을 확정하면 총재고와 예약 수량이 함께 감소한다")
	void givenReservedInventory_whenConfirm_thenDeductStockAndConfirmReservation() {
		// given
		Order twoItemOrder = createOrder(product, product);
		InventoryReservation reservation = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 2L, PRODUCT_ID
		);
		inventory.reserveStock(2L);
		when(invReserveRepo.findByOrderIdAndStatusForUpdate(
			ORDER_ID, InventoryReserveStatus.RESERVED
		)).thenReturn(List.of(reservation));
		when(invRepo.findByIdsForUpdate(List.of(INVENTORY_ID)))
			.thenReturn(List.of(inventory));

		// when
		service.confirm(twoItemOrder);

		// then
		assertTrue(reservation.isConfirmed());
		assertEquals(8L, inventory.getStock());
		assertEquals(0L, inventory.getReserved());
		assertEquals(8L, inventory.availableStock());
	}

	@Test
	@DisplayName("예약을 해제하면 총재고는 유지하고 예약 수량만 감소한다")
	void givenReservedInventory_whenReleaseAll_thenReleaseReservationWithoutDeductingStock() {
		// given
		InventoryReservation reservation = InventoryReservation.reserve(
			ORDER_ID, INVENTORY_ID, 2L, PRODUCT_ID
		);
		inventory.reserveStock(2L);
		when(invReserveRepo.findByOrderIdAndStatusForUpdate(
			ORDER_ID, InventoryReserveStatus.RESERVED
		)).thenReturn(List.of(reservation));
		when(invRepo.findByIdsForUpdate(List.of(INVENTORY_ID)))
			.thenReturn(List.of(inventory));

		// when
		service.releaseAll(ORDER_ID, ReservationReleaseReason.PAYMENT_FAILED);

		// then
		assertTrue(reservation.isReleased());
		assertEquals(ReservationReleaseReason.PAYMENT_FAILED, reservation.getReleaseReason());
		assertEquals(10L, inventory.getStock());
		assertEquals(0L, inventory.getReserved());
		assertEquals(10L, inventory.availableStock());
	}

	private Product createProduct(Long productId) {
		Product created = TestFixture.product("상품-" + productId, 1_000L);
		ReflectionTestUtils.setField(created, "id", productId);
		return created;
	}

	private Inventory createInventory(Long inventoryId, Product product, Long stock) {
		Inventory created = TestFixture.inventory(product, stock);
		ReflectionTestUtils.setField(created, "id", inventoryId);
		return created;
	}

	private Order createOrder(Product... products) {
		User user = TestFixture.user();
		Order created = Order.createDraft(user, "order-session-test");
		List<OrderProduct> items = Arrays.stream(products)
			.map(TestFixture::orderProduct)
			.toList();
		created.updateOrderDraft(
			items, "주문 메모", TestFixture.shippingFrom(TestFixture.address(user))
		);
		ReflectionTestUtils.setField(created, "id", ORDER_ID);
		return created;
	}
}
