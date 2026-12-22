package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.enums.VnpayPaymentOutcome;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Component
@RequiredArgsConstructor
public class VnpayPaymentWriter {

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;
    private final BookingSeatRepository bookingSeatRepository;

    @Transactional
    public VnpayPaymentOutcome confirm(Long paymentId, Long bookingId, String transactionNo,
                                       String responseCode, Instant now) {
        // Conditional UPDATE: when two IPNs race, only one moves the payment out of PENDING.
        if (paymentRepository.markSuccessIfPending(paymentId, PaymentStatus.PENDING, PaymentStatus.SUCCESS,
                transactionNo, responseCode, now) != 1) {
            return VnpayPaymentOutcome.ALREADY_PROCESSED;
        }
        // Money is taken but the booking expired or was paid by another attempt: keep it for a refund.
        if (bookingRepository.confirmIfPending(bookingId, BookingStatus.PENDING, BookingStatus.CONFIRMED, now) != 1) {
            paymentRepository.updateStatusIf(paymentId, PaymentStatus.SUCCESS, PaymentStatus.REFUND_REQUIRED);
            return VnpayPaymentOutcome.REFUND_REQUIRED;
        }
        int sold = showtimeSeatRepository.sellSeatsOfBooking(bookingId, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.SOLD);
        if (sold != bookingSeatRepository.countByBookingIdAndDeletedFalse(bookingId)) {
            throw new AppException(ErrorCode.BOOKING_EXPIRED);
        }
        return VnpayPaymentOutcome.CONFIRMED;
    }

    @Transactional
    public VnpayPaymentOutcome fail(Long paymentId, String responseCode) {
        return paymentRepository.markFailedIfPending(paymentId, PaymentStatus.PENDING, PaymentStatus.FAILED, responseCode) == 1
                ? VnpayPaymentOutcome.FAILED
                : VnpayPaymentOutcome.ALREADY_PROCESSED;
    }
}
