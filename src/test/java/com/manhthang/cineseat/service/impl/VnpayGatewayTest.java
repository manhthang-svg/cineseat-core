package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.config.properties.VnpayProperties;
import com.manhthang.cineseat.utils.VnpaySigner;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VnpayGatewayTest {

    private static final String SECRET = "test-hash-secret";

    private final VnpayGateway gateway = new VnpayGateway(new VnpayProperties("TESTCODE", SECRET,
            "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html", "https://metph.io.vn/payment/result"));

    @Test
    void buildPaymentUrl_SendsDocumentedParamsSignedWithTheSecret() {
        String url = gateway.buildPaymentUrl("5T1", new BigDecimal("90000.00"), "Thanh toan ve booking 5",
                "203.0.113.7", Instant.parse("2026-12-11T03:00:00Z"), Instant.parse("2026-12-11T03:10:00Z"));

        assertThat(url).startsWith("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?");
        Map<String, String> params = new HashMap<>();
        UriComponentsBuilder.fromUriString(url).build().getQueryParams().forEach((key, values) ->
                params.put(key, URLDecoder.decode(values.getFirst(), StandardCharsets.US_ASCII)));
        assertThat(params)
                .containsEntry("vnp_Version", "2.1.0")
                .containsEntry("vnp_Command", "pay")
                .containsEntry("vnp_TmnCode", "TESTCODE")
                .containsEntry("vnp_Amount", "9000000")
                .containsEntry("vnp_CurrCode", "VND")
                .containsEntry("vnp_TxnRef", "5T1")
                .containsEntry("vnp_OrderInfo", "Thanh toan ve booking 5")
                .containsEntry("vnp_ReturnUrl", "https://metph.io.vn/payment/result")
                .containsEntry("vnp_IpAddr", "203.0.113.7")
                .containsEntry("vnp_CreateDate", "20261211100000")
                .containsEntry("vnp_ExpireDate", "20261211101000");
        assertThat(VnpaySigner.verify(params, SECRET)).isTrue();
    }

    @Test
    void toVnpayAmount_MultipliesBy100() {
        assertThat(VnpayGateway.toVnpayAmount(new BigDecimal("125000.00"))).isEqualTo("12500000");
    }
}
