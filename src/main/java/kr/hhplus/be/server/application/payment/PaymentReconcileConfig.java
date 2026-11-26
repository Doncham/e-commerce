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
		// 애플리케이션 종료 시, 스레드 풀에 제출된 작업이 완료될 때까지 기다림
		executor.setWaitForTasksToCompleteOnShutdown(true);
		// 스레드 풀이 종료될 때, 30초까지 작업 완료를 기다림
		executor.setAwaitTerminationSeconds(30);
		return executor;
	}
}