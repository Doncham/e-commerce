package kr.hhplus.be.server.api.payment.request;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class CouponSelectionRequest {
	@NotNull
	private Long orderProductId;
	@NotNull
	private Long userCouponId;
	@Builder
	public CouponSelectionRequest(
		Long orderProductId,
		Long userCouponId
	) {
		this.orderProductId = orderProductId;
		this.userCouponId = userCouponId;
	}
}
