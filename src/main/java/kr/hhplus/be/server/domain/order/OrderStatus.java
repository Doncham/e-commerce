package kr.hhplus.be.server.domain.order;

public enum OrderStatus {
	DRAFT,
	PAYMENT_PENDING,
	CANCELED,
	PARTIAL_CANCELED,
	// FAILED, // 미사용: 결제 실패 시 주문은 DRAFT로 되돌린다.
	PAID;
}
