package kr.hhplus.be.server.application.payment.pg;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import kr.hhplus.be.server.domain.payment.PaymentGatewayType;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class PaymentGatewayRouter {
	private final List<PaymentGatewayPort> gateways;

	public PaymentGatewayPort route(
		PaymentGatewayType gatewayType
	) {
		Objects.requireNonNull(gatewayType, "gatewayType");
		return gateways.stream()
			.filter(gateway -> gateway.supports(gatewayType))
			.findFirst()
			.orElseThrow(() -> new UnsupportedOperationException(
				gatewayType + " payment gateway is not supported yet."));
	}
}
