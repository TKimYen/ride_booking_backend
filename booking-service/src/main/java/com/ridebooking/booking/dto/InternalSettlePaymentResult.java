package com.ridebooking.booking.dto;

/**
 * Kết quả chốt một giao dịch theo callback của cổng.
 *
 * <p>payment-service dịch {@link Outcome} sang mã trả lời cho cổng (VNPay
 * {@code RspCode}); booking-service không biết gì về định dạng của từng cổng.
 */
public record InternalSettlePaymentResult(
        Outcome outcome,
        Integer bookingId,
        String bookingStatus,
        String paymentStatus) {

    public enum Outcome {
        /** Thu tiền thành công, đơn đã PAID. */
        CONFIRMED,
        /** Cổng báo thất bại, giao dịch đã ghi FAILED; đơn vẫn PENDING để khách thử lại. */
        FAILED_RECORDED,
        /** Giao dịch đã xử lý ở lần gọi trước, không làm gì thêm. */
        ALREADY_PROCESSED,
        /** Số tiền cổng báo khác số tiền của giao dịch, không thay đổi gì. */
        INVALID_AMOUNT,
        /**
         * Cổng đã thu tiền nhưng đơn không chốt được (hết hạn giữ ghế, ghế đã trả,
         * đơn đã huỷ/đã trả bằng cổng khác). Giao dịch ghi FAILED với mã
         * {@code NEED_REFUND}, cần hoàn tiền.
         */
        NEEDS_REFUND
    }
}
