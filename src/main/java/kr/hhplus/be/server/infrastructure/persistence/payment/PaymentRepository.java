package kr.hhplus.be.server.infrastructure.persistence.payment;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.hhplus.be.server.domain.payment.Payment;
import kr.hhplus.be.server.domain.payment.PaymentStatus;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
	Optional<Payment> findTopByOrderIdAndStatusOrderByIdDesc(Long orderId, PaymentStatus status);
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Payment p where p.id = :paymentId")
	Optional<Payment> findByIdForUpdate(@Param("paymentId") Long paymentId);


	Long countByOrderIdAndConfirmIdempotencyKey(Long orderId, String idempotencyKey);

	Long countByOrderId(Long orderId);

	@Query("""
		select p
		from Payment p
		join fetch p.order o
		join fetch o.orderProducts op
		left join fetch op.paymentCancel pc
		where p.id = :paymentId
		order by op.id asc
""")
	Optional<Payment> findByIdForPaymentDetailResponse(Long paymentId);

	Optional<Payment> findByOrderId(Long orderId);

	Optional<Payment> findByPgOrderId(String pgOrderId);

	//@Lock(LockModeType.PESSIMISTIC_WRITE)
	//Optional<Payment> findByPgOrderIdForUpdate(String pgOrderId);

	Optional<Payment> findByPaymentKey(String paymentKey);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
		select p
		from Payment p
		where p.order.id = :orderId
	""")
	Optional<Payment> findByOrderIdForUpdate(Long orderId);


	@Query("""
		select p
		from Payment p
		join fetch p.order o
		where p.id = :paymentId
""")
	Optional<Payment> findByIdWithOrder(@Param("paymentId") Long paymentId);

	// CREATE INDEX ix_payment_reconcile ON payment (status, next_reconcile_at, id);
	@Query(value = """
		SELECT p.* FROM payment p
		WHERE p.status = 'CONFIRMING'
		  AND p.next_reconcile_at <= :now
		ORDER BY p.next_reconcile_at, p.id
		LIMIT 1
		FOR UPDATE SKIP LOCKED
		""", nativeQuery = true)
	List<Payment> findOneReconcileCandidateForUpdate(@Param("now") LocalDateTime now);
}
