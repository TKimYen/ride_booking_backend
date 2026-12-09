package com.ridebooking.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình VNPay (sandbox hoặc thật), đọc từ biến môi trường.
 *
 * <p>KHÔNG ghi giá trị thật của {@code tmnCode}/{@code hashSecret} vào file cấu
 * hình hay code: application.properties chỉ có {@code ${VNPAY_TMN_CODE:}}. Thiếu
 * hai giá trị này thì service vẫn chạy (Stripe không bị ảnh hưởng), chỉ API VNPay
 * trả lỗi rõ ràng.
 */
@ConfigurationProperties(prefix = "vnpay")
public class VnpayProperties {

    /** Mã website (vnp_TmnCode) VNPay cấp. Biến VNPAY_TMN_CODE. */
    private String tmnCode;

    /** Chuỗi bí mật ký HMAC-SHA512. Biến VNPAY_HASH_SECRET. */
    private String hashSecret;

    /** Trang thanh toán của VNPay. Biến VNPAY_PAY_URL. */
    private String payUrl = "https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html";

    /** Nơi VNPay đưa khách về sau khi trả tiền. Biến VNPAY_RETURN_URL. */
    private String returnUrl = "http://localhost:5173/payment/vnpay-return";

    /** Hạn của giao dịch trên cổng, mặc định bằng thời gian giữ ghế. Biến VNPAY_EXPIRE_MINUTES. */
    private int expireMinutes = 10;

    /**
     * CHỈ DÙNG KHI DEV: trang return cũng chốt đơn (cùng hàm idempotent với IPN)
     * khi IPN chưa gọi tới được máy local. Biến VNPAY_CONFIRM_ON_RETURN, mặc định false.
     */
    private boolean confirmOnReturn = false;

    public boolean isConfigured() {
        return tmnCode != null && !tmnCode.isBlank() && hashSecret != null && !hashSecret.isBlank();
    }

    public String getTmnCode() {
        return tmnCode;
    }

    public void setTmnCode(String tmnCode) {
        this.tmnCode = tmnCode;
    }

    public String getHashSecret() {
        return hashSecret;
    }

    public void setHashSecret(String hashSecret) {
        this.hashSecret = hashSecret;
    }

    public String getPayUrl() {
        return payUrl;
    }

    public void setPayUrl(String payUrl) {
        this.payUrl = payUrl;
    }

    public String getReturnUrl() {
        return returnUrl;
    }

    public void setReturnUrl(String returnUrl) {
        this.returnUrl = returnUrl;
    }

    public int getExpireMinutes() {
        return expireMinutes;
    }

    public void setExpireMinutes(int expireMinutes) {
        this.expireMinutes = expireMinutes;
    }

    public boolean isConfirmOnReturn() {
        return confirmOnReturn;
    }

    public void setConfirmOnReturn(boolean confirmOnReturn) {
        this.confirmOnReturn = confirmOnReturn;
    }
}
