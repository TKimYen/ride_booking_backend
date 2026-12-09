package com.ridebooking.payment.service;

import com.ridebooking.payment.client.BookingPaymentView;
import com.ridebooking.payment.exception.ConflictException;
import com.ridebooking.payment.security.AuthenticatedUser;
import java.util.Objects;
import org.springframework.security.access.AccessDeniedException;

/** Điều kiện chung trước khi mở bất kỳ cổng thanh toán nào (Stripe, VNPay). */
final class PaymentGuards {

    private PaymentGuards() {
    }

    /**
     * Quyền: chủ đơn, Admin, hoặc token khách đúng (booking-service xác nhận qua
     * {@code guestAccess}). Đơn phải đang PENDING và còn hạn giữ ghế.
     */
    static void requirePayable(BookingPaymentView booking, AuthenticatedUser user, Integer bookingId) {
        boolean allowed = booking.hasGuestAccess()
                || (user != null && (user.isAdmin() || Objects.equals(booking.userId(), user.id())));
        if (!allowed) {
            throw new AccessDeniedException("Bạn không có quyền thanh toán đơn này");
        }
        if (!booking.payable()) {
            if ("PAID".equalsIgnoreCase(booking.status())) {
                throw new ConflictException("Đơn #" + bookingId + " đã được thanh toán");
            }
            throw new ConflictException(
                    "Đơn #" + bookingId + " không còn ở trạng thái chờ thanh toán hoặc đã hết hạn giữ ghế");
        }
    }
}
