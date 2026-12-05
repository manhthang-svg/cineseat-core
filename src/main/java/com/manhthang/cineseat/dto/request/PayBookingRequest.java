package com.manhthang.cineseat.dto.request;

import com.manhthang.cineseat.enums.MockPaymentResult;
import com.manhthang.cineseat.enums.PaymentMethod;
import jakarta.validation.constraints.NotNull;

public record PayBookingRequest(
        @NotNull PaymentMethod paymentMethod,
        MockPaymentResult simulate
) {
    public boolean shouldFail() {
        return simulate == MockPaymentResult.FAILED;
    }
}
