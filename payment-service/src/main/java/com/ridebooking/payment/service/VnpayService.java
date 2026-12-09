package com.ridebooking.payment.service;

import com.ridebooking.payment.client.BookingClient;
import com.ridebooking.payment.client.BookingPaymentView;
import com.ridebooking.payment.client.GatewayPaymentView;
import com.ridebooking.payment.client.PendingPaymentCommand;
import com.ridebooking.payment.client.SettlePaymentCommand;
import com.ridebooking.payment.client.SettlePaymentResult;
import com.ridebooking.payment.config.VnpayProperties;
import com.ridebooking.payment.dto.VnpayCreateResponse;
import com.ridebooking.payment.dto.VnpayIpnResponse;
import com.ridebooking.payment.dto.VnpayReturnResponse;
import com.ridebooking.payment.exception.BadRequestException;
import com.ridebooking.payment.exception.PaymentGatewayException;
import com.ridebooking.payment.exception.ResourceNotFoundException;
import com.ridebooking.payment.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Thanh toán qua VNPay (API 2.1.0, sandbox: https://sandbox.vnpaytest.vn/apis/docs/gioi-thieu/).
 *
 * <p>Luồng: {@link #createPayment} tạo giao dịch PENDING ở booking-service rồi trả
 * URL đã ký; khách trả tiền trên VNPay rồi được đưa về trang return
 * ({@link #verifyReturn}), nơi chốt đơn (sandbox không sửa được IPN URL). IPN
 * ({@link #handleIpn}) vẫn giữ cho môi trường thật; cả hai gọi cùng hàm chốt
 * idempotent nên đơn chỉ được cập nhật một lần dù bên nào tới trước.
 *
 * <p>Giống Stripe, payment-service không có database: giao dịch nằm ở bảng
 * {@code payments} của booking-service, chốt đơn dùng chung hàm với Stripe ở đó.
 */
@Service
public class VnpayService {

    private static final Logger log = LoggerFactory.getLogger(VnpayService.class);

    static final String GATEWAY = "VNPAY";
    static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final DateTimeFormatter VNP_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final String VERSION = "2.1.0";
    private static final String SUCCESS = "00";

    private final BookingClient bookingClient;
    private final VnpayProperties properties;
    private final Clock clock;

    @Autowired
    public VnpayService(BookingClient bookingClient, VnpayProperties properties) {
        this(bookingClient, properties, Clock.system(VN_ZONE));
    }

    VnpayService(BookingClient bookingClient, VnpayProperties properties, Clock clock) {
        this.bookingClient = bookingClient;
        this.properties = properties;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnIfNotConfigured() {
        if (!properties.isConfigured()) {
            log.warn("Chưa cấu hình VNPAY_TMN_CODE / VNPAY_HASH_SECRET: API VNPay sẽ trả 502, Stripe vẫn chạy bình thường");
        }
    }

    // ------------------------------------------------------------------ tạo thanh toán

    /**
     * Tạo URL thanh toán VNPay cho một đơn. Số tiền lấy từ booking-service, KHÔNG từ client.
     *
     * @param clientIp IP thật của khách (CF-Connecting-IP / X-Forwarded-For), gửi VNPay ở {@code vnp_IpAddr}
     */
    public VnpayCreateResponse createPayment(Integer bookingId, AuthenticatedUser user, String guestToken,
                                             String clientIp) {
        requireConfigured();
        BookingPaymentView booking = bookingClient.getForPayment(bookingId, guestToken);
        PaymentGuards.requirePayable(booking, user, bookingId);
        if (booking.totalPrice() == null || booking.totalPrice().signum() <= 0) {
            throw new BadRequestException("Số tiền thanh toán phải lớn hơn 0");
        }

        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(VN_ZONE);
        String txnRef = buildTxnRef(booking, now);
        GatewayPaymentView pending = bookingClient.createPendingPayment(
                bookingId, new PendingPaymentCommand(GATEWAY, txnRef));
        BigDecimal amount = pending.amount() != null ? pending.amount() : booking.totalPrice();
        ZonedDateTime expireAt = now.plus(expireAfter(booking));

        Map<String, String> params = new LinkedHashMap<>();
        params.put("vnp_Version", VERSION);
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", properties.getTmnCode().trim());
        params.put("vnp_Amount", String.valueOf(toVnpAmount(amount)));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_OrderInfo", "Thanh toan ve XeGo " + orderCode(booking));
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", properties.getReturnUrl());
        params.put("vnp_IpAddr", clientIp == null || clientIp.isBlank() ? "127.0.0.1" : clientIp);
        params.put("vnp_CreateDate", now.format(VNP_DATE));
        params.put("vnp_ExpireDate", expireAt.format(VNP_DATE));

        String paymentUrl = properties.getPayUrl() + "?" + VnpaySigner.signedQuery(params, properties.getHashSecret());
        log.info("Tạo thanh toán VNPay cho đơn #{} txnRef={} số tiền={}", bookingId, txnRef, amount);
        return new VnpayCreateResponse(bookingId, txnRef, paymentUrl, amount, "VND",
                expireAt.toLocalDateTime());
    }

    /** VND × 100, số nguyên (VNPay bỏ phần thập phân bằng cách nhân 100). */
    static long toVnpAmount(BigDecimal amountVnd) {
        return amountVnd.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** Hạn giao dịch: VNPAY_EXPIRE_MINUTES nhưng không vượt hạn giữ ghế còn lại (tối thiểu 1 phút). */
    private Duration expireAfter(BookingPaymentView booking) {
        Duration configured = Duration.ofMinutes(Math.max(1, properties.getExpireMinutes()));
        if (booking.expiresAt() == null) {
            return configured;
        }
        // expiresAt là giờ địa phương của booking-service (APP_TIME_ZONE = Asia/Ho_Chi_Minh).
        Duration left = Duration.between(LocalDateTime.now(clock.withZone(VN_ZONE)), booking.expiresAt());
        if (left.compareTo(Duration.ofMinutes(1)) < 0) {
            return Duration.ofMinutes(1);
        }
        return left.compareTo(configured) < 0 ? left : configured;
    }

    /** {@code <mã vé>_<epoch ms>}: chỉ chữ, số, gạch dưới; tối đa 100 ký tự. */
    private String buildTxnRef(BookingPaymentView booking, ZonedDateTime now) {
        String ref = orderCode(booking) + "_" + now.toInstant().toEpochMilli();
        return ref.length() > 100 ? ref.substring(ref.length() - 100) : ref;
    }

    private String orderCode(BookingPaymentView booking) {
        String code = booking.bookingCode() == null ? "" : booking.bookingCode().replaceAll("[^A-Za-z0-9]", "");
        return code.isEmpty() ? "B" + booking.id() : code;
    }

    // ------------------------------------------------------------------ IPN

    /**
     * IPN: VNPay gọi server-to-server. Luôn trả JSON {@code RspCode/Message} (HTTP 200)
     * đúng định dạng VNPay; không ném lỗi ra ngoài.
     */
    public VnpayIpnResponse handleIpn(Map<String, String> params) {
        try {
            if (!properties.isConfigured()) {
                log.error("Nhận IPN VNPay nhưng chưa cấu hình VNPAY_HASH_SECRET");
                return VnpayIpnResponse.UNKNOWN_ERROR;
            }
            if (!VnpaySigner.verify(params, properties.getHashSecret())) {
                log.warn("IPN VNPay sai chữ ký, txnRef={}", params.get("vnp_TxnRef"));
                return VnpayIpnResponse.INVALID_CHECKSUM;
            }
            SettlePaymentResult result = settle(params);
            return switch (result.outcome()) {
                case SettlePaymentResult.ALREADY_PROCESSED -> VnpayIpnResponse.ALREADY_CONFIRMED;
                case SettlePaymentResult.INVALID_AMOUNT -> VnpayIpnResponse.INVALID_AMOUNT;
                case SettlePaymentResult.CONFIRMED, SettlePaymentResult.FAILED_RECORDED,
                     SettlePaymentResult.NEEDS_REFUND -> VnpayIpnResponse.CONFIRM_SUCCESS;
                default -> {
                    log.error("booking-service trả outcome lạ cho IPN VNPay: {}", result.outcome());
                    yield VnpayIpnResponse.UNKNOWN_ERROR;
                }
            };
        } catch (ResourceNotFoundException ex) {
            log.warn("IPN VNPay cho giao dịch không tồn tại: {}", params.get("vnp_TxnRef"));
            return VnpayIpnResponse.ORDER_NOT_FOUND;
        } catch (InvalidAmountException ex) {
            return VnpayIpnResponse.INVALID_AMOUNT;
        } catch (Exception ex) {
            if (alreadySettled(params.get("vnp_TxnRef"))) {
                // booking-service đã commit nhưng trả lời chậm (gửi email vé đồng bộ sau commit
                // có thể vượt timeout của client): giao dịch đã được ghi nhận.
                log.warn("IPN VNPay txnRef={} lỗi khi chờ booking-service ({}) nhưng giao dịch đã được chốt",
                        params.get("vnp_TxnRef"), ex.getMessage());
                return VnpayIpnResponse.CONFIRM_SUCCESS;
            }
            log.error("Lỗi xử lý IPN VNPay txnRef={}", params.get("vnp_TxnRef"), ex);
            return VnpayIpnResponse.UNKNOWN_ERROR;
        }
    }

    /** Giao dịch đã rời PENDING ở booking-service chưa. Lỗi khi tra thì coi như chưa. */
    private boolean alreadySettled(String txnRef) {
        if (txnRef == null || txnRef.isBlank()) {
            return false;
        }
        try {
            GatewayPaymentView payment = bookingClient.findPayment(GATEWAY, txnRef.trim());
            return payment.status() != null && !"PENDING".equalsIgnoreCase(payment.status());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Chốt giao dịch ở booking-service (idempotent, khoá dòng, so số tiền). Dùng chung
     * cho IPN và trang return. Chữ ký phải được kiểm trước.
     */
    private SettlePaymentResult settle(Map<String, String> params) {
        String txnRef = params.get("vnp_TxnRef");
        if (txnRef == null || txnRef.isBlank()) {
            throw new ResourceNotFoundException("Thiếu vnp_TxnRef");
        }
        BigDecimal amount = parseVnpAmount(params.get("vnp_Amount"));
        boolean success = SUCCESS.equals(params.get("vnp_ResponseCode"))
                && SUCCESS.equals(params.get("vnp_TransactionStatus"));

        SettlePaymentResult result = bookingClient.settlePayment(new SettlePaymentCommand(
                GATEWAY,
                txnRef.trim(),
                success,
                amount,
                params.get("vnp_BankCode"),
                params.get("vnp_ResponseCode"),
                params.get("vnp_TransactionNo"),
                parsePayDate(params.get("vnp_PayDate"))));

        switch (result.outcome()) {
            case SettlePaymentResult.CONFIRMED ->
                    log.info("VNPay: đã xác nhận thanh toán đơn #{} (txnRef={})", result.bookingId(), txnRef);
            case SettlePaymentResult.FAILED_RECORDED ->
                    log.info("VNPay: giao dịch {} thất bại (mã {}), đơn #{} vẫn chờ thanh toán",
                            txnRef, params.get("vnp_ResponseCode"), result.bookingId());
            case SettlePaymentResult.NEEDS_REFUND ->
                    // TODO(vnpay-refund): gọi vnp_Command=refund (xem refund() bên dưới) thay vì để admin hoàn tay.
                    log.error("VNPay: đã thu tiền giao dịch {} (vnp_TransactionNo={}) nhưng đơn #{} không chốt được"
                                    + " (hết hạn giữ ghế / đã huỷ / đã trả bằng cổng khác). CẦN HOÀN TIỀN THỦ CÔNG.",
                            txnRef, params.get("vnp_TransactionNo"), result.bookingId());
            case SettlePaymentResult.INVALID_AMOUNT ->
                    log.warn("VNPay: số tiền {} không khớp giao dịch {}", amount, txnRef);
            default -> log.info("VNPay: giao dịch {} -> {}", txnRef, result.outcome());
        }
        return result;
    }

    private static BigDecimal parseVnpAmount(String raw) {
        try {
            return new BigDecimal(raw.trim()).movePointLeft(2);
        } catch (RuntimeException ex) {
            throw new InvalidAmountException();
        }
    }

    private static LocalDateTime parsePayDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim(), VNP_DATE);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /** vnp_Amount không đọc được: trả mã 04 như số tiền sai. */
    private static final class InvalidAmountException extends RuntimeException {
        InvalidAmountException() {
            super(null, null, false, false);
        }
    }

    // ------------------------------------------------------------------ return

    /**
     * Trang return: kiểm chữ ký rồi chốt giao dịch bằng CÙNG hàm idempotent với IPN
     * (booking-service khoá dòng, so số tiền, chỉ chốt khi còn PENDING), sau đó trả
     * trạng thái hiện tại để frontend hiển thị.
     *
     * <p>Sandbox không cho sửa IPN URL nên return là nơi chốt đơn chính; khi có IPN
     * thật, bên nào tới sau sẽ nhận {@code ALREADY_PROCESSED} và không đổi gì thêm.
     * Khách tải lại trang return cũng an toàn vì cùng lý do.
     */
    public VnpayReturnResponse verifyReturn(Map<String, String> params) {
        requireConfigured();
        String txnRef = params.get("vnp_TxnRef");
        String responseCode = params.get("vnp_ResponseCode");
        String transactionStatus = params.get("vnp_TransactionStatus");
        if (!VnpaySigner.verify(params, properties.getHashSecret())) {
            log.warn("Return VNPay sai chữ ký, txnRef={}", txnRef);
            return new VnpayReturnResponse(false, false, null, null, txnRef, responseCode, transactionStatus,
                    null, null, null, "Chữ ký VNPay không hợp lệ, không thể xác nhận kết quả");
        }
        if (txnRef == null || txnRef.isBlank()) {
            throw new ResourceNotFoundException("Thiếu vnp_TxnRef");
        }

        boolean success = SUCCESS.equals(responseCode) && SUCCESS.equals(transactionStatus);
        String message = describe(responseCode);
        try {
            SettlePaymentResult result = settle(params);
            if (SettlePaymentResult.INVALID_AMOUNT.equals(result.outcome())) {
                success = false;
                message = "Số tiền VNPay trả về không khớp với giao dịch, đơn chưa được xác nhận";
            } else if (SettlePaymentResult.NEEDS_REFUND.equals(result.outcome())) {
                message = "VNPay đã trừ tiền nhưng đơn đã hết hạn giữ ghế / đã huỷ. Vui lòng liên hệ để được hoàn tiền";
            }
        } catch (InvalidAmountException ex) {
            success = false;
            message = "Số tiền VNPay trả về không hợp lệ, đơn chưa được xác nhận";
        } catch (ResourceNotFoundException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // booking-service lỗi / chậm: không chặn trang return, trạng thái thật đọc lại bên dưới.
            log.error("Return VNPay: không chốt được giao dịch {}", txnRef, ex);
        }

        GatewayPaymentView payment = bookingClient.findPayment(GATEWAY, txnRef.trim());
        return new VnpayReturnResponse(true, success, payment.bookingId(), payment.bookingCode(), txnRef,
                responseCode, transactionStatus, payment.amount(), payment.bookingStatus(), payment.status(),
                message);
    }

    /** Thông điệp tiếng Việt cho vnp_ResponseCode (bảng mã trong tài liệu VNPay). */
    static String describe(String responseCode) {
        if (responseCode == null) {
            return "Không rõ kết quả giao dịch";
        }
        return switch (responseCode) {
            case "00" -> "Giao dịch thành công";
            case "07" -> "Trừ tiền thành công nhưng giao dịch bị nghi ngờ";
            case "09" -> "Thẻ/tài khoản chưa đăng ký Internet Banking";
            case "10" -> "Xác thực thông tin thẻ/tài khoản sai quá 3 lần";
            case "11" -> "Hết hạn chờ thanh toán";
            case "12" -> "Thẻ/tài khoản bị khoá";
            case "13" -> "Nhập sai mật khẩu xác thực (OTP)";
            case "24" -> "Bạn đã huỷ giao dịch";
            case "51" -> "Tài khoản không đủ số dư";
            case "65" -> "Tài khoản vượt hạn mức giao dịch trong ngày";
            case "75" -> "Ngân hàng thanh toán đang bảo trì";
            case "79" -> "Nhập sai mật khẩu thanh toán quá số lần quy định";
            default -> "Giao dịch không thành công (mã " + responseCode + ")";
        };
    }

    // ------------------------------------------------------------------ hoàn tiền

    /**
     * Hoàn tiền qua VNPay ({@code vnp_Command=refund}).
     *
     * <p>TODO(vnpay-refund): chưa làm trong lần này. Cần gọi API
     * {@code https://sandbox.vnpayment.vn/merchant_webapi/api/transaction} (POST JSON,
     * chữ ký HMAC-SHA512 trên chuỗi nối bằng dấu |) theo tài liệu "Hoàn tiền", rồi ghi
     * REFUNDED ở booking-service. Hiện tại đơn VNPay cần hoàn tiền được log ERROR và
     * admin hoàn tay trên cổng merchant sandbox.
     */
    public void refund(Integer paymentId, BigDecimal amount, String reason) {
        throw new UnsupportedOperationException("Hoàn tiền VNPay chưa được hỗ trợ, hãy hoàn tay trên cổng merchant");
    }

    private void requireConfigured() {
        if (!properties.isConfigured()) {
            throw new PaymentGatewayException(
                    "Chưa cấu hình VNPAY_TMN_CODE / VNPAY_HASH_SECRET cho payment-service, chưa thể thanh toán qua VNPay");
        }
    }
}
