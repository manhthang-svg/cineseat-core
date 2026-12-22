package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.config.properties.VnpayProperties;
import com.manhthang.cineseat.dto.response.VnpayIpnResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.enums.VnpayPaymentOutcome;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.utils.VnpaySigner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VnpayIpnHandlerTest {

    private static final String SECRET = "test-hash-secret";
    private static final String TXN_REF = "5T1";
    private static final Instant NOW = Instant.parse("2026-12-11T03:05:00Z");

    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private VnpayPaymentWriter vnpayPaymentWriter;

    private VnpayIpnHandler handler;

    @BeforeEach
    void setUp() {
        VnpayGateway gateway = new VnpayGateway(new VnpayProperties("TESTCODE", SECRET,
                "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html", "https://metph.io.vn/payment/result"));
        handler = new VnpayIpnHandler(gateway, paymentRepository, vnpayPaymentWriter, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static Map<String, String> signedIpn(String amount) {
        return signedIpn(amount, "00", "00");
    }

    private static Map<String, String> signedIpn(String amount, String responseCode, String transactionStatus) {
        Map<String, String> params = new HashMap<>();
        params.put("vnp_TmnCode", "TESTCODE");
        params.put("vnp_Amount", amount);
        params.put("vnp_ResponseCode", responseCode);
        params.put("vnp_TransactionStatus", transactionStatus);
        params.put("vnp_TransactionNo", "14123456");
        params.put("vnp_TxnRef", TXN_REF);
        params.put("vnp_SecureHash", VnpaySigner.sign(params, SECRET));
        params.put("vnp_SecureHashType", "HmacSHA512");
        return params;
    }

    private static Payment payment(PaymentStatus status) {
        Booking booking = new Booking();
        booking.setId(5L);
        Payment payment = new Payment();
        payment.setId(9L);
        payment.setBooking(booking);
        payment.setAmount(new BigDecimal("90000.00"));
        payment.setPaymentMethod(PaymentMethod.VNPAY);
        payment.setStatus(status);
        payment.setTxnRef(TXN_REF);
        return payment;
    }

    @Test
    void wrongSignature_Returns97() {
        Map<String, String> params = signedIpn("9000000");
        params.put("vnp_Amount", "100");

        assertThat(handler.handle(params)).isEqualTo(VnpayIpnResponse.invalidSignature());
        verifyNoInteractions(paymentRepository);
    }

    @Test
    void unknownTxnRef_Returns01() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.empty());

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.orderNotFound());
    }

    @Test
    void amountDiffers_Returns04() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.PENDING)));

        assertThat(handler.handle(signedIpn("100"))).isEqualTo(VnpayIpnResponse.invalidAmount());
    }

    @Test
    void paymentAlreadyProcessed_Returns02() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.SUCCESS)));

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.alreadyConfirmed());
    }

    @Test
    void unexpectedError_Returns99() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenThrow(new IllegalStateException("db down"));

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.unknownError());
    }

    @Test
    void successfulPayment_ConfirmsBookingAndReturns00() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.PENDING)));
        when(vnpayPaymentWriter.confirm(9L, 5L, "14123456", "00", NOW)).thenReturn(VnpayPaymentOutcome.CONFIRMED);

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.confirmed());
        verify(vnpayPaymentWriter, never()).fail(any(), any());
    }

    @Test
    void customerCancelled_MarksFailedAndReturns00() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.PENDING)));
        when(vnpayPaymentWriter.fail(9L, "24")).thenReturn(VnpayPaymentOutcome.FAILED);

        assertThat(handler.handle(signedIpn("9000000", "24", "02"))).isEqualTo(VnpayIpnResponse.confirmed());
        verify(vnpayPaymentWriter, never()).confirm(any(), any(), any(), any(), any());
    }

    @Test
    void paidAfterBookingExpired_StillReturns00SoVnpayStopsRetrying() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.PENDING)));
        when(vnpayPaymentWriter.confirm(9L, 5L, "14123456", "00", NOW)).thenReturn(VnpayPaymentOutcome.REFUND_REQUIRED);

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.confirmed());
    }

    @Test
    void concurrentDuplicateWonByOtherCall_Returns02() {
        when(paymentRepository.findByTxnRefAndDeletedFalse(TXN_REF)).thenReturn(Optional.of(payment(PaymentStatus.PENDING)));
        when(vnpayPaymentWriter.confirm(9L, 5L, "14123456", "00", NOW)).thenReturn(VnpayPaymentOutcome.ALREADY_PROCESSED);

        assertThat(handler.handle(signedIpn("9000000"))).isEqualTo(VnpayIpnResponse.alreadyConfirmed());
    }
}
