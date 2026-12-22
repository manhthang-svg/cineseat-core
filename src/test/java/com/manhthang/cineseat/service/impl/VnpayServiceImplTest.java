package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.VnpayPaymentUrlResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VnpayServiceImplTest {

    private static final Long USER_ID = 42L;
    private static final Long BOOKING_ID = 5L;
    private static final Instant NOW = Instant.parse("2026-12-11T03:00:00Z");

    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private VnpayGateway vnpayGateway;

    private VnpayServiceImpl vnpayService;

    @BeforeEach
    void setUp() {
        vnpayService = new VnpayServiceImpl(bookingRepository, paymentRepository, vnpayGateway,
                Clock.fixed(NOW, ZoneOffset.UTC));
        Users user = Users.builder().username("customer").email("customer@example.com").password("password").build();
        user.setId(USER_ID);
        CustomUserDetails principal = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Booking booking(BookingStatus status, Instant expiresAt) {
        Booking booking = new Booking();
        booking.setId(BOOKING_ID);
        booking.setStatus(status);
        booking.setTotalAmount(new BigDecimal("90000.00"));
        booking.setExpiresAt(expiresAt);
        return booking;
    }

    @Test
    void pendingBooking_SavesPendingPaymentAndReturnsGatewayUrl() {
        Instant expiresAt = NOW.plusSeconds(600);
        String txnRef = "5T" + NOW.toEpochMilli();
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.PENDING, expiresAt)));
        when(vnpayGateway.buildPaymentUrl(txnRef, new BigDecimal("90000.00"), "Thanh toan ve CineSeat booking 5",
                "203.0.113.7", NOW, expiresAt)).thenReturn("https://sandbox.vnpayment.vn/pay?x=1");

        VnpayPaymentUrlResponse response = vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7");

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(saved.getValue().getPaymentMethod()).isEqualTo(PaymentMethod.VNPAY);
        assertThat(saved.getValue().getTxnRef()).isEqualTo(txnRef);
        assertThat(response.paymentUrl()).isEqualTo("https://sandbox.vnpayment.vn/pay?x=1");
        assertThat(response.expiresAt()).isEqualTo(expiresAt);
    }

    @Test
    void bookingOfAnotherUser_ThrowsNotFound() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_NOT_FOUND);
        verifyNoInteractions(vnpayGateway);
    }

    @Test
    void pendingButPastDeadline_ThrowsExpired() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.PENDING, NOW)));

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_EXPIRED);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void confirmedBooking_ThrowsNotPending() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.CONFIRMED, NOW.plusSeconds(600))));

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_NOT_PENDING);
        verify(paymentRepository, never()).save(any());
    }
}
