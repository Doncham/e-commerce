package kr.hhplus.be.server.application.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import kr.hhplus.be.server.api.order.request.OrderDraftItemRequest;
import kr.hhplus.be.server.domain.cart.Cart;
import kr.hhplus.be.server.domain.cartItem.CartItem;
import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.product.Product;
import kr.hhplus.be.server.domain.user.User;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.infrastructure.persistence.cartItem.CartItemRepository;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;

/**
 * JUnit 5 + Mockito 5 기준. Spring 컨텍스트 없이 실행한다.
 *
 * User/Cart/Product/CartItem/Inventory/OrderDraftItemRequest는 실제 객체를 사용한다.
 * 저장된 엔티티의 ID와 비활성 상품 상태만 ReflectionTestUtils로 설정한다.
 * 장바구니 수량과 재고 예약 수량은 실제 생성자/도메인 메서드로 설정한다.
 *
 * Repository와 구현이 제공되지 않은 OrderProduct의 정적 팩토리/반환 객체만
 * 모킹한다. 팩토리 내부의 주문 상품 생성 규칙, Bean Validation 실행,
 * DB 락/유니크 제약/멀티 인스턴스 동시성은 이 테스트의 검증 범위가 아니다.
 *
 * 대상 타입명은 제공된 소스의 orderDraftItemResolver를 그대로 사용한다.
 */
@ExtendWith(MockitoExtension.class)
class OrderDraftItemResolverTest {

	private static final Long USER_ID = 1000L;
	private static final Long CART_ITEM_ID = 10L;
	private static final Long PRODUCT_ID = 100L;

	@Mock private CartItemRepository cartItemRepository;
	@Mock private InventoryRepository inventoryRepository;
	@InjectMocks private orderDraftItemResolver resolver;

