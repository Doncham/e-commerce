package kr.hhplus.be.server.config.pg.toss;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(TossPaymentProperties.class)
public class TossPaymentConfig {
	@Bean
	public RestClient tossRestClient(
		TossPaymentProperties properties
	) {
		HttpClient httpClient =
			HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(3))
				.build();

		JdkClientHttpRequestFactory requestFactory =
			new JdkClientHttpRequestFactory(httpClient);

		// Toss 결제 처리 API 권장값
		requestFactory.setReadTimeout(
			Duration.ofSeconds(60)
		);

		return RestClient.builder()
			.baseUrl(properties.baseUrl())
			.requestFactory(requestFactory)
			.defaultHeaders(headers ->
				headers.setBasicAuth(
					properties.secretKey(),
					""
				)
			)
			.build();
	}
}
