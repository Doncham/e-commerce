package kr.hhplus.be.server.application.order;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import kr.hhplus.be.server.api.order.request.OrderDraftCreateRequest;
import kr.hhplus.be.server.api.order.request.OrderDraftItemRequest;
import kr.hhplus.be.server.api.order.response.OrderDraftResponse;
import kr.hhplus.be.server.domain.address.Address;
import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.order.OrderStatus;
import kr.hhplus.be.server.domain.order.ShippingInfo;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.user.User;
import kr.hhplus.be.server.exception.BusinessException;
import kr.hhplus.be.server.exception.ErrorCode;
import kr.hhplus.be.server.infrastructure.persistence.address.AddressRepository;
import kr.hhplus.be.server.infrastructure.persistence.order.OrderRepository;
import kr.hhplus.be.server.infrastructure.persistence.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class OrderCommandServiceTest {

	private static final Long USER_ID = 1000L;
	private static final Long ORDER_ID = 100L;
	private static final Long ADDRESS_ID = 10L;
	private static final String SESSION_ID = "checkout-session-1";
	private static final String MEMO = "문 앞에 놓아 주세요";
	private static final String SHIPPING_ADDRESS = "서울시 테스트로 10";

	@Mock private OrderRepository orderRepo;
	@Mock private AddressRepository addressRepo;
	@Mock private UserRepository userRepo;
	@Mock private orderDraftItemResolver orderDraftItemResolver;
	@Mock private PaymentPreparationCleanupService paymentPreparationCleanupService;
	@InjectMocks private OrderCommandService service;

	private User user;
	private OrderDraftCreateRequest request;

	@BeforeEach
	void setUp() {
		user = User.create("user@example.com", "테스트 사용자");
		ReflectionTestUtils.setField(user, "id", USER_ID);
		request = new OrderDraftCreateRequest(
			ADDRESS_ID, MEMO, USER_ID, SESSION_ID,
			List.of(new OrderDraftItemRequest(10L, 1L), new OrderDraftItemRequest(20L, 2L))
		);
	}

	@Test
	@DisplayName("주문이 없으면 생성·저장하고 정상 응답을 반환한다")
	void givenNoExistingOrder_whenCreateOrUpdateOrder_thenCreateDraft() {
		// given
		when(orderRepo.findByUserIdAndOrderSessionIdForUpdate(USER_ID, SESSION_ID))
			.thenReturn(Optional.empty());
		when(userRepo.findById(USER_ID)).thenReturn(Optional.of(user));
		when(orderRepo.save(any(Order.class))).thenAnswer(invocation -> {
			Order order = invocation.getArgument(0);
			ReflectionTestUtils.setField(order, "id", ORDER_ID);
			return order;
		});
		givenOwnedAddress();
		List<OrderProduct> products = createResolvedProducts();
		when(orderDraftItemResolver.resolve(USER_ID, request.getItems())).thenReturn(products);

		// when
		OrderDraftResponse response = service.createOrUpdateOrder(request);

		// then
		ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
		verify(orderRepo).save(saved.capture());
		assertSame(user, saved.getValue().getUser());
		assertEquals(SESSION_ID, saved.getValue().getOrderSessionId());
		assertUpdated(saved.getValue(), products, response);
		verifyNoInteractions(paymentPreparationCleanupService);
	}

	@Test
	@DisplayName("기존 DRAFT는 상품을 교체하고 예약 정리 없이 수정한다")
	void givenDraftOrder_whenCreateOrUpdateOrder_thenUpdateWithoutCleanup() {
		// given
		Order order = createExistingDraft();
		givenExistingOrder(order);
		givenOwnedAddress();
		List<OrderProduct> products = createResolvedProducts();
		when(orderDraftItemResolver.resolve(USER_ID, request.getItems())).thenReturn(products);

		// when
		OrderDraftResponse response = service.createOrUpdateOrder(request);

		// then
		assertUpdated(order, products, response);
		verifyNoInteractions(paymentPreparationCleanupService, userRepo);
	}

	@Test
	@DisplayName("PAYMENT_PENDING은 정리 후 DRAFT로 복원하여 수정한다")
	void givenPaymentPendingOrder_whenCreateOrUpdateOrder_thenCleanupAndUpdate() {
		// given
		Order order = createPaymentPendingOrder();
		givenExistingOrder(order);
		givenOwnedAddress();
		List<OrderProduct> products = createResolvedProducts();
		when(orderDraftItemResolver.resolve(USER_ID, request.getItems())).thenReturn(products);
		// cleanup mock도 실제 성공 시의 DRAFT 복원 효과를 재현해야 한다.
		doAnswer(invocation -> {
			order.reopenDraft();
			return null;
		}).when(paymentPreparationCleanupService).cleanupForOrderChange(order);

		// when
		OrderDraftResponse response = service.createOrUpdateOrder(request);

		// then
		verify(paymentPreparationCleanupService).cleanupForOrderChange(order);
		assertUpdated(order, products, response);
	}

	@Test
	@DisplayName("결제 완료된 주문은 수정하지 않는다")
	void givenPaidOrder_whenCreateOrUpdateOrder_thenRejectModification() {
		// given
		Order order = createPaymentPendingOrder();
		order.paid();
		givenExistingOrder(order);

		// when
		assertThrows(BusinessException.class, () -> service.createOrUpdateOrder(request));

		// then
		assertEquals(OrderStatus.PAID, order.getStatus());
		verifyNoInteractions(addressRepo, orderDraftItemResolver,
			paymentPreparationCleanupService);
	}

	@Test
	@DisplayName("배송지가 없거나 타인 소유이면 주문 수정을 중단한다")
	void givenMissingOrUnownedAddress_whenCreateOrUpdateOrder_thenRejectModification() {
		// given
		Order order = createExistingDraft();
		List<OrderProduct> oldProducts = List.copyOf(order.getOrderProducts());
		givenExistingOrder(order);
		when(addressRepo.findByIdAndUserId(ADDRESS_ID, USER_ID)).thenReturn(Optional.empty());

		// when
		assertThrows(BusinessException.class, () -> service.createOrUpdateOrder(request));

		// then
		assertEquals(oldProducts, order.getOrderProducts());
		assertEquals("기존 메모", order.getMemo());
		verify(addressRepo).findByIdAndUserId(ADDRESS_ID, USER_ID);
		verifyNoInteractions(orderDraftItemResolver, paymentPreparationCleanupService);
	}

	@Test
	@DisplayName("결제 정리가 거절되면 예외를 전달하고 수정을 중단한다")
	void givenCleanupFailure_whenCreateOrUpdateOrder_thenStopModification() {
		// given
		Order order = createPaymentPendingOrder();
		givenExistingOrder(order);
		BusinessException failure = new BusinessException(
			ErrorCode.PAYMENT_CONFIRMING, "Payment confirmation is in progress."
		);
		doThrow(failure).when(paymentPreparationCleanupService).cleanupForOrderChange(order);

		// when
		BusinessException actual = assertThrows(
			BusinessException.class, () -> service.createOrUpdateOrder(request)
		);

		// then
		assertSame(failure, actual);
		assertEquals(OrderStatus.PAYMENT_PENDING, order.getStatus());
		verifyNoInteractions(addressRepo, orderDraftItemResolver);
	}

	// 객체 생성용 헬퍼
	private Order createExistingDraft() {
		Order order = Order.createDraft(user, SESSION_ID);
		ReflectionTestUtils.setField(order, "id", ORDER_ID);
		order.updateOrderDraft(
			List.of(OrderProduct.create(999L, "기존 상품", 1000L)),
			"기존 메모", new ShippingInfo(createAddress("기존 배송지"))
		);
		return order;
	}

	private Order createPaymentPendingOrder() {
		Order order = createExistingDraft();
		order.applyPaymentPreparation(100L, 200L, 700L);
		return order;
	}

	private List<OrderProduct> createResolvedProducts() {
		return List.of(
			OrderProduct.create(100L, "상품 A", 1200L),
			OrderProduct.create(200L, "상품 B", 800L),
			OrderProduct.create(200L, "상품 B", 800L)
		);
	}

	private Address createAddress(String addressText) {
		return Address.builder().user(user).receiver("김상원")
			.phoneNumber("010-1234-5678").zipcode("12345").address(addressText).build();
	}

	// 모킹 조건 설정용 헬퍼
	private void givenExistingOrder(Order order) {
		when(orderRepo.findByUserIdAndOrderSessionIdForUpdate(USER_ID, SESSION_ID))
			.thenReturn(Optional.of(order));
	}

	private void givenOwnedAddress() {
		when(addressRepo.findByIdAndUserId(ADDRESS_ID, USER_ID))
			.thenReturn(Optional.of(createAddress(SHIPPING_ADDRESS)));
	}

	// 세 정상 경로의 공통 결과 검증
	private void assertUpdated(
		Order order, List<OrderProduct> products, OrderDraftResponse response
	) {
		assertEquals(OrderStatus.DRAFT, order.getStatus());
		assertEquals(products, order.getOrderProducts());
		products.forEach(product -> assertSame(order, product.getOrder()));
		assertEquals(Long.valueOf(2800L), order.getItemTotal());
		assertEquals(Long.valueOf(2800L), order.getPaymentAmount());
		assertEquals(Long.valueOf(0L), order.getCouponDiscountTotal());
		assertEquals(Long.valueOf(0L), order.getPointUsedTotal());
		assertEquals(MEMO, order.getMemo());
		assertEquals(SHIPPING_ADDRESS, order.getShippingAddress().getAddress());
		assertEquals(order.getId(), response.getOrderId());
		assertEquals(OrderStatus.DRAFT, response.getOrderStatus());
		assertEquals(Long.valueOf(2800L), response.getItemTotal());
		assertEquals(Long.valueOf(2800L), response.getPaymentAmount());
		assertEquals(SHIPPING_ADDRESS, response.getAddress());
		assertEquals(MEMO, response.getMemo());
		assertEquals(3, response.getItems().size());
	}
}
