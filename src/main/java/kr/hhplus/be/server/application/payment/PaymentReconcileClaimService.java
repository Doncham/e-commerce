package kr.hhplus.be.server.application.payment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.application.payment.pg.PaymentConfirmCommand;
import kr.hhplus.be.server.infrastructure.persistence.payment.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentReconcileClaimService {
	private final PaymentRepository paymentRepository;
	private final Clock clock;

	@Transactional
	public Optional<Task> claimOne() {
		LocalDateTime now = LocalDateTime.now(clock);
		List<Payment> candidates = paymentRepository.findOneReconcileCandidateForUpdate(now);
		if (candidates.isEmpty()) {
			return Optional.empty();
		}

		Payment payment = candidates.get(0);
		payment.claimReconcile(now);
		if (payment.getReconcileAttemptCount() >= 10) {
			log.warn("Repeated payment recovery. paymentId={}, attempts={}",
				payment.getId(), payment.getReconcileAttemptCount());
		}

		// 트랜잭션 밖으로 JPA 엔티티 대신 기존 승인 명령의 스냅샷을 전달한다.
		PaymentConfirmCommand command = PaymentConfirmCommand.builder()
			.paymentId(payment.getId())
			.orderId(payment.getOrder().getId())
			.gatewayType(payment.getGatewayType())
			.paymentKey(payment.getPaymentKey())
			.pgOrderId(payment.getPgOrderId())
			.amount(payment.getAmount())
			.confirmIdempotencyKey(payment.getConfirmIdempotencyKey())
			.build();

		// 프록시가 nextReconcileAt 변경을 커밋하고 락을 해제한 뒤 반환한다.
		return Optional.of(new Task(command, payment.getConfirmingAt()));
	}

	public record Task(PaymentConfirmCommand command, LocalDateTime confirmingAt) {}
}