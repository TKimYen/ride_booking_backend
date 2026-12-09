package com.ridebooking.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Ký/kiểm chữ ký VNPay với vector cố định. Giá trị mong đợi tính độc lập bằng
 * Python ({@code hmac.new(secret, hashData, sha512)} + {@code urllib.parse.quote_plus}),
 * không lấy lại từ chính code đang test. Secret là giá trị GIẢ.
 */
class VnpaySignerTest {

    private static final String SECRET = "TESTSECRETKEY0123456789ABCDEFGHIJ";
    private static final String EXPECTED_HASH_DATA = "vnp_Amount=50000000&vnp_Command=pay"
            + "&vnp_CreateDate=20261209100000&vnp_CurrCode=VND&vnp_ExpireDate=20261209101000"
            + "&vnp_IpAddr=127.0.0.1&vnp_Locale=vn&vnp_OrderInfo=Thanh+toan+ve+XeGo+ABC123"
            + "&vnp_OrderType=other&vnp_ReturnUrl=http%3A%2F%2Flocalhost%3A5173%2Fpayment%2Fvnpay-return"
            + "&vnp_TmnCode=TESTTMN1&vnp_TxnRef=ABC123_1700000000000&vnp_Version=2.1.0";
    private static final String EXPECTED_HASH = "09377bd2f828433322d4ff0dfb04bd14c63d9f3c95a2b93b402b9c34eec33ef9"
            + "77f09f9782e5dc14b2251aca9ec2f0d34473a920214e97030b610ddccf922620";

    static Map<String, String> sampleParams() {
        Map<String, String> p = new LinkedHashMap<>();
        // Cố ý KHÔNG theo thứ tự alphabet: signer phải tự sắp xếp.
        p.put("vnp_Version", "2.1.0");
        p.put("vnp_Command", "pay");
        p.put("vnp_TmnCode", "TESTTMN1");
        p.put("vnp_Amount", "50000000");
        p.put("vnp_CurrCode", "VND");
        p.put("vnp_TxnRef", "ABC123_1700000000000");
        p.put("vnp_OrderInfo", "Thanh toan ve XeGo ABC123");
        p.put("vnp_OrderType", "other");
        p.put("vnp_Locale", "vn");
        p.put("vnp_ReturnUrl", "http://localhost:5173/payment/vnpay-return");
        p.put("vnp_IpAddr", "127.0.0.1");
        p.put("vnp_CreateDate", "20261209100000");
        p.put("vnp_ExpireDate", "20261209101000");
        return p;
    }

    @Test
    @DisplayName("hashData: sắp theo tên, encode US-ASCII (dấu cách thành +)")
    void canonicalQueryMatchesVector() {
        assertThat(VnpaySigner.canonicalQuery(sampleParams())).isEqualTo(EXPECTED_HASH_DATA);
    }

    @Test
    @DisplayName("HMAC-SHA512 khớp vector cố định")
    void signMatchesVector() {
        assertThat(VnpaySigner.sign(sampleParams(), SECRET)).isEqualTo(EXPECTED_HASH);
    }

    @Test
    @DisplayName("Bỏ tham số rỗng khi ký")
    void skipsEmptyValues() {
        Map<String, String> p = sampleParams();
        p.put("vnp_BankCode", "");
        assertThat(VnpaySigner.sign(p, SECRET)).isEqualTo(EXPECTED_HASH);
    }

    @Test
    @DisplayName("Kiểm chữ ký: bỏ vnp_SecureHash/vnp_SecureHashType, không phân biệt hoa thường")
    void verifiesIgnoringHashFieldsAndCase() {
        Map<String, String> p = new HashMap<>(sampleParams());
        p.put("vnp_SecureHash", EXPECTED_HASH.toUpperCase());
        p.put("vnp_SecureHashType", "HmacSHA512");
        assertThat(VnpaySigner.verify(p, SECRET)).isTrue();
    }

    @Test
    @DisplayName("Sửa một tham số (số tiền) thì chữ ký sai")
    void rejectsTamperedParams() {
        Map<String, String> p = new HashMap<>(sampleParams());
        p.put("vnp_SecureHash", EXPECTED_HASH);
        p.put("vnp_Amount", "100");
        assertThat(VnpaySigner.verify(p, SECRET)).isFalse();
    }

    @Test
    @DisplayName("Thiếu chữ ký hoặc thiếu secret thì không hợp lệ")
    void rejectsMissingHashOrSecret() {
        assertThat(VnpaySigner.verify(sampleParams(), SECRET)).isFalse();
        Map<String, String> p = new HashMap<>(sampleParams());
        p.put("vnp_SecureHash", EXPECTED_HASH);
        assertThat(VnpaySigner.verify(p, "")).isFalse();
    }

    @Test
    @DisplayName("Query gửi VNPay = hashData + vnp_SecureHash")
    void signedQueryAppendsHash() {
        assertThat(VnpaySigner.signedQuery(sampleParams(), SECRET))
                .isEqualTo(EXPECTED_HASH_DATA + "&vnp_SecureHash=" + EXPECTED_HASH);
    }
}
