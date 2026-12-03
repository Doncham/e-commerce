package kr.hhplus.be.server.api.firstcomecoupon;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import kr.hhplus.be.server.application.exception.GlobalExceptionHandler;
import kr.hhplus.be.server.application.firstcomeCoupon.FirstComeCouponEventService;

@ExtendWith(MockitoExtension.class)
class FirstComeCouponEventControllerTest {

	private static final String URL = "/api/v1/first-come-coupons/10/start";

	@Mock
	private FirstComeCouponEventService eventService;

	@Test
	@DisplayName("토큰이 일치하면 이벤트를 시작하고 204를 반환한다")
	void given_validToken_when_start_then_returnsNoContent() throws Exception {
		mockMvc("secret").perform(post(URL).header("X-Internal-Token", "secret"))
			.andExpect(status().isNoContent());

		verify(eventService).start(10L);
	}

	@Test
	@DisplayName("토큰이 다르면 401이다")
	void given_wrongToken_when_start_then_returnsUnauthorized() throws Exception {
		mockMvc("secret").perform(post(URL).header("X-Internal-Token", "wrong"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("AUTH_001"));

		verifyNoInteractions(eventService);
	}

	@Test
	@DisplayName("토큰 헤더가 없으면 401이다")
	void given_noToken_when_start_then_returnsUnauthorized() throws Exception {
		mockMvc("secret").perform(post(URL))
			.andExpect(status().isUnauthorized());

		verifyNoInteractions(eventService);
	}

	@Test
	@DisplayName("서버에 토큰이 설정되지 않으면 빈 토큰도 거절한다")
	void given_tokenNotConfigured_when_start_then_returnsUnauthorized() throws Exception {
		mockMvc("").perform(post(URL).header("X-Internal-Token", ""))
			.andExpect(status().isUnauthorized());

		verifyNoInteractions(eventService);
	}

	private MockMvc mockMvc(String configuredToken) {
		return MockMvcBuilders
			.standaloneSetup(new FirstComeCouponEventController(eventService, configuredToken))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();
	}
}
