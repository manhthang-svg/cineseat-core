package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.config.properties.VnpayProperties;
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
import com.manhthang.cineseat.utils.VnpaySigner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class VnpayServiceImpl implements VnpayService {
    static final DateTimeFormatter VNPAY_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final BigDecimal MINOR_UNITS = BigDecimal.valueOf(100);

    private final VnpayProperties properties;
    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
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

        Map<String, String> params = new HashMap<>();
        params.put("vnp_Version", "2.1.0");
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", properties.tmnCode());
        params.put("vnp_Amount", toVnpayAmount(booking.getTotalAmount()));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_OrderInfo", "Thanh toan ve CineSeat booking " + booking.getId());
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", properties.returnUrl());
        params.put("vnp_IpAddr", clientIp);
        params.put("vnp_CreateDate", VNPAY_DATE.format(now));
        // Same deadline as the seat hold, so VNPay stops taking money once the seats are gone.
        params.put("vnp_ExpireDate", VNPAY_DATE.format(booking.getExpiresAt()));

        String paymentUrl = properties.payUrl() + "?" + VnpaySigner.signedQuery(params, properties.hashSecret());
        return new VnpayPaymentUrlResponse(booking.getId(), txnRef, paymentUrl, booking.getExpiresAt());
    }

    static String toVnpayAmount(BigDecimal amount) {
        return amount.multiply(MINOR_UNITS).toBigIntegerExact().toString();
    }
}
