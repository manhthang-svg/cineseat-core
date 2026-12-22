package com.manhthang.cineseat.utils;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VnpaySignerTest {

    private final Map<String, String> params = Map.of(
            "vnp_TxnRef", "5T1",
            "vnp_Amount", "9000000",
            "vnp_OrderInfo", "Thanh toan ve");

    @Test
    void canonicalQuery_SortsAndEncodes() {
        assertThat(VnpaySigner.canonicalQuery(params))
                .isEqualTo("vnp_Amount=9000000&vnp_OrderInfo=Thanh+toan+ve&vnp_TxnRef=5T1");
    }

    @Test
    void canonicalQuery_RealPaymentExample() {
        Map<String, String> real = new java.util.HashMap<>();
        real.put("vnp_Version", "2.1.0");
        real.put("vnp_Command", "pay");
        real.put("vnp_TmnCode", "TESTCODE");
        real.put("vnp_Amount", "9000000");
        real.put("vnp_CurrCode", "VND");
        real.put("vnp_TxnRef", "5T1796994855664");
        real.put("vnp_OrderInfo", "Thanh toan ve CineSeat booking 5");
        real.put("vnp_OrderType", "other");
        real.put("vnp_Locale", "vn");
        real.put("vnp_ReturnUrl", "https://metph.io.vn/payment/result");
        real.put("vnp_IpAddr", "113.161.1.1");
        real.put("vnp_CreateDate", "20261211201415");
        real.put("vnp_ExpireDate", "20261211202414");
        real.put("vnp_BankCode", "");

        System.out.println("\n===== 1. INPUT (HashMap, thứ tự lộn xộn) =====");
        real.forEach((k, v) -> System.out.println(k + " = [" + v + "]"));

        System.out.println("\n===== 2. SAU KHI SẮP XẾP (TreeMap) =====");
        new java.util.TreeMap<>(real).forEach((k, v) -> System.out.println(k + " = [" + v + "]"));

        String query = VnpaySigner.canonicalQuery(real);
        System.out.println("\n===== 3. OUTPUT canonicalQuery =====");
        System.out.println(query.replace("&", "\n&"));
        System.out.println();

        assertThat(query)
                .startsWith("vnp_Amount=9000000&vnp_Command=pay&vnp_CreateDate=20261211201415")
                .contains("vnp_OrderInfo=Thanh+toan+ve+CineSeat+booking+5")
                .contains("vnp_ReturnUrl=https%3A%2F%2Fmetph.io.vn%2Fpayment%2Fresult")
                .doesNotContain("vnp_BankCode")
                .endsWith("vnp_TxnRef=5T1796994855664&vnp_Version=2.1.0");
    }

    @Test
    void sign_MatchesOpenssl() {
        assertThat(VnpaySigner.sign(params, "secret")).isEqualTo(
                "ef467d748f7c6adff2f9f90d13666e49b09c84aaf87845736b95bada0289a6b1"
                        + "bb44c098f34d5b4bd2f75b33a225fca75227f29c636376084e38f0200f135802");
    }

    @Test
    void verify_AcceptsOwnSignature() {
        Map<String, String> signed = new java.util.HashMap<>(params);
        signed.put("vnp_SecureHash", VnpaySigner.sign(params, "secret"));
        signed.put("vnp_SecureHashType", "HmacSHA512");

        assertThat(VnpaySigner.verify(signed, "secret")).isTrue();
    }

    @Test
    void verify_RejectsTamperedAmountWrongSecretAndMissingHash() {
        Map<String, String> tampered = new java.util.HashMap<>(params);
        tampered.put("vnp_SecureHash", VnpaySigner.sign(params, "secret"));
        tampered.put("vnp_Amount", "100");

        Map<String, String> otherSecret = new java.util.HashMap<>(params);
        otherSecret.put("vnp_SecureHash", VnpaySigner.sign(params, "other-secret"));

        assertThat(VnpaySigner.verify(tampered, "secret")).isFalse();
        assertThat(VnpaySigner.verify(otherSecret, "secret")).isFalse();
        assertThat(VnpaySigner.verify(params, "secret")).isFalse();
    }
}
