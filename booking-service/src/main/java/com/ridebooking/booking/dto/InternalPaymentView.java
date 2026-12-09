package com.ridebooking.booking.dto;

import com.ridebooking.booking.entity.Payment;
import java.math.BigDecimal;

/** Một giao dịch và trạng thái đơn của nó, trả cho payment-service qua API nội bộ. */
public record InternalPaymentView(
        Integer paymentId,
        Integer bookingId,
        String bookingCode,
        String gateway,
        String transactionNo,
        BigDecimal amount,
        String status,
        String bookingStatus) {

    public static InternalPaymentView from(Payment payment) {
        return new InternalPaymentView(
                payment.getId(),
                payment.getBooking().getId(),
                payment.getBooking().getBookingCode(),
                payment.getPaymentGateway().name(),
                payment.getTransactionNo(),
                payment.getAmount(),
                payment.getStatus().name(),
                payment.getBooking().getStatus().name());
    }
}
