package com.ridebooking.booking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * payment-service xin tạo một giao dịch PENDING trước khi chuyển khách sang cổng
 * (VNPay). Số tiền KHÔNG có ở đây: booking-service tự lấy {@code totalPrice} của đơn.
 *
 * <p>{@code transactionNo} là mã tham chiếu do payment-service sinh (VNPay:
 * {@code vnp_TxnRef}), chỉ gồm chữ, số và gạch dưới.
 */
public record InternalPendingPaymentRequest(
        @NotBlank(message = "gateway không được để trống") String gateway,
        @NotBlank(message = "transactionNo không được để trống")
        @Size(max = 100, message = "transactionNo tối đa 100 ký tự")
        @Pattern(regexp = "[A-Za-z0-9_]+", message = "transactionNo chỉ gồm chữ, số và dấu gạch dưới")
        String transactionNo) {
}
