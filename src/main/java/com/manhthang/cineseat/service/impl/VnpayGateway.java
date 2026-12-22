package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.config.properties.VnpayProperties;
import com.manhthang.cineseat.utils.VnpaySigner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class VnpayGateway {
    static final DateTimeFormatter VNPAY_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final BigDecimal MINOR_UNITS = BigDecimal.valueOf(100);

    private final VnpayProperties properties;

    public String buildPaymentUrl(String txnRef, BigDecimal amount, String orderInfo, String clientIp,
                                  Instant createdAt, Instant expiresAt) {
        Map<String, String> params = new HashMap<>();
        params.put("vnp_Version", "2.1.0");
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", properties.tmnCode());
        params.put("vnp_Amount", toVnpayAmount(amount));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_OrderInfo", orderInfo);
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", properties.returnUrl());
        params.put("vnp_IpAddr", clientIp);
        params.put("vnp_CreateDate", VNPAY_DATE.format(createdAt));
        params.put("vnp_ExpireDate", VNPAY_DATE.format(expiresAt));

        return properties.payUrl() + "?" + VnpaySigner.signedQuery(params, properties.hashSecret());
    }

    public boolean isValidSignature(Map<String, String> params) {
        return VnpaySigner.verify(params, properties.hashSecret());
    }

    public static String toVnpayAmount(BigDecimal amount) {
        return amount.multiply(MINOR_UNITS).toBigIntegerExact().toString();
    }
}
