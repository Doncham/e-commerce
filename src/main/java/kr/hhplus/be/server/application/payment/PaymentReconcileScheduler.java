package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.hhplus.be.server.domain.payment.PaymentGatewayPort;
import kr.hhplus.be.server.domain.payment.dto.GatewayConfirmResult;
import kr.hhplus.be.server.domain.payment.dto.GatewayPaymentSnapshot;
import kr.hhplus.be.server.domain.payment.dto.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.pg.toss.PaymentGatewayRouter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
// 멀티인스턴스 환경에서 스케줄러 개수를 조절하기 위한 설정
@ConditionalOnProperty(name = "payment.reconcile.enabled", havingValue = "true")
public class PaymentReconcileScheduler {
	private final PaymentReconcileClaimService claimService;
	private final PaymentGatewayRouter gatewayRouter;
	private final PaymentConfirmCompleteService completeService;
	private final Clock clock;
	private final Executor executor;

	// Qualifier를 생성자 인자에 붙여 전용 실행기를 명확히 선택한다.
	public PaymentReconcileScheduler(
		PaymentReconcileClaimService claimService,
		PaymentGatewayRouter gatewayRouter,
		PaymentConfirmCompleteService completeService,
		Clock clock,
		@Qualifier("paymentReconcileExecutor") Executor executor)
	{
			this.claimService = claimService;
			this.gatewayRouter = gatewayRouter;
			this.completeService = completeService;
			this.clock = clock;
			this.executor = executor;
	}

	// 스케줄 메서드에는 @Async, @Transactional을 붙이지 않는다.
	@Scheduled(fixedDelay = 1000)
	public void reconcile() {
		var futures = new ArrayList<CompletableFuture<Void>>();
		try {
			for (int i = 0; i < 5; i++) {
				// 다른 스레드에서 한 건 선점부터 시작한다.
				futures.add(CompletableFuture.runAsync(this::recoverOne, executor));
			}
		} catch (RuntimeException e) {
			// 종료 중 작업 제출이 거절되면 미제출 작업은 다음 실행에서 처리한다.
			// 작업 스레드가 선점하므로 제출되지 않은 작업은 lease도 잡지 않았다.
			log.warn("Payment task submission failed", e);
		} finally {
			// 일부 제출만 성공해도 그 작업들이 끝날 때까지 기다린다.
			// 다음 묶음이 계속 쌓이는 것을 막는다. PG 호출은 이미 병렬 실행 중이다.
			CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
		}
	}

	private void recoverOne() {
		Long paymentId = null;
		try {
			// 별도 서비스 프록시가 이 작업 스레드에서 짧은 TX를 시작하고 커밋한다.
			// 이렇게 길어지는게 보기 안좋아서 val를 쓰는듯
			// Optional<PaymentReconcileClaimService.Task> claimed = claimService.claimOne();
			var claimed = claimService.claimOne();
			if (claimed.isEmpty()) return;
			var task = claimed.get();
			paymentId = task.command().getPaymentId();
			pgLookAndRecover(task); // PG 호출은 TX 밖, 최종 DB 반영만 별도 TX
		} catch (Exception e) {
			// 한 건이 실패해도 나머지 작업은 계속한다.
			// 선점 이후 실패했다면 저장된 lease 만료 후 다시 선점할 수 있다.
			log.warn("Payment recovery failed. paymentId={}", paymentId, e);
		}
	}

	private void pgLookAndRecover(PaymentReconcileClaimService.Task task) {
		PaymentConfirmCommand command = task.command();
		PaymentGatewayPort route = gatewayRouter.route(command.getGatewayType());
		GatewayPaymentSnapshot snapshot = route.lookup(command); // DB 트랜잭션 없이 PG GET
		snapshot.validateAgainst(command); // paymentKey / pgOrderId / amount 비교

		if (!"IN_PROGRESS".equals(snapshot.status())) {
			completeService.reconcile(command, snapshot);
			return;
		}

		// 로컬 정책: 승인 시작 후 10분까지만 자동 재전송한다.
		// 이후에는 조회만 계속한다. 이 제한으로 결제 실패/만료를 판정하지 않는다.
		// task.confirmingAt()은 왜 검사하지?
		if (task.confirmingAt() == null || !LocalDateTime.now(clock)
			.isBefore(task.confirmingAt().plusMinutes(10))) {
			log.warn("Payment needs manual review. paymentId={}", command.getPaymentId());
			return;
		}

		// 원래 저장한 명령과 같은 멱등키로 한 번만 재전송한다.
		// approve()는 CONFIRMING이면 조기 반환하므로 gateway를 직접 호출한다.
		var result = gatewayRouter.route(command.getGatewayType()).confirm(command);
		if (result instanceof GatewayConfirmResult.Success success) {
			completeService.success(command, success);
		} else if (result instanceof GatewayConfirmResult.DefiniteFailure failure) {
			completeService.fail(command, failure);
		} else if (result instanceof GatewayConfirmResult.Expired expired) {
			completeService.expired(command, expired);
		}
		// RetryableFailure/Unknown은 그대로 둔다. 다음 조회가 다시 결과를 확인한다.
	}
}