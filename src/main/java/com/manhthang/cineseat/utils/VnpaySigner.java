package com.manhthang.cineseat.utils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

public final class VnpaySigner {
    public static final String SECURE_HASH = "vnp_SecureHash";
    public static final String SECURE_HASH_TYPE = "vnp_SecureHashType";

    private VnpaySigner() {
    }

    // VNPay signs the same string it receives as the query: keys sorted, values URL-encoded in US-ASCII.
    public static String canonicalQuery(Map<String, String> params) {
        return new TreeMap<>(params).entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    public static String sign(Map<String, String> params, String secret) {
        return hmacSha512(secret, canonicalQuery(params));
    }

    public static String signedQuery(Map<String, String> params, String secret) {
        String query = canonicalQuery(params);
        return query + "&" + SECURE_HASH + "=" + hmacSha512(secret, query);
    }

    public static boolean verify(Map<String, String> params, String secret) {
        Map<String, String> unsigned = new HashMap<>(params);
        String received = unsigned.remove(SECURE_HASH);
        unsigned.remove(SECURE_HASH_TYPE);
        if (received == null || received.isBlank()) {
            return false;
        }
        byte[] expected = sign(unsigned, secret).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = received.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.US_ASCII);
    }

    private static String hmacSha512(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA512 is not available", e);
        }
    }
}
