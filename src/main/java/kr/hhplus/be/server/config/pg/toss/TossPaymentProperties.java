package kr.hhplus.be.server.config.pg.toss;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.toss")
public record TossPaymentProperties(
	String baseUrl,
	String secretKey
) {
}
