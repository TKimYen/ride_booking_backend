package com.ridebooking.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Yêu cầu tạo thanh toán VNPay. Chỉ nhận bookingId: số tiền do server lấy từ đơn. */
public record VnpayCreateRequest(
        @Schema(description = "Mã đơn đặt vé cần thanh toán", example = "1")
        @NotNull(message = "bookingId không được để trống")
        Integer bookingId) {
}
