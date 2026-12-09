package com.ridebooking.payment.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;

/** Bản sao tối thiểu của {@code InternalPaymentView} bên booking-service. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GatewayPaymentView(
        Integer paymentId,
        Integer bookingId,
        String bookingCode,
        String gateway,
        String transactionNo,
        BigDecimal amount,
        String status,
        String bookingStatus) {
}
