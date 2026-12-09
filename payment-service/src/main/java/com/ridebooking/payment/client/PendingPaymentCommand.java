package com.ridebooking.payment.client;

/** Payload tạo giao dịch PENDING; khớp {@code InternalPendingPaymentRequest} của booking-service. */
public record PendingPaymentCommand(String gateway, String transactionNo) {
}
