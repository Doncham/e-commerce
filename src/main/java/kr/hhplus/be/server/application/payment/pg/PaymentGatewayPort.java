package kr.hhplus.be.server.application.payment.pg;

import kr.hhplus.be.server.domain.payment.PaymentGatewayType;


import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelRequest;
import kr.hhplus.be.server.application.payment.pg.PaymentGatewayCancelResponse;

public interface PaymentGatewayPort {
	boolean supports(PaymentGatewayType gatewayType);

	PaymentGatewayResponse requestPayment(PaymentGatewayRequest request);
	PaymentGatewayCancelResponse cancel(PaymentGatewayCancelRequest request);

	GatewayConfirmResult confirm(PaymentConfirmCommand command);

	GatewayPaymentSnapshot lookup(PaymentConfirmCommand command);
}
