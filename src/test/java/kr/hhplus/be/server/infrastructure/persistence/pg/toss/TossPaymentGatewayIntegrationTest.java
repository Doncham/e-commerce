package kr.hhplus.be.server.infrastructure.persistence.pg.toss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import kr.hhplus.be.server.domain.payment.PaymentGatewayType;
import kr.hhplus.be.server.application.payment.pg.GatewayConfirmResult;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.exception.TossApiException;

/**
 * 배치 전체가 아닌 PG 연동 계층의 통합 테스트.
 * 실제 Adapter -> Client -> JSON 직렬화/역직렬화 -> 응답 검증을 실행한다.
 * HTTP 응답만 대체하므로 Docker, 실제 Toss 키, DB가 필요하지 않다.
 * MockRestServiceServer는 실제 포트를 여는 서버가 아니다.
 * RestClient의 요청 팩토리를 테스트용으로 바꿔 요청을 검사하고 준비한 응답을 반환한다.
 */
// 전체 애플리케이션 대신 TestConfig에 등록한 빈만 스프링 컨테이너에 올린다. (오 이런 방법이 있구나)
// JUnit과 스프링 테스트 컨텍스트를 연결하므로 @Autowired를 사용할 수 있다.
@SpringJUnitConfig(TossPaymentGatewayIntegrationTest.TestConfig.class)
class TossPaymentGatewayIntegrationTest {

	private static final String BASE_URL = "https://api.tosspayments.com";
	private static final String PAYMENT_KEY = "test-payment-key";
	private static final String PG_ORDER_ID = "test-pg-order-id";
	private static final String IDEMPOTENCY_KEY = "test-confirm-idempotency-key";

	@Autowired
	// Mockito mock이 아닌 실제 Adapter. 내부의 Client도 실제 객체다.
	private TossPaymentGatewayAdapter adapter;

	@Autowired
	// 예상 요청(expect)과 가짜 응답(andRespond)을 등록하는 테스트 도구다.
	private MockRestServiceServer server;

	@BeforeEach
	void setUp() {
		// 스프링 컨텍스트의 빈은 테스트 간 재사용되므로 이전 기대값/호출 기록을 비운다.
		// 같은 server를 공유하는 이 클래스의 테스트는 순차 실행을 전제로 한다.
		server.reset();
	}

	@AfterEach
	void tearDown() {
		// expect()만 등록하고 실제 호출을 빼먹은 경우에도 테스트를 실패시킨다.
		// 요청 URL/헤더/본문 검사는 요청이 발생할 때 수행된다.
		server.verify();
	}

	@Test
	@DisplayName("정상 승인 응답이면 요청 정보와 멱등키를 검증하고 성공 결과를 반환한다")
	void givenValidApprovalResponse_whenConfirm_thenReturnSuccess() {
		// given: 요청 본문과 멱등키도 실제 Client를 통해 검증한다.
		// expect()는 지금 요청을 보내는 코드가 아니라 앞으로 올 요청에 대한 기대값이다.
		// 별도 횟수를 지정하지 않으면 해당 요청이 한 번 발생해야 한다.
		server.expect(requestTo(BASE_URL + "/v1/payments/confirm"))
			// andExpect()는 실제 Client가 만든 HTTP 요청의 조건을 추가한다.
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("Idempotency-Key", IDEMPOTENCY_KEY))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$.paymentKey").value(PAYMENT_KEY))
			.andExpect(jsonPath("$.orderId").value(PG_ORDER_ID))
			.andExpect(jsonPath("$.amount").value(10000))
			// 조건에 맞는 요청이 오면 HTTP 200과 아래 JSON 응답을 반환한다.
			.andRespond(withSuccess(paymentJson("DONE", 10000L,
				"\"2026-11-23T12:00:00+09:00\""), MediaType.APPLICATION_JSON));

		// when: 여기서 실제 Adapter -> Client -> RestClient 호출이 시작된다.
		// RestClient가 받은 JSON은 실제 Jackson 변환기를 통해 DTO로 역직렬화된다.
		var result = adapter.confirm(command());

