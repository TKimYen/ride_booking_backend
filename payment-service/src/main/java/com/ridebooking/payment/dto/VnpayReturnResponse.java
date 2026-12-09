package com.ridebooking.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/**
 * Kết quả xử lý tham số VNPay đưa về trang return (đã kiểm chữ ký và chốt đơn nếu
 * hợp lệ). {@code bookingStatus}/{@code paymentStatus} là trạng thái sau khi chốt.
 */
public record VnpayReturnResponse(
        @Schema(description = "Chữ ký hợp lệ") boolean validSignature,
        @Schema(description = "VNPay báo thanh toán thành công (vnp_ResponseCode và vnp_TransactionStatus = 00)")
        boolean success,
        @Schema(example = "1") Integer bookingId,
        @Schema(example = "XG7K2M9P") String bookingCode,
        @Schema(example = "XG7K2M9P_1765280000000") String txnRef,
        @Schema(example = "00") String responseCode,
        @Schema(example = "00") String transactionStatus,
        @Schema(example = "500000") BigDecimal amount,
        @Schema(description = "Trạng thái đơn hiện tại", example = "PAID") String bookingStatus,
        @Schema(description = "Trạng thái giao dịch hiện tại", example = "SUCCESS") String paymentStatus,
        @Schema(example = "Giao dịch thành công") String message) {
}
