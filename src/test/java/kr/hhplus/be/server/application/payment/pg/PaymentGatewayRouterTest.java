package kr.hhplus.be.server.application.payment.pg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import kr.hhplus.be.server.domain.payment.PaymentGatewayType;

class PaymentGatewayRouterTest {

	@Test
	void 요청한_PG를_지원하는_구현체를_반환한다() {
		PaymentGatewayPort toss = mock(PaymentGatewayPort.class);
		when(toss.supports(PaymentGatewayType.TOSS)).thenReturn(true);
		PaymentGatewayRouter router = new PaymentGatewayRouter(List.of(toss));

		assertThat(router.route(PaymentGatewayType.TOSS)).isSameAs(toss);
	}

	@Test
	void 지원하는_구현체가_없으면_예외가_발생한다() {
		PaymentGatewayRouter router = new PaymentGatewayRouter(List.of(mock(PaymentGatewayPort.class)));

		assertThatThrownBy(() -> router.route(PaymentGatewayType.KAKAO))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("KAKAO");
	}
}
