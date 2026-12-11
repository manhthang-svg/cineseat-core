package com.manhthang.cineseat.dto.response;

import java.time.Instant;

public record VnpayPaymentUrlResponse(
        Long bookingId,
        String txnRef,
        String paymentUrl,
        Instant expiresAt
) {
}