	@Test
	@DisplayName("동일한 cartItemId가 중복되면 DB 조회 전에 거절한다")
	void givenDuplicateCartItemIds_whenResolve_thenThrowBusinessExceptionBeforeQuery() {
		// given
		OrderDraftItemRequest first = createRequest(CART_ITEM_ID, 1L);
		OrderDraftItemRequest second = createRequest(CART_ITEM_ID, 2L);

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(first, second))
		);

		// then
		assertTrue(error.getMessage().contains("Duplicate cartItemId"));
		verifyNoInteractions(cartItemRepository, inventoryRepository);
	}

	@Test
	@DisplayName("요청한 장바구니 항목 중 일부가 없으면 거절한다")
	void givenMissingCartItem_whenResolve_thenThrowBusinessException() {
		// given
		OrderDraftItemRequest first = createRequest(CART_ITEM_ID, 1L);
		OrderDraftItemRequest second = createRequest(20L, 1L);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem found = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 3
		);
		createCartItems(found);

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(first, second))
		);

		// then
		assertTrue(error.getMessage().contains("Some cart items do not exist"));
		verifyNoInteractions(inventoryRepository);
	}

	@Test
	@DisplayName("타인 소유의 장바구니 항목은 거절한다")
	void givenCartItemOwnedByAnotherUser_whenResolve_thenThrowBusinessException() {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, 2L);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(2000L), product, 3
		);
		createCartItems(cartItem);

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(request))
		);

		// then
		assertTrue(error.getMessage().contains("Cart item is not owned by user"));
		verifyNoInteractions(inventoryRepository);
	}

	@Test
	@DisplayName("주문 수량이 장바구니 수량을 초과하면 거절한다")
	void givenOrderQuantityExceedingCartQuantity_whenResolve_thenThrowBusinessException() {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, 4L);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 3
		);
		createCartItems(cartItem);

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(request))
		);

		// then
		assertTrue(error.getMessage().contains("Order quantity exceeds cart quantity"));
		verifyNoInteractions(inventoryRepository);
	}

	@Test
	@DisplayName("판매 불가능한 상품은 재고 조회 전에 거절한다")
	void givenNonOrderableProduct_whenResolve_thenThrowBusinessExceptionBeforeInventoryQuery() {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, 2L);
		Product product = createProduct(PRODUCT_ID, false);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 3
		);
		createCartItems(cartItem);

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(request))
		);

		// then
		assertTrue(error.getMessage().contains("Product is not orderable"));
		verifyNoInteractions(inventoryRepository);
	}

	@Test
	@DisplayName("상품의 재고 데이터가 없으면 IllegalStateException을 던진다")
	void givenMissingInventory_whenResolve_thenThrowIllegalStateException() {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, 2L);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 3
		);
		createCartItems(cartItem);
		when(inventoryRepository.findByProductIdIn(List.of(PRODUCT_ID)))
			.thenReturn(List.of());

		// when
		IllegalStateException error = assertThrows(
			IllegalStateException.class,
			() -> resolver.resolve(USER_ID, List.of(request))
		);

		// then
		assertEquals("Inventory does not exist. productId=" + PRODUCT_ID, error.getMessage());
		verify(inventoryRepository).findByProductIdIn(List.of(PRODUCT_ID));
	}

	@ParameterizedTest(name = "총재고 {0}, 예약 {1}, 주문 3 → 가용 재고 2이므로 거절")
	@CsvSource({"2, 0", "5, 3"})
	@DisplayName("총재고 대신 예약을 제외한 가용 재고로 주문 가능 여부를 검사한다")
	void givenInsufficientAvailableStock_whenResolve_thenThrowBusinessException(
		long stock, long reserved
	) {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, 3L);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 5
		);
		createCartItems(cartItem);
		Inventory inventory = createInventory(product, stock, reserved);
		when(inventoryRepository.findByProductIdIn(List.of(PRODUCT_ID)))
			.thenReturn(List.of(inventory));

		// when
		BusinessException error = assertThrows(
			BusinessException.class,
			() -> resolver.resolve(USER_ID, List.of(request))
		);

		// then
		assertTrue(error.getMessage().contains("Insufficient stock"));
		assertInventoryUnchanged(inventory, stock, reserved);
	}

	@ParameterizedTest(name = "장바구니 5, 주문 {0}, 가용 재고 {0} → 성공하며 예약하지 않음")
	@ValueSource(longs = {1L, 3L, 5L})
	@DisplayName("일부 또는 전체 수량 주문은 가용 재고가 정확히 같아도 성공한다")
	void givenValidQuantityAndExactStock_whenResolve_thenReturnProductsWithoutReservation(
		long orderQty
	) {
		// given
		OrderDraftItemRequest request = createRequest(CART_ITEM_ID, orderQty);
		Product product = createProduct(PRODUCT_ID, true);
		CartItem cartItem = createCartItem(
			CART_ITEM_ID, createCart(USER_ID), product, 5
		);
		createCartItems(cartItem);
		long initialStock = orderQty + 2L;
		long initialReserved = 2L;
		Inventory inventory = createInventory(product, initialStock, initialReserved);
		when(inventoryRepository.findByProductIdIn(List.of(PRODUCT_ID)))
			.thenReturn(List.of(inventory));

		// when: 실제 OrderProduct.createFromCartItem()이 실행된다.
		List<OrderProduct> result = resolver.resolve(USER_ID, List.of(request));

		// then: 수량 1개당 OrderProduct 객체 하나가 생성된다.
		assertEquals(orderQty, result.size());
		result.forEach(orderProduct -> assertOrderProductSnapshot(orderProduct, product));
		assertInventoryUnchanged(inventory, initialStock, initialReserved);
		assertEquals(5L, cartItem.getQty());
	}

	private OrderDraftItemRequest createRequest(Long cartItemId, long orderQty) {
		return new OrderDraftItemRequest(cartItemId, orderQty);
	}

	private Cart createCart(Long ownerId) {
		User owner = User.create("user-" + ownerId + "@example.com", "테스트 사용자");
		// DB 저장 없이 조회된 사용자를 재현하기 위해 ID를 설정한다.
		ReflectionTestUtils.setField(owner, "id", ownerId);
		return Cart.of(owner);
	}

	private Product createProduct(Long productId, boolean active) {
		Product product = Product.createProduct("테스트 상품", "상품 설명", 1000L);
		ReflectionTestUtils.setField(product, "id", productId);
		// 비활성화 메서드가 없으므로 테스트 fixture에서만 필드 값을 설정한다.
		ReflectionTestUtils.setField(product, "isActive", active);
		return product;
	}

	private CartItem createCartItem(
		Long cartItemId, Cart cart, Product product, int qty
	) {
		// of()가 cart.addItem()을 호출하므로 양방향 관계도 실제로 구성된다.
		CartItem cartItem = CartItem.of(cart, product, qty);
		ReflectionTestUtils.setField(cartItem, "id", cartItemId);
		return cartItem;
	}

	private Inventory createInventory(Product product, long stock, long reserved) {
		Inventory inventory = Inventory.of(product, stock);
		if (reserved > 0L) {
			inventory.reserveStock(reserved);
		}
		return inventory;
	}

	private void createCartItems(CartItem... cartItems) {
		when(cartItemRepository.findAllByIdInWithProductCartUser(anyList()))
			.thenReturn(List.of(cartItems));
	}

	private void assertInventoryUnchanged(Inventory inventory, long stock, long reserved) {
		assertEquals(stock, inventory.getStock());
		assertEquals(reserved, inventory.getReserved());
		assertEquals(stock - reserved, inventory.availableStock());
	}
	private void assertOrderProductSnapshot(OrderProduct orderProduct, Product product) {
		assertEquals(product.getId(), orderProduct.getProductId());
		assertEquals(product.getName(), orderProduct.getProductNameSnap());
	}
}
