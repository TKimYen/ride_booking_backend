package com.ridebooking.booking.repository;

import com.ridebooking.booking.entity.Payment;
import com.ridebooking.booking.enums.PaymentGateway;
import com.ridebooking.booking.enums.PaymentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Integer> {

	/** Lịch sử giao dịch của một đơn, mới nhất trước. */
	List<Payment> findByBookingIdOrderByCreatedAtDesc(Integer bookingId);

	/** Giao dịch thành công gần nhất, dùng để trả kết quả thanh toán idempotent. */
	Optional<Payment> findFirstByBookingIdAndStatusOrderByCreatedAtDesc(Integer bookingId, PaymentStatus status);

	/** Giao dịch thành công của NHIỀU đơn trong một truy vấn, tránh N+1 ở trang danh sách. */
	List<Payment> findByBookingIdInAndStatusOrderByCreatedAtDesc(Collection<Integer> bookingIds,
			PaymentStatus status);

	/** Chống ghi trùng theo UNIQUE (payment_gateway, transaction_no). */
	Optional<Payment> findByPaymentGatewayAndTransactionNo(PaymentGateway paymentGateway, String transactionNo);

	/**
	 * Như trên nhưng KHOÁ DÒNG (SELECT ... FOR UPDATE). Dùng khi cổng gọi callback
	 * (IPN VNPay): hai lần gọi trùng đến cùng lúc thì lần sau phải chờ lần trước
	 * commit rồi mới đọc trạng thái, nên không xác nhận một giao dịch hai lần.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT p FROM Payment p WHERE p.paymentGateway = :gateway AND p.transactionNo = :transactionNo")
	Optional<Payment> findForUpdate(@Param("gateway") PaymentGateway gateway,
			@Param("transactionNo") String transactionNo);
}
