package com.ridebooking.booking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Kết quả cổng báo về cho một giao dịch PENDING (VNPay IPN), payment-service đã
 * kiểm chữ ký trước khi gửi.
 *
 * @param transactionNo        mã tham chiếu lúc tạo PENDING (VNPay: {@code vnp_TxnRef})
 * @param success              cổng báo thu tiền thành công
 * @param amount               số tiền cổng báo đã thu, đơn vị VND (đã chia 100 với VNPay)
 * @param gatewayTransactionNo mã giao dịch phía cổng ({@code vnp_TransactionNo})
 * @param paidAt               thời điểm trả tiền ({@code vnp_PayDate}), có thể null
 */
public record InternalSettlePaymentRequest(
        @NotBlank(message = "gateway không được để trống") String gateway,
        @NotBlank(message = "transactionNo không được để trống") String transactionNo,
        @NotNull(message = "success không được để trống") Boolean success,
        @NotNull(message = "amount không được để trống") BigDecimal amount,
        String bankCode,
        String responseCode,
        String gatewayTransactionNo,
        LocalDateTime paidAt) {
}
