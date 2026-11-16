package kr.hhplus.be.server.infrastructure.persistence.pg.toss;


import org.springframework.stereotype.Component;

import kr.hhplus.be.server.application.payment.pg.PaymentGatewayType;
import kr.hhplus.be.server.domain.payment.PaymentGatewayPort;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class PaymentGatewayRouter {
	private final TossPaymentGatewayAdapter tossAdapter;

	public PaymentGatewayPort route(
		PaymentGatewayType gatewayType
	) {
		return switch (gatewayType) {
			case TOSS -> tossAdapter;
			case KAKAO ->
				throw new UnsupportedOperationException(
					"Kakao payment gateway is not supported yet."
				);
		};
	}
}
