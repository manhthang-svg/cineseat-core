package com.manhthang.cineseat.repository;

import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.enums.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByTxnRefAndDeletedFalse(String txnRef);

    @Modifying
    @Query("""
            UPDATE Payment p
            SET p.status = :success,
                p.transactionId = :transactionNo,
                p.providerResponseCode = :responseCode,
                p.paidAt = :paidAt
            WHERE p.id = :id
              AND p.status = :pending
              AND p.deleted = false
            """)
    int markSuccessIfPending(Long id, PaymentStatus pending, PaymentStatus success,
                             String transactionNo, String responseCode, Instant paidAt);

    @Modifying
    @Query("""
            UPDATE Payment p
            SET p.status = :failed,
                p.providerResponseCode = :responseCode
            WHERE p.id = :id
              AND p.status = :pending
              AND p.deleted = false
            """)
    int markFailedIfPending(Long id, PaymentStatus pending, PaymentStatus failed, String responseCode);

    @Modifying
    @Query("""
            UPDATE Payment p
            SET p.status = :to
            WHERE p.id = :id
              AND p.status = :from
              AND p.deleted = false
            """)
    int updateStatusIf(Long id, PaymentStatus from, PaymentStatus to);

    List<Payment> findByBookingIdInAndStatusAndDeletedFalse(Collection<Long> bookingIds, PaymentStatus status);
}
