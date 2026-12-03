package kr.hhplus.be.server.application.inventory;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import kr.hhplus.be.server.domain.inventory.Inventory;
import kr.hhplus.be.server.domain.orderproduct.OrderProduct;
import kr.hhplus.be.server.infrastructure.persistence.inventory.InventoryRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class InventoryService {
	private final InventoryRepository inventoryRepo;

	public void restoreInventory(List<OrderProduct> orderProducts) {
		// OrderProduct 한 행이 1개이므로, 상품별 행 수가 복구할 수량이다.
		Map<Long, Long> qtyByProductId = orderProducts.stream()
			.collect(Collectors.groupingBy(OrderProduct::getProductId, Collectors.counting()));

		// 예약 경로와 같이 상품 ID 순서로 잠근다.
		List<Long> productIds = qtyByProductId.keySet().stream()
			.sorted()
			.toList();
		List<Inventory> inventories = inventoryRepo.findByProductIdInForUpdate(productIds);

		if (inventories.size() != productIds.size()) {
			throw new IllegalStateException("Some inventories do not exist. requestedProductIds=" + productIds);
		}

		inventories.forEach(inventory ->
			inventory.restore(qtyByProductId.get(inventory.getProduct().getId())));
	}
}
