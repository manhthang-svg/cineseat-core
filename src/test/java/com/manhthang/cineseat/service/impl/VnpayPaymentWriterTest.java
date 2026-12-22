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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VnpayPaymentWriterTest {

    private static final Long PAYMENT_ID = 9L;
    private static final Long BOOKING_ID = 5L;
    private static final String TRANSACTION_NO = "14123456";
    private static final Instant NOW = Instant.parse("2026-12-11T03:05:00Z");

    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private ShowtimeSeatRepository showtimeSeatRepository;
    @Mock
    private BookingSeatRepository bookingSeatRepository;

    private VnpayPaymentWriter writer;

    @BeforeEach
    void setUp() {
        writer = new VnpayPaymentWriter(paymentRepository, bookingRepository, showtimeSeatRepository,
                bookingSeatRepository);
    }

    private void paymentMovesToSuccess(int rows) {
        when(paymentRepository.markSuccessIfPending(PAYMENT_ID, PaymentStatus.PENDING, PaymentStatus.SUCCESS,
                TRANSACTION_NO, "00", NOW)).thenReturn(rows);
    }

    @Test
    void confirm_PendingPaymentAndBooking_ConfirmsBookingAndSellsSeats() {
        paymentMovesToSuccess(1);
        when(bookingRepository.confirmIfPending(BOOKING_ID, BookingStatus.PENDING, BookingStatus.CONFIRMED, NOW))
                .thenReturn(1);
        when(showtimeSeatRepository.sellSeatsOfBooking(BOOKING_ID, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.SOLD))
                .thenReturn(2);
        when(bookingSeatRepository.countByBookingIdAndDeletedFalse(BOOKING_ID)).thenReturn(2L);

        VnpayPaymentOutcome outcome = writer.confirm(PAYMENT_ID, BOOKING_ID, TRANSACTION_NO, "00", NOW);

        assertThat(outcome).isEqualTo(VnpayPaymentOutcome.CONFIRMED);
        InOrder order = inOrder(paymentRepository, bookingRepository, showtimeSeatRepository);
        order.verify(paymentRepository).markSuccessIfPending(PAYMENT_ID, PaymentStatus.PENDING,
                PaymentStatus.SUCCESS, TRANSACTION_NO, "00", NOW);
        order.verify(bookingRepository).confirmIfPending(BOOKING_ID, BookingStatus.PENDING,
                BookingStatus.CONFIRMED, NOW);
        order.verify(showtimeSeatRepository).sellSeatsOfBooking(BOOKING_ID, ShowtimeSeatStatus.HELD,
                ShowtimeSeatStatus.SOLD);
    }

    @Test
    void confirm_PaymentAlreadyHandledByAnotherIpn_DoesNothingElse() {
        paymentMovesToSuccess(0);

        VnpayPaymentOutcome outcome = writer.confirm(PAYMENT_ID, BOOKING_ID, TRANSACTION_NO, "00", NOW);

        assertThat(outcome).isEqualTo(VnpayPaymentOutcome.ALREADY_PROCESSED);
        verifyNoInteractions(bookingRepository, showtimeSeatRepository);
    }

    @Test
    void confirm_BookingNoLongerPending_KeepsMoneyAsRefundRequiredAndSellsNothing() {
        paymentMovesToSuccess(1);
        when(bookingRepository.confirmIfPending(BOOKING_ID, BookingStatus.PENDING, BookingStatus.CONFIRMED, NOW))
                .thenReturn(0);
        when(paymentRepository.updateStatusIf(PAYMENT_ID, PaymentStatus.SUCCESS, PaymentStatus.REFUND_REQUIRED))
                .thenReturn(1);

        VnpayPaymentOutcome outcome = writer.confirm(PAYMENT_ID, BOOKING_ID, TRANSACTION_NO, "00", NOW);

        assertThat(outcome).isEqualTo(VnpayPaymentOutcome.REFUND_REQUIRED);
        verify(paymentRepository).updateStatusIf(PAYMENT_ID, PaymentStatus.SUCCESS, PaymentStatus.REFUND_REQUIRED);
        verify(showtimeSeatRepository, never()).sellSeatsOfBooking(any(), any(), any());
    }

    @Test
    void confirm_SomeSeatsNoLongerHeld_ThrowsSoTheTransactionRollsBack() {
        paymentMovesToSuccess(1);
        when(bookingRepository.confirmIfPending(BOOKING_ID, BookingStatus.PENDING, BookingStatus.CONFIRMED, NOW))
                .thenReturn(1);
        when(showtimeSeatRepository.sellSeatsOfBooking(BOOKING_ID, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.SOLD))
                .thenReturn(1);
        when(bookingSeatRepository.countByBookingIdAndDeletedFalse(BOOKING_ID)).thenReturn(2L);

        assertThatThrownBy(() -> writer.confirm(PAYMENT_ID, BOOKING_ID, TRANSACTION_NO, "00", NOW))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_EXPIRED);
    }

    @Test
    void fail_PendingPayment_MarksFailedWithResponseCode() {
        when(paymentRepository.markFailedIfPending(PAYMENT_ID, PaymentStatus.PENDING, PaymentStatus.FAILED, "24"))
                .thenReturn(1);

        assertThat(writer.fail(PAYMENT_ID, "24")).isEqualTo(VnpayPaymentOutcome.FAILED);
        verifyNoInteractions(bookingRepository, showtimeSeatRepository);
    }

    @Test
    void fail_PaymentAlreadyHandled_ReturnsAlreadyProcessed() {
        when(paymentRepository.markFailedIfPending(PAYMENT_ID, PaymentStatus.PENDING, PaymentStatus.FAILED, "24"))
                .thenReturn(0);

        assertThat(writer.fail(PAYMENT_ID, "24")).isEqualTo(VnpayPaymentOutcome.ALREADY_PROCESSED);
    }
}
