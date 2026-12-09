package com.ridebooking.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** URL thanh toán VNPay đã ký. Frontend chuyển hướng khách sang {@code paymentUrl}. */
public record VnpayCreateResponse(
        @Schema(description = "Mã đơn đặt vé", example = "1")
        Integer bookingId,
        @Schema(description = "Mã tham chiếu gửi VNPay (vnp_TxnRef)", example = "XG7K2M9P_1765280000000")
        String txnRef,
        @Schema(description = "URL trang thanh toán VNPay",
                example = "https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html?vnp_Amount=...")
        String paymentUrl,
        @Schema(description = "Số tiền (VND)", example = "500000")
        BigDecimal amount,
        @Schema(description = "Đơn vị tiền tệ", example = "VND")
        String currency,
        @Schema(description = "Hạn thanh toán trên cổng (giờ Việt Nam)")
        LocalDateTime expiresAt) {
}
