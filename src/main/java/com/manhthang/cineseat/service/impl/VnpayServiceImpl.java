package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.VnpayPaymentUrlResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.service.VnpayService;
import com.manhthang.cineseat.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class VnpayServiceImpl implements VnpayService {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final VnpayGateway vnpayGateway;
    private final Clock clock;

    @Override
    public VnpayPaymentUrlResponse createPaymentUrl(Long bookingId, String clientIp) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();
        Booking booking = bookingRepository.findByIdAndUserIdAndDeletedFalse(bookingId, currentUser.getId())
                .orElseThrow(() -> new AppException(ErrorCode.BOOKING_NOT_FOUND));
        Instant now = clock.instant();

        switch (booking.getStatus()) {
            case CONFIRMED, CANCELLED -> throw new AppException(ErrorCode.BOOKING_NOT_PENDING);
            case EXPIRED -> throw new AppException(ErrorCode.BOOKING_EXPIRED);
            case PENDING -> {
                if (!booking.getExpiresAt().isAfter(now)) {
                    throw new AppException(ErrorCode.BOOKING_EXPIRED);
                }
            }
        }

        // A new reference per attempt: VNPay rejects a reused vnp_TxnRef.
        String txnRef = booking.getId() + "T" + now.toEpochMilli();
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setAmount(booking.getTotalAmount());
        payment.setPaymentMethod(PaymentMethod.VNPAY);
        payment.setStatus(PaymentStatus.PENDING);
        payment.setTxnRef(txnRef);
        paymentRepository.save(payment);

        // VNPay's deadline = the seat-hold deadline, so it stops taking money once the seats are released.
        String paymentUrl = vnpayGateway.buildPaymentUrl(txnRef, booking.getTotalAmount(),
                "Thanh toan ve CineSeat booking " + booking.getId(), clientIp, now, booking.getExpiresAt());
        return new VnpayPaymentUrlResponse(booking.getId(), txnRef, paymentUrl, booking.getExpiresAt());
    }
}
