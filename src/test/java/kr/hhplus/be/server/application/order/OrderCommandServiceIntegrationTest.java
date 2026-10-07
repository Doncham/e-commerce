package kr.hhplus.be.server.application.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import kr.hhplus.be.server.TestFixture;
import kr.hhplus.be.server.api.order.request.OrderDraftCreateRequest;
import kr.hhplus.be.server.api.order.response.OrderDraftResponse;
import kr.hhplus.be.server.domain.address.Address;
import kr.hhplus.be.server.domain.cart.Cart;
import kr.hhplus.be.server.domain.cartItem.CartItem;
import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.order.OrderStatus;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.product.Product;
import kr.hhplus.be.server.domain.user.User;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.infrastructure.persistence.address.AddressRepository;
import kr.hhplus.be.server.infrastructure.persistence.cart.CartRepository;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.orderproduct.OrderProductRepository;
import kr.hhplus.be.server.infrastructure.persistence.product.ProductRepository;
import kr.hhplus.be.server.infrastructure.persistence.user.UserRepository;

/**
 * 기존 TestFixture와 test 프로필을 사용하는 핵심 통합 테스트 5개.
 * 테스트에 @Transactional을 붙이지 않아 Service 커밋 후 DB를 조회한다.
 * 주문의 LAZY 컬렉션을 읽지 않고 OrderProductRepository로 상품을 따로 조회한다.
 *
 * Repository는 JpaRepository의 기본 CRUD를 제공한다고 가정한다.
 * CartRepository/ProductRepository/OrderProductRepository는 실제 패키지에 맞춘다.
 * findAll 후 필터링은 소량의 테스트 데이터용이다. 운영 조회 방식으로 사용하지 않는다.
 * 유니크 제약 검증은 멀티 인스턴스의 락/재시도 검증을 대신하지 않는다.
 * 재고 부족은 저장 전 검증 실패를 확인하며 INSERT 이후 롤백 테스트는 아니다.
 */
@SpringBootTest
@ActiveProfiles("test")
class OrderCommandServiceIntegrationTest {

	@Autowired private OrderCommandService service;
	@Autowired private OrderRepository orderRepo;
	@Autowired private OrderProductRepository orderProductRepo;
	@Autowired private UserRepository userRepo;
	@Autowired private ProductRepository productRepo;
	@Autowired private CartRepository cartRepo;
	@Autowired private InventoryRepository inventoryRepo;
	@Autowired private AddressRepository addressRepo;

	private User user;
	private Product product;
	private Cart cart;
	private CartItem cartItem;
	private Inventory inventory;
	private Address address;
	private String orderSessionId;
	private User otherUser;
	private Address otherAddress;

	@BeforeEach
	void setUp() {
		orderSessionId = UUID.randomUUID().toString();
		user = userRepo.save(TestFixture.user(UUID.randomUUID() + "@test.com", "테스트 사용자"));
		product = productRepo.save(TestFixture.product("테스트 상품", 1000L));
		cart = TestFixture.cart(user);
		cartItem = TestFixture.cartItem(cart, product, 5);
		cart = cartRepo.save(cart); // cascade=ALL로 CartItem도 저장한다.
		inventory = inventoryRepo.save(TestFixture.inventory(product, 10L));
		address = addressRepo.save(TestFixture.address(user));
	}

	@Test
	@DisplayName("신규 주문과 주문 상품을 저장한다")
	void givenNoOrder_whenCreateOrUpdateOrder_thenPersistDraftAndProducts() {
		// given
		OrderDraftCreateRequest request = createRequest(2L);

		// when
		OrderDraftResponse response = service.createOrUpdateOrder(request);

		// then
		assertNotNull(response.getOrderId());
		Order saved = orderRepo.findById(response.getOrderId()).orElseThrow();
		assertEquals(OrderStatus.DRAFT, saved.getStatus());
		assertEquals(Long.valueOf(2000L), saved.getItemTotal());
		assertEquals(Long.valueOf(2000L), saved.getPaymentAmount());
		assertEquals("문 앞에 놓아 주세요", saved.getMemo());
		assertEquals(address.getAddress(), saved.getShippingAddress().getAddress());
		List<OrderProduct> items = findOrderProducts();
		assertEquals(2, items.size());
		items.forEach(item -> {
			assertEquals(product.getId(), item.getProductId());
			assertEquals(product.getName(), item.getProductNameSnap());
			assertEquals(product.getPrice(), item.getUnitPrice());
		});
		assertEquals(1L, countOrders());
		Inventory savedInventory = inventoryRepo.findById(inventory.getId()).orElseThrow();
		assertEquals(10L, savedInventory.getStock());
		assertEquals(0L, savedInventory.getReserved());
	}

