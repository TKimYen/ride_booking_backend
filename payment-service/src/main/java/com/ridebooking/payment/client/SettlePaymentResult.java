package com.ridebooking.payment.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Kết quả chốt giao dịch; khớp {@code InternalSettlePaymentResult} của booking-service. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SettlePaymentResult(
        String outcome,
        Integer bookingId,
        String bookingStatus,
        String paymentStatus) {

    public static final String CONFIRMED = "CONFIRMED";
    public static final String FAILED_RECORDED = "FAILED_RECORDED";
    public static final String ALREADY_PROCESSED = "ALREADY_PROCESSED";
    public static final String INVALID_AMOUNT = "INVALID_AMOUNT";
    public static final String NEEDS_REFUND = "NEEDS_REFUND";
}
