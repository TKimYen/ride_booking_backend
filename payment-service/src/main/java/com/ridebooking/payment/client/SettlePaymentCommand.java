package com.ridebooking.payment.client;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Payload chốt giao dịch theo callback cổng; khớp {@code InternalSettlePaymentRequest}. */
public record SettlePaymentCommand(
        String gateway,
        String transactionNo,
        Boolean success,
        BigDecimal amount,
        String bankCode,
        String responseCode,
        String gatewayTransactionNo,
        LocalDateTime paidAt) {
}
