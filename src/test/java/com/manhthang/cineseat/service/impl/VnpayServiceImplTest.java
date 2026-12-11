package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.config.properties.VnpayProperties;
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
import com.manhthang.cineseat.utils.VnpaySigner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VnpayServiceImplTest {

    private static final Long USER_ID = 42L;
    private static final Long BOOKING_ID = 5L;
    private static final String SECRET = "test-hash-secret";
    private static final Instant NOW = Instant.parse("2026-12-11T03:00:00Z");

    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private PaymentRepository paymentRepository;

    private VnpayServiceImpl vnpayService;

    @BeforeEach
    void setUp() {
        VnpayProperties properties = new VnpayProperties("TESTCODE", SECRET,
                "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html", "https://metph.io.vn/payment/result");
        vnpayService = new VnpayServiceImpl(properties, bookingRepository, paymentRepository,
                Clock.fixed(NOW, ZoneOffset.UTC));

        Users user = Users.builder()
                .username("customer")
                .email("customer@example.com")
                .password("password")
                .build();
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

    private static Map<String, String> queryParams(String url) {
        Map<String, String> params = new HashMap<>();
        UriComponentsBuilder.fromUriString(url).build().getQueryParams()
                .forEach((key, values) -> params.put(key, URLDecoder.decode(values.getFirst(), StandardCharsets.US_ASCII)));
        return params;
    }

    @Test
    void createPaymentUrl_PendingBooking_SavesPendingPaymentAndReturnsSignedUrl() {
        Instant expiresAt = NOW.plusSeconds(600);
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.PENDING, expiresAt)));

        VnpayPaymentUrlResponse response = vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7");

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(saved.capture());
        Payment payment = saved.getValue();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payment.getPaymentMethod()).isEqualTo(PaymentMethod.VNPAY);
        assertThat(payment.getAmount()).isEqualByComparingTo("90000");
        assertThat(payment.getTxnRef()).isEqualTo("5T" + NOW.toEpochMilli());

        assertThat(response.bookingId()).isEqualTo(BOOKING_ID);
        assertThat(response.txnRef()).isEqualTo(payment.getTxnRef());
        assertThat(response.expiresAt()).isEqualTo(expiresAt);
        assertThat(response.paymentUrl()).startsWith("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?");

        Map<String, String> params = queryParams(response.paymentUrl());
        assertThat(params)
                .containsEntry("vnp_Version", "2.1.0")
                .containsEntry("vnp_Command", "pay")
                .containsEntry("vnp_TmnCode", "TESTCODE")
                .containsEntry("vnp_Amount", "9000000")
                .containsEntry("vnp_CurrCode", "VND")
                .containsEntry("vnp_TxnRef", payment.getTxnRef())
                .containsEntry("vnp_IpAddr", "203.0.113.7")
                .containsEntry("vnp_ReturnUrl", "https://metph.io.vn/payment/result")
                .containsEntry("vnp_CreateDate", "20261211100000")
                .containsEntry("vnp_ExpireDate", "20261211101000");
        assertThat(VnpaySigner.verify(params, SECRET)).isTrue();
    }

    @Test
    void createPaymentUrl_BookingOfAnotherUser_ThrowsNotFound() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_NOT_FOUND);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void createPaymentUrl_PendingButPastDeadline_ThrowsExpired() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.PENDING, NOW)));

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_EXPIRED);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void createPaymentUrl_ConfirmedBooking_ThrowsNotPending() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(BookingStatus.CONFIRMED, NOW.plusSeconds(600))));

        assertThatThrownBy(() -> vnpayService.createPaymentUrl(BOOKING_ID, "203.0.113.7"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.BOOKING_NOT_PENDING);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void toVnpayAmount_ConvertsDongToMinorUnits() {
        assertThat(VnpayServiceImpl.toVnpayAmount(new BigDecimal("125000.00"))).isEqualTo("12500000");
    }
}