	@Test
	@DisplayName("기존 주문을 수정하고 이전 주문 상품을 삭제한다")
	void givenExistingDraft_whenCreateOrUpdateOrder_thenUpdateAndDeleteOldProducts() {
		// given
		Order existing = createSavedOrder();
		Long oldOrderProductId = findOrderProducts().get(0).getId();

		// when
		OrderDraftResponse response = service.createOrUpdateOrder(createRequest(3L));

		// then
		assertEquals(existing.getId(), response.getOrderId());
		Order saved = orderRepo.findById(existing.getId()).orElseThrow();
		assertEquals(OrderStatus.DRAFT, saved.getStatus());
		assertEquals("문 앞에 놓아 주세요", saved.getMemo());
		assertEquals(Long.valueOf(3000L), saved.getItemTotal());
		assertEquals(Long.valueOf(3000L), saved.getPaymentAmount());
		assertEquals(3, findOrderProducts().size());
		// order를 만들 때 같이 만든 orderProduct는 수정하면서 없어짐.
		assertFalse(orderProductRepo.existsById(oldOrderProductId));
		assertEquals(1L, countOrders());
	}

	@Test
	@DisplayName("가용 재고가 부족하면 주문을 저장하지 않는다")
	void givenInsufficientStock_whenCreateOrUpdateOrder_thenNotPersistOrder() {
		// given: 총재고 10개 중 8개가 예약되어 가용 재고는 2개다.
		inventory.reserveStock(8L);
		inventory = inventoryRepo.save(inventory);

		// when: 장바구니에는 5개가 있지만 가용 재고보다 많은 3개를 주문한다.
		assertThrows(BusinessException.class,
			() -> service.createOrUpdateOrder(createRequest(3L)));

		// then
		assertEquals(0L, countOrders());
		assertEquals(0, findOrderProducts().size());
		Inventory saved = inventoryRepo.findById(inventory.getId()).orElseThrow();
		assertEquals(10L, saved.getStock());
		assertEquals(8L, saved.getReserved());
	}

	@Test
	@DisplayName("타인 배송지를 거절하고 기존 주문을 유지한다")
	void givenOtherUsersAddress_whenCreateOrUpdateOrder_thenRejectModification() {
		// given
		Order existing = createSavedOrder();
		Long oldOrderProductId = findOrderProducts().get(0).getId();
		otherUser = userRepo.save(TestFixture.user(UUID.randomUUID() + "@test.com", "다른 사용자"));
		otherAddress = addressRepo.save(TestFixture.address(otherUser));
		OrderDraftCreateRequest request = new OrderDraftCreateRequest(
			otherAddress.getId(), "변경 메모", user.getId(), orderSessionId,
			List.of(TestFixture.orderDraftItemRequest(cartItem.getId(), null, 3L))
		);

		// when
		assertThrows(BusinessException.class, () -> service.createOrUpdateOrder(request));

		// then
		Order saved = orderRepo.findById(existing.getId()).orElseThrow();
		assertEquals(OrderStatus.DRAFT, saved.getStatus());
		assertEquals("기존 메모", saved.getMemo());
		assertEquals(address.getAddress(), saved.getShippingAddress().getAddress());
		assertEquals(Long.valueOf(1000L), saved.getPaymentAmount());
		List<OrderProduct> items = findOrderProducts();
		assertEquals(1, items.size());
		assertEquals(oldOrderProductId, items.get(0).getId());
	}

	private OrderDraftCreateRequest createRequest(long quantity) {
		return new OrderDraftCreateRequest(
			address.getId(), "문 앞에 놓아 주세요", user.getId(), orderSessionId,
			List.of(TestFixture.orderDraftItemRequest(cartItem.getId(), null, quantity))
		);
	}

	private Order createSavedOrder() {
		// createdOrder는 상품과 배송 정보를 채운다. draftOrder는 배송 정보를 반영하지 않는다.
		Order order = TestFixture.createdOrder(
			user, TestFixture.shippingFrom(address), orderSessionId,
			List.of(TestFixture.orderProduct(product)), 0L, "기존 메모", 0L
		);
		return orderRepo.save(order);
	}

	private List<OrderProduct> findOrderProducts() {
		// 각 테스트에서 새 Product를 생성하므로 해당 상품 ID로 테스트 데이터를 구분한다.
		// LAZY 연관관계 대신 직접 저장된 productId 필드만 읽는다.
		return orderProductRepo.findAll().stream()
			.filter(item -> product.getId().equals(item.getProductId())).toList();
	}

	private long countOrders() {
		return orderRepo.findAll().stream()
			.filter(order -> orderSessionId.equals(order.getOrderSessionId())).count();
	}

	@AfterEach
	void cleanUp() {
		// FK 의존 순서대로 이 테스트가 만든 데이터만 정리한다.
		if (orderSessionId != null) {
			orderRepo.findAll().stream()
				.filter(order -> orderSessionId.equals(order.getOrderSessionId()))
				.forEach(order -> orderRepo.deleteById(order.getId()));
		}
		if (inventory != null) inventoryRepo.deleteById(inventory.getId());
		if (cart != null && cart.getId() != null) cartRepo.deleteById(cart.getId());
		if (address != null) addressRepo.deleteById(address.getId());
		if (product != null) productRepo.deleteById(product.getId());
		if (user != null) userRepo.deleteById(user.getId());
		if (otherAddress != null) addressRepo.deleteById(otherAddress.getId());
		if (otherUser != null) userRepo.deleteById(otherUser.getId());
	}
}
