package kr.hhplus.be.server.api.payment.request;

import kr.hhplus.be.server.domain.order.Order;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.payment.PaymentStatus;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PayResponse {
	private Long paymentId;
	private String pgOrderId;
	private String paymentKey;
	private Long amount;
	private Long orderId;
	private PaymentStatus status;
	private String failReason;
	private String message;

	@Builder
	private PayResponse(Long paymentId, String pgOrderId, String paymentKey, Long amount, Long orderId, PaymentStatus status, String failReason, String message) {
		this.paymentId = paymentId;
		this.pgOrderId = pgOrderId;
		this.paymentKey = paymentKey;
		this.amount = amount;
		this.orderId = orderId;
		this.status = status;
		this.failReason = failReason;
		this.message = message;
	}

	// 이걸 지워서 문제가 없는지 확인하려면 테스트가 잘 짜여있어야함.
	public static PayResponse of(Order order, Payment payment) {
		String message = extractMessage(payment);
		return PayResponse.builder()
			.paymentId(payment.getId())
			.orderId(payment.getOrder().getId())
			.amount(payment.getAmount())
			.pgOrderId(payment.getPgOrderId())
			.status(payment.getStatus())
			.failReason(payment.getFailReason())
			.message(message)
			.paymentKey(payment.getPaymentKey())
			.build();
	}

	public static String extractMessage(Payment payment) {
		return switch (payment.getStatus()) {
			case READY ->
				"결제 준비 완료";

			case CONFIRMING ->
				"결제 결과 확인 중";

			case SUCCESS ->
				"결제 성공";

			case FAILED ->
				"결제 실패";

			case EXPIRED ->
				"결제 만료";

			case PARTIAL_CANCELED ->
				"부분 취소";

			case CANCELLED ->
				"결제 취소";

			case RESET ->
				"결제 재준비 필요";
		};
	}
}
