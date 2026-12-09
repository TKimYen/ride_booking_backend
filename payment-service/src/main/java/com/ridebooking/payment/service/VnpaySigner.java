package com.ridebooking.payment.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Ký và kiểm chữ ký tham số VNPay (API 2.1.0).
 *
 * <p>Quy tắc: bỏ tham số rỗng, sắp theo tên (alphabet), nối
 * {@code key=URLEncoder.encode(value, US_ASCII)} bằng {@code &} thành {@code hashData};
 * {@code vnp_SecureHash = hex(HMAC-SHA512(hashSecret, hashData))}. Query string gửi
 * VNPay dùng cùng cách encode nên chuỗi ký và chuỗi gửi đi trùng nhau.
 */
public final class VnpaySigner {

    public static final String SECURE_HASH = "vnp_SecureHash";
    public static final String SECURE_HASH_TYPE = "vnp_SecureHashType";

    private VnpaySigner() {
    }

    /** Chuỗi {@code k=v&k=v} đã sắp xếp và encode, dùng cho cả hashData lẫn query. */
    public static String canonicalQuery(Map<String, String> params) {
        return new TreeMap<>(params).entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .filter(e -> !SECURE_HASH.equals(e.getKey()) && !SECURE_HASH_TYPE.equals(e.getKey()))
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    public static String sign(Map<String, String> params, String hashSecret) {
        return hmacSha512(hashSecret, canonicalQuery(params));
    }

    /** Query hoàn chỉnh gửi VNPay: tham số đã ký + {@code vnp_SecureHash}. */
    public static String signedQuery(Map<String, String> params, String hashSecret) {
        String query = canonicalQuery(params);
        return query + "&" + SECURE_HASH + "=" + hmacSha512(hashSecret, query);
    }

    /**
     * Kiểm chữ ký tham số VNPay gửi về (IPN / return). Tự bỏ
     * {@code vnp_SecureHash}, {@code vnp_SecureHashType} trước khi ký lại; so không
     * phân biệt hoa thường.
     */
    public static boolean verify(Map<String, String> params, String hashSecret) {
        String received = params.get(SECURE_HASH);
        if (received == null || received.isBlank() || hashSecret == null || hashSecret.isBlank()) {
            return false;
        }
        String expected = sign(params, hashSecret);
        return constantTimeEqualsIgnoreCase(expected, received.trim());
    }

    public static String hmacSha512(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Không tính được HMAC-SHA512", ex);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.US_ASCII);
    }

    private static boolean constantTimeEqualsIgnoreCase(String a, String b) {
        byte[] x = a.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        byte[] y = b.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(x, y);
    }
}
