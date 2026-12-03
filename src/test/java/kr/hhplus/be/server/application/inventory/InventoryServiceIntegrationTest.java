package kr.hhplus.be.server.application.inventory;

import static org.assertj.core.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import kr.hhplus.be.server.TestFixture;
import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.domain.product.Product;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;
import kr.hhplus.be.server.infrastructure.persistence.product.ProductRepository;

@SpringBootTest
@ActiveProfiles("test")
class InventoryServiceIntegrationTest {

	private static final long INITIAL_STOCK = 10L;

	@Autowired private InventoryService inventoryService;
	@Autowired private InventoryRepository inventoryRepo;
	@Autowired private ProductRepository productRepo;
	@Autowired private TransactionTemplate transactionTemplate;

	private Product keyboard;
	private Product mouse;
	private Inventory keyboardInventory;
	private Inventory mouseInventory;

	@BeforeEach
	void setUp() {
		keyboard = productRepo.save(TestFixture.product("keyboard", 1_000L));
		mouse = productRepo.save(TestFixture.product("mouse", 1_000L));
		// 재고는 상품과 반대 순서로 만들어 재고 ID와 상품 ID가 어긋나게 한다.
		mouseInventory = inventoryRepo.save(TestFixture.inventory(mouse, INITIAL_STOCK));
		keyboardInventory = inventoryRepo.save(TestFixture.inventory(keyboard, INITIAL_STOCK));

		// 전제: 두 ID가 우연히 같으면 이 테스트는 버그를 잡지 못한다.
		assertThat(mouseInventory.getId()).isNotEqualTo(mouse.getId());
		assertThat(keyboardInventory.getId()).isNotEqualTo(keyboard.getId());
	}

	@AfterEach
	void tearDown() {
		inventoryRepo.deleteAllById(List.of(keyboardInventory.getId(), mouseInventory.getId()));
		productRepo.deleteAllById(List.of(keyboard.getId(), mouse.getId()));
	}

	@Test
	@DisplayName("취소한 상품의 재고만 복구한다 (재고 ID와 상품 ID가 달라도)")
	void given_differentIds_when_restore_then_onlyCanceledProductIncreases() {
		restore(orderProductOf(mouse));

		assertThat(stockOf(mouseInventory)).isEqualTo(INITIAL_STOCK + 1);
		assertThat(stockOf(keyboardInventory)).isEqualTo(INITIAL_STOCK);
	}

	@Test
	@DisplayName("같은 상품을 여러 개 취소하면 개수만큼 복구한다")
	void given_sameProductSeveralTimes_when_restore_then_increasesByCount() {
		restore(orderProductOf(mouse), orderProductOf(mouse), orderProductOf(mouse), orderProductOf(keyboard));

		assertThat(stockOf(mouseInventory)).isEqualTo(INITIAL_STOCK + 3);
		assertThat(stockOf(keyboardInventory)).isEqualTo(INITIAL_STOCK + 1);
	}

	@Test
	@DisplayName("재고가 없는 상품이 섞여 있으면 예외를 던지고 아무것도 복구하지 않는다")
	void given_productWithoutInventory_when_restore_then_throwsAndRollsBack() {
		OrderProduct unknown = TestFixture.orderProduct(Long.MAX_VALUE, "unknown", 1_000L);

		assertThatThrownBy(() -> restore(orderProductOf(mouse), unknown))
			.isInstanceOf(IllegalStateException.class);
		assertThat(stockOf(mouseInventory)).isEqualTo(INITIAL_STOCK);
	}

	// 실제로는 취소 트랜잭션 안에서 호출된다.
	private void restore(OrderProduct... orderProducts) {
		transactionTemplate.executeWithoutResult(status ->
			inventoryService.restoreInventory(List.of(orderProducts)));
	}

	private OrderProduct orderProductOf(Product product) {
		return TestFixture.orderProduct(product.getId(), product.getName(), product.getPrice());
	}

	private long stockOf(Inventory inventory) {
		return inventoryRepo.findById(inventory.getId()).orElseThrow().getStock();
	}
}
