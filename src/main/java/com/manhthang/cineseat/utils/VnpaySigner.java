package com.manhthang.cineseat.utils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class VnpaySigner {
    public static final String SECURE_HASH = "vnp_SecureHash";
    public static final String SECURE_HASH_TYPE = "vnp_SecureHashType";

    private VnpaySigner() {
    }

    public static String canonicalQuery(Map<String, String> params) {
        //Treemap tự sắp xếp list theo trữ cái (HashMap thì không sắp xếp),
        // bắt buộc phải sắp xếp nếu không mỗi thứ tự ngẫu nhiên sẽ ra 1 chữ kí khác
        Map<String, String> sorted = new TreeMap<>(params);

        List<String> pairs = new ArrayList<>();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            String value = e.getValue();
            if (value == null || value.isEmpty()) {
                continue;
            }
            String encodedValue = URLEncoder.encode(value, StandardCharsets.US_ASCII);
            pairs.add(e.getKey() + "=" + encodedValue);
        }

        return String.join("&", pairs);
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
        String expected = sign(unsigned, secret);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                received.toLowerCase().getBytes(StandardCharsets.US_ASCII));
    }

    private static String hmacSha512(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA512 is not available", e);
        }
    }
}
