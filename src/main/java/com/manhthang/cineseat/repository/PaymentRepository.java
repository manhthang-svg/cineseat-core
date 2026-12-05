package com.manhthang.cineseat.repository;

import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.enums.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    List<Payment> findByBookingIdInAndStatusAndDeletedFalse(Collection<Long> bookingIds, PaymentStatus status);
}
