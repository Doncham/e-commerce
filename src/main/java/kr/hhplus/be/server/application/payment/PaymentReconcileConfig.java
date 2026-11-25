package kr.hhplus.be.server.application.payment;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class PaymentReconcileConfig {
	@Bean("paymentReconcileExecutor")
	public ThreadPoolTaskExecutor paymentReconcileExecutor() {
		var executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(5);
		executor.setMaxPoolSize(5);
		// 왜 5개로 했지?
		executor.setQueueCapacity(5);
		executor.setThreadNamePrefix("payment-reconcile-");
		// 이건 뭐지?
		executor.setWaitForTasksToCompleteOnShutdown(true);
		// 이건 뭐지?
		executor.setAwaitTerminationSeconds(30);
		return executor;
	}
}