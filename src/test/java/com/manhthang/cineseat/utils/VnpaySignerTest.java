package com.manhthang.cineseat.utils;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VnpaySignerTest {

    private static final String SECRET = "secret";

    private static Map<String, String> params() {
        Map<String, String> params = new HashMap<>();
        params.put("vnp_TxnRef", "5T1");
        params.put("vnp_Amount", "9000000");
        params.put("vnp_OrderInfo", "Thanh toan ve");
        return params;
    }

    @Test
    void canonicalQuery_SortsKeysEncodesSpacesAsPlusAndSkipsEmptyValues() {
        Map<String, String> params = params();
        params.put("vnp_BankCode", "");

        assertThat(VnpaySigner.canonicalQuery(params))
                .isEqualTo("vnp_Amount=9000000&vnp_OrderInfo=Thanh+toan+ve&vnp_TxnRef=5T1");
    }

    @Test
    void canonicalQuery_EncodesReservedCharacters() {
        Map<String, String> params = Map.of("vnp_ReturnUrl", "https://metph.io.vn/payment/result?a=1&b=2");

        assertThat(VnpaySigner.canonicalQuery(params))
                .isEqualTo("vnp_ReturnUrl=https%3A%2F%2Fmetph.io.vn%2Fpayment%2Fresult%3Fa%3D1%26b%3D2");
    }

    @Test
    void sign_MatchesHmacSha512ComputedByOpenssl() {
        assertThat(VnpaySigner.sign(params(), SECRET)).isEqualTo(
                "ef467d748f7c6adff2f9f90d13666e49b09c84aaf87845736b95bada0289a6b1"
                        + "bb44c098f34d5b4bd2f75b33a225fca75227f29c636376084e38f0200f135802");
    }

    @Test
    void signedQuery_AppendsSecureHashOfTheQuery() {
        String query = VnpaySigner.signedQuery(params(), SECRET);

        assertThat(query).isEqualTo(VnpaySigner.canonicalQuery(params())
                + "&vnp_SecureHash=" + VnpaySigner.sign(params(), SECRET));
    }

    @Test
    void verify_AcceptsOwnSignatureInAnyCase() {
        Map<String, String> signed = params();
        signed.put("vnp_SecureHash", VnpaySigner.sign(params(), SECRET).toUpperCase());
        signed.put("vnp_SecureHashType", "HmacSHA512");

        assertThat(VnpaySigner.verify(signed, SECRET)).isTrue();
    }

    @Test
    void verify_RejectsTamperedAmount() {
        Map<String, String> signed = params();
        signed.put("vnp_SecureHash", VnpaySigner.sign(params(), SECRET));
        signed.put("vnp_Amount", "100");

        assertThat(VnpaySigner.verify(signed, SECRET)).isFalse();
    }

    @Test
    void verify_RejectsWrongSecretAndMissingHash() {
        Map<String, String> signed = params();
        signed.put("vnp_SecureHash", VnpaySigner.sign(params(), "other-secret"));

        assertThat(VnpaySigner.verify(signed, SECRET)).isFalse();
        assertThat(VnpaySigner.verify(params(), SECRET)).isFalse();
    }
}