		// then
		assertThat(result).isInstanceOf(GatewayConfirmResult.Success.class);
		var success = (GatewayConfirmResult.Success)result;
		assertThat(success.paymentKey()).isEqualTo(PAYMENT_KEY);
		// 테스트 Clock의 UTC 시간대로 변환되었는지 확인한다.
		assertThat(success.approvedAt()).isEqualTo(LocalDateTime.of(2026, 11, 23, 3, 0));
	}

	@Test
	@DisplayName("승인된 금액이 요청과 다르면 실패로 확정하지 않고 Unknown을 반환한다")
	void givenAmountMismatch_whenConfirm_thenReturnUnknown() {
		// given: PG는 DONE이지만 우리 요청 금액 10,000원과 다르다.
		expectConfirmResponse(paymentJson("DONE", 9000L,
			"\"2026-11-23T12:00:00+09:00\""));

		// when
		var result = adapter.confirm(command());

		// then: 이미 청구됐을 수 있으므로 DefiniteFailure로 처리하면 안 된다.
		assertThat(result).isInstanceOf(GatewayConfirmResult.Unknown.class);
	}

	@Test
	@DisplayName("승인 완료 응답에 승인 시각이 없으면 Unknown을 반환한다")
	void givenDoneWithoutApprovedAt_whenConfirm_thenReturnUnknown() {
		// given
		expectConfirmResponse(paymentJson("DONE", 10000L, "null"));

		// when
		var result = adapter.confirm(command());

		// then
		assertThat(result).isInstanceOf(GatewayConfirmResult.Unknown.class);
	}

	@Test
	@DisplayName("명확한 카드 승인 거절이면 확정 실패 결과를 반환한다")
	void givenCardRejection_whenConfirm_thenReturnDefiniteFailure() {
		// given
		server.expect(requestTo(BASE_URL + "/v1/payments/confirm"))
			.andExpect(method(HttpMethod.POST))
			// HTTP 오류 응답도 실제 Client의 onStatus 오류 처리기를 거친다.
			.andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON)
				.body("""
					{"code":"REJECT_CARD_PAYMENT","message":"카드 결제가 거절되었습니다."}
					"""));

		// when
		var result = adapter.confirm(command());

		// then: 오류 JSON 파싱 -> TossApiException -> 도메인 결과 변환까지 검증한다.
		assertThat(result).isEqualTo(new GatewayConfirmResult.DefiniteFailure(
			"REJECT_CARD_PAYMENT", "카드 결제가 거절되었습니다."));
	}

	@Test
	@DisplayName("결제 세션을 찾지 못해도 만료로 확정하지 않고 Unknown을 반환한다")
	void givenPaymentSessionNotFound_whenConfirm_thenReturnUnknown() {
		// given: 이 오류만으로 실제 결제 상태가 EXPIRED라고 판단하지 않는다.
		server.expect(requestTo(BASE_URL + "/v1/payments/confirm"))
			.andExpect(method(HttpMethod.POST))
			.andRespond(withStatus(HttpStatus.NOT_FOUND)
				.contentType(MediaType.APPLICATION_JSON)
				.body("""
					{"code":"NOT_FOUND_PAYMENT_SESSION","message":"결제 세션을 찾을 수 없습니다."}
					"""));

		// when
		var result = adapter.confirm(command());

		// then
		assertThat(result).isInstanceOf(GatewayConfirmResult.Unknown.class);
	}

	@Test
	@DisplayName("승인 응답을 받는 중 타임아웃이 발생하면 Unknown을 반환한다")
	void givenReadTimeout_whenConfirm_thenReturnUnknown() {
		// given: 실제 시간을 기다리지 않고 네트워크 예외 경로를 재현한다.
		// 운영 HTTP 클라이언트의 타임아웃 설정값 자체를 검증하는 테스트는 아니다.
		server.expect(requestTo(BASE_URL + "/v1/payments/confirm"))
			.andExpect(method(HttpMethod.POST))
			// IOException을 주입하면 RestClient가 ResourceAccessException으로 감싼다.
			// 그 예외를 Adapter가 Unknown으로 바꾸는 경로를 검증한다.
			.andRespond(withException(new SocketTimeoutException("Read timed out")));

		// when
		var result = adapter.confirm(command());

		// then: 서버 응답을 못 받아도 PG에서 승인됐을 수 있다.
		assertThat(result).isInstanceOf(GatewayConfirmResult.Unknown.class);
	}

	@DisplayName("승인 전 상태를 조회하면 승인 시각이 없어도 정상 조회 결과를 반환한다")
	@ParameterizedTest(name = "{displayName} [status={0}]")
	// 같은 테스트를 IN_PROGRESS와 EXPIRED로 각각 한 번씩 실행한다.
	@ValueSource(strings = {"IN_PROGRESS", "EXPIRED"})
	void givenUnapprovedPayment_whenLookup_thenReturnSnapshotWithoutApprovedAt(String status) {
		// given
		server.expect(requestTo(BASE_URL + "/v1/payments/" + PAYMENT_KEY))
			.andExpect(method(HttpMethod.GET))
			.andExpect(headerDoesNotExist("Idempotency-Key"))
			.andRespond(withSuccess(paymentJson(status, 10000L, "null"),
				MediaType.APPLICATION_JSON));

		// when
		var snapshot = adapter.lookup(command());

		// then: null 승인 시각을 무조건 오류로 취급하면 미확정 결제를 조회할 수 없다.
		assertThat(snapshot.status()).isEqualTo(status);
		assertThat(snapshot.paymentKey()).isEqualTo(PAYMENT_KEY);
		assertThat(snapshot.pgOrderId()).isEqualTo(PG_ORDER_ID);
		assertThat(snapshot.amount()).isEqualTo(10000L);
		assertThat(snapshot.approvedAt()).isNull();
		assertThat(snapshot.failureCode()).isNull();
		assertThat(snapshot.failureMessage()).isNull();
	}

	@Test
	@DisplayName("결제 조회 HTTP 오류는 결제 실패 상태로 바꾸지 않고 예외로 전달한다")
	void givenLookupHttpError_whenLookup_thenPropagateException() {
		// given
		server.expect(requestTo(BASE_URL + "/v1/payments/" + PAYMENT_KEY))
			.andExpect(method(HttpMethod.GET))
			.andRespond(withStatus(HttpStatus.NOT_FOUND)
				.contentType(MediaType.APPLICATION_JSON)
				.body("""
					{"code":"NOT_FOUND_PAYMENT","message":"결제 정보를 찾을 수 없습니다."}
					"""));

		// when & then: 예외를 받은 스케줄러의 상태 유지 동작은 별도 DB 통합 테스트 대상이다.
		assertThatThrownBy(() -> adapter.lookup(command()))
			.isInstanceOfSatisfying(TossApiException.class,
				error -> assertThat(error.getCode()).isEqualTo("NOT_FOUND_PAYMENT"));
	}

	private void expectConfirmResponse(String responseJson) {
		// 성공 HTTP 응답을 준비하는 공통 코드. 결제 성공 여부는 Adapter가 판단한다.
		server.expect(requestTo(BASE_URL + "/v1/payments/confirm"))
			.andExpect(method(HttpMethod.POST))
			.andRespond(withSuccess(responseJson, MediaType.APPLICATION_JSON));
	}

	private PaymentConfirmCommand command() {
		// 테스트끼리 요청 객체를 공유하지 않도록 매번 동일한 값의 새 객체를 만든다.
		return PaymentConfirmCommand.builder()
			.paymentId(1L)
			.orderId(10L)
			.gatewayType(PaymentGatewayType.TOSS)
			.paymentKey(PAYMENT_KEY)
			.pgOrderId(PG_ORDER_ID)
			.amount(10000L)
			.confirmIdempotencyKey(IDEMPOTENCY_KEY)
			.build();
	}

	// approvedAtJson은 JSON 문자열 리터럴 또는 null이다.
	// DTO를 직접 반환하지 않고 JSON을 만들어 실제 응답 파싱까지 검증한다.
	// extraFieldFromPg는 DTO에 없는 필드를 무시하는 설정도 확인하기 위한 값이다.
	private String paymentJson(String status, long amount, String approvedAtJson) {
		return """
			{
			  "paymentKey": "%s",
			  "orderId": "%s",
			  "status": "%s",
			  "totalAmount": %d,
			  "approvedAt": %s,
			  "failure": null,
			  "extraFieldFromPg": "ignored"
			}
			""".formatted(PAYMENT_KEY, PG_ORDER_ID, status, amount, approvedAtJson);
	}

	// 테스트에 필요한 의존성만 명시적으로 연결한다. DB/Redis/스케줄러는 등록하지 않는다.
	@Configuration(proxyBeanMethods = false)
	@Import({TossPaymentClient.class, TossPaymentGatewayAdapter.class})
	static class TestConfig {

		@Bean
		ObjectMapper objectMapper() {
			// OffsetDateTime 등 java.time 타입의 JSON 변환을 지원한다.
			// 운영 ObjectMapper 설정 전체를 불러오는 것은 아니다.
			return new ObjectMapper().registerModule(new JavaTimeModule());
		}

		@Bean
		Clock clock() {
			// 실행 날짜나 개발자 PC의 시간대에 상관없이 결과가 일정하도록 고정한다.
			// 이 Adapter에서는 Clock의 시간대를 승인 시각 변환에 사용한다.
			return Clock.fixed(Instant.parse("2026-11-23T00:00:00Z"), ZoneOffset.UTC);
		}

		@Bean
		RestClient.Builder tossRestClientBuilder(ObjectMapper mapper) {
			// URL이 Toss 주소여도 아래 mockServer가 연결되므로 외부로 요청하지 않는다.
			return RestClient.builder()
				.baseUrl(BASE_URL)
				.messageConverters(converters -> {
					// 응답 DTO와 오류 본문 파싱에 같은 ObjectMapper 설정을 적용한다.
					converters.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
					converters.add(new MappingJackson2HttpMessageConverter(mapper));
				});
		}

		@Bean
		MockRestServiceServer mockServer(RestClient.Builder builder) {
			// builder의 HTTP 요청 팩토리를 테스트용으로 교체한다.
			// 별도 서버 프로세스나 네트워크 포트를 생성하지 않는다.
			return MockRestServiceServer.bindTo(builder).build();
		}

		@Bean
		RestClient tossRestClient(RestClient.Builder builder, MockRestServiceServer server) {
			// server를 의존성으로 받아 bindTo(builder)가 먼저 실행되도록 보장한다.
			// 그래야 실제 Toss 서버가 아닌 테스트 응답을 사용한다.
			return builder.build();
		}
	}
}


