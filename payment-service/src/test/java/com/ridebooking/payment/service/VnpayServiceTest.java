package com.ridebooking.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.ridebooking.payment.enums.Role;
import com.ridebooking.payment.exception.ConflictException;
import com.ridebooking.payment.exception.PaymentGatewayException;
import com.ridebooking.payment.exception.ResourceNotFoundException;
import com.ridebooking.payment.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

/** Nghiệp vụ VNPay: tạo URL đã ký, IPN đủ các mã 00/01/02/04/97/99, return. booking-service được mock. */
class VnpayServiceTest {

    private static final String SECRET = "TESTSECRETKEY0123456789ABCDEFGHIJ";
    private static final String TXN = "XG7K2M9P_1765249200000";
    // 2026-12-09 10:00:00 giờ Việt Nam
    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");

    private BookingClient bookingClient;
    private VnpayProperties properties;
    private VnpayService service;

    @BeforeEach
    void setUp() {
        bookingClient = mock(BookingClient.class);
        properties = new VnpayProperties();
        properties.setTmnCode("TESTTMN1");
        properties.setHashSecret(SECRET);
        properties.setPayUrl("https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html");
        properties.setReturnUrl("https://frontend.test/payment/vnpay-return");
        properties.setExpireMinutes(10);
        service = new VnpayService(bookingClient, properties, Clock.fixed(NOW, VnpayService.VN_ZONE));
    }

    // ------------------------------------------------------------------ create

    @Test
    @DisplayName("Tạo URL: số tiền lấy từ booking-service × 100, tham số đủ và chữ ký đúng")
    void createBuildsSignedUrlFromServerAmount() {
        when(bookingClient.getForPayment(7, null)).thenReturn(booking(7, 42, "PENDING", true,
                LocalDateTime.of(2026, 12, 9, 10, 8)));
        when(bookingClient.createPendingPayment(eq(7), any())).thenAnswer(inv -> {
            PendingPaymentCommand cmd = inv.getArgument(1);
            return new GatewayPaymentView(1, 7, "XG7K2M9P", "VNPAY", cmd.transactionNo(),
                    new BigDecimal("350000.00"), "PENDING", "PENDING");
        });

        VnpayCreateResponse response = service.createPayment(7, user(42), null, "203.0.113.5");

        ArgumentCaptor<PendingPaymentCommand> cmd = ArgumentCaptor.forClass(PendingPaymentCommand.class);
        verify(bookingClient).createPendingPayment(eq(7), cmd.capture());
        assertThat(cmd.getValue().gateway()).isEqualTo("VNPAY");
        assertThat(cmd.getValue().transactionNo()).matches("XG7K2M9P_\\d+").hasSizeLessThanOrEqualTo(100);

        assertThat(response.paymentUrl()).startsWith("https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html?");
        Map<String, String> q = parseQuery(response.paymentUrl());
        assertThat(q).containsEntry("vnp_Version", "2.1.0")
                .containsEntry("vnp_Command", "pay")
                .containsEntry("vnp_TmnCode", "TESTTMN1")
                .containsEntry("vnp_Amount", "35000000")
                .containsEntry("vnp_CurrCode", "VND")
                .containsEntry("vnp_TxnRef", cmd.getValue().transactionNo())
                .containsEntry("vnp_OrderInfo", "Thanh toan ve XeGo XG7K2M9P")
                .containsEntry("vnp_OrderType", "other")
                .containsEntry("vnp_Locale", "vn")
                .containsEntry("vnp_ReturnUrl", "https://frontend.test/payment/vnpay-return")
                .containsEntry("vnp_IpAddr", "203.0.113.5")
                .containsEntry("vnp_CreateDate", "20261209100000")
                // còn 8 phút giữ ghế < 10 phút cấu hình -> hạn theo ghế
                .containsEntry("vnp_ExpireDate", "20261209100800");
        assertThat(VnpaySigner.verify(q, SECRET)).isTrue();
        assertThat(response.amount()).isEqualByComparingTo("350000");
    }

    @Test
    @DisplayName("Tạo URL: không cho thanh toán đơn của người khác, không tạo giao dịch")
    void createRejectsOtherUsersBooking() {
        when(bookingClient.getForPayment(7, null)).thenReturn(booking(7, 999, "PENDING", true, null));

        assertThatThrownBy(() -> service.createPayment(7, user(42), null, "1.2.3.4"))
                .isInstanceOf(AccessDeniedException.class);
        verify(bookingClient, never()).createPendingPayment(anyInt(), any());
    }

    @Test
    @DisplayName("Tạo URL: đơn hết hạn / đã trả -> 409")
    void createRejectsNotPayable() {
        when(bookingClient.getForPayment(7, null)).thenReturn(booking(7, 42, "EXPIRED", false, null));

        assertThatThrownBy(() -> service.createPayment(7, user(42), null, "1.2.3.4"))
                .isInstanceOf(ConflictException.class);
        verify(bookingClient, never()).createPendingPayment(anyInt(), any());
    }

    @Test
    @DisplayName("Thiếu VNPAY_TMN_CODE/VNPAY_HASH_SECRET -> lỗi rõ ràng (502), không gọi booking-service")
    void createFailsClearlyWhenNotConfigured() {
        properties.setHashSecret("");

        assertThatThrownBy(() -> service.createPayment(7, user(42), null, "1.2.3.4"))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("VNPAY_TMN_CODE");
        verify(bookingClient, never()).getForPayment(anyInt(), any());
    }

    // ------------------------------------------------------------------ IPN

    @Test
    @DisplayName("IPN 00: thanh toán thành công -> chốt đơn với số tiền đã chia 100")
    void ipnSuccessConfirms() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.CONFIRMED));

        VnpayIpnResponse response = service.handleIpn(signedIpn("00", "00", "35000000"));

        assertThat(response).isEqualTo(VnpayIpnResponse.CONFIRM_SUCCESS);
        assertThat(response.toBody()).containsEntry("RspCode", "00").containsEntry("Message", "Confirm Success");
        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().gateway()).isEqualTo("VNPAY");
        assertThat(cmd.getValue().transactionNo()).isEqualTo(TXN);
        assertThat(cmd.getValue().success()).isTrue();
        assertThat(cmd.getValue().amount()).isEqualByComparingTo("350000");
        assertThat(cmd.getValue().gatewayTransactionNo()).isEqualTo("14000001");
        assertThat(cmd.getValue().bankCode()).isEqualTo("NCB");
        assertThat(cmd.getValue().paidAt()).isEqualTo(LocalDateTime.of(2026, 12, 9, 10, 3, 15));
    }

    @Test
    @DisplayName("IPN 00: giao dịch thất bại vẫn trả 00 sau khi đã ghi FAILED")
    void ipnFailedTransactionIsRecorded() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.FAILED_RECORDED));

        VnpayIpnResponse response = service.handleIpn(signedIpn("24", "02", "35000000"));

        assertThat(response).isEqualTo(VnpayIpnResponse.CONFIRM_SUCCESS);
        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isFalse();
    }

    @Test
    @DisplayName("IPN: ResponseCode 00 nhưng TransactionStatus khác 00 -> KHÔNG coi là thành công")
    void ipnRequiresBothCodes() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.FAILED_RECORDED));

        service.handleIpn(signedIpn("00", "01", "35000000"));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isFalse();
    }

    @Test
    @DisplayName("IPN 97: sai chữ ký -> không gọi booking-service")
    void ipnInvalidChecksum() {
        Map<String, String> params = signedIpn("00", "00", "35000000");
        params.put("vnp_Amount", "100"); // sửa sau khi ký

        assertThat(service.handleIpn(params)).isEqualTo(VnpayIpnResponse.INVALID_CHECKSUM);
        verify(bookingClient, never()).settlePayment(any());
    }

    @Test
    @DisplayName("IPN 01: không có giao dịch với vnp_TxnRef")
    void ipnOrderNotFound() {
        when(bookingClient.settlePayment(any())).thenThrow(new ResourceNotFoundException("không có"));

        assertThat(service.handleIpn(signedIpn("00", "00", "35000000"))).isEqualTo(VnpayIpnResponse.ORDER_NOT_FOUND);
    }

    @Test
    @DisplayName("IPN 04: số tiền khác số tiền đơn -> từ chối")
    void ipnInvalidAmount() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.INVALID_AMOUNT));

        assertThat(service.handleIpn(signedIpn("00", "00", "100"))).isEqualTo(VnpayIpnResponse.INVALID_AMOUNT);
    }

    @Test
    @DisplayName("IPN 04: vnp_Amount không phải số")
    void ipnUnparsableAmount() {
        assertThat(service.handleIpn(signedIpn("00", "00", "abc"))).isEqualTo(VnpayIpnResponse.INVALID_AMOUNT);
        verify(bookingClient, never()).settlePayment(any());
    }

    @Test
    @DisplayName("IPN 02: giao dịch đã xử lý trước đó")
    void ipnAlreadyConfirmed() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.ALREADY_PROCESSED));

        assertThat(service.handleIpn(signedIpn("00", "00", "35000000"))).isEqualTo(VnpayIpnResponse.ALREADY_CONFIRMED);
    }

    @Test
    @DisplayName("IPN gọi 2 lần: lần 1 xác nhận (00), lần 2 trả 02 — booking-service quyết định idempotent")
    void ipnTwiceConfirmsOnce() {
        when(bookingClient.settlePayment(any()))
                .thenReturn(result(SettlePaymentResult.CONFIRMED))
                .thenReturn(result(SettlePaymentResult.ALREADY_PROCESSED));
        Map<String, String> params = signedIpn("00", "00", "35000000");

        assertThat(service.handleIpn(params)).isEqualTo(VnpayIpnResponse.CONFIRM_SUCCESS);
        assertThat(service.handleIpn(params)).isEqualTo(VnpayIpnResponse.ALREADY_CONFIRMED);
        verify(bookingClient, times(2)).settlePayment(any());
    }

    @Test
    @DisplayName("IPN 99: booking-service lỗi bất ngờ")
    void ipnUnknownError() {
        when(bookingClient.settlePayment(any())).thenThrow(new PaymentGatewayException("booking-service trả lỗi 500"));

        assertThat(service.handleIpn(signedIpn("00", "00", "35000000"))).isEqualTo(VnpayIpnResponse.UNKNOWN_ERROR);
    }

    @Test
    @DisplayName("IPN: booking-service trả lời chậm (timeout) nhưng đã chốt xong -> 00, không bắt VNPay gọi lại")
    void ipnTimeoutAfterCommitIsAcknowledged() {
        when(bookingClient.settlePayment(any())).thenThrow(new PaymentGatewayException("Read timed out"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("SUCCESS", "PAID"));

        assertThat(service.handleIpn(signedIpn("00", "00", "35000000"))).isEqualTo(VnpayIpnResponse.CONFIRM_SUCCESS);
    }

    @Test
    @DisplayName("IPN: đã thu tiền nhưng đơn không chốt được -> vẫn 00 (đã ghi nhận, cần hoàn tiền)")
    void ipnNeedsRefundStillAcknowledged() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.NEEDS_REFUND));

        assertThat(service.handleIpn(signedIpn("00", "00", "35000000"))).isEqualTo(VnpayIpnResponse.CONFIRM_SUCCESS);
    }

    // ------------------------------------------------------------------ return

    @Test
    @DisplayName("Return thành công: chữ ký đúng + mã 00 -> chốt đơn PAID với đúng số tiền")
    void returnSettlesSuccessfulPayment() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.CONFIRMED));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("SUCCESS", "PAID"));

        VnpayReturnResponse response = service.verifyReturn(signedIpn("00", "00", "35000000"));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isTrue();
        assertThat(cmd.getValue().amount()).isEqualByComparingTo("350000");
        assertThat(cmd.getValue().transactionNo()).isEqualTo(TXN);
        assertThat(response.validSignature()).isTrue();
        assertThat(response.success()).isTrue();
        assertThat(response.bookingId()).isEqualTo(7);
        assertThat(response.bookingStatus()).isEqualTo("PAID");
        assertThat(response.paymentStatus()).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("Return gọi lại (F5 / IPN đã chốt trước): ALREADY_PROCESSED, vẫn báo PAID")
    void returnIsIdempotent() {
        when(bookingClient.settlePayment(any())).thenReturn(result(SettlePaymentResult.ALREADY_PROCESSED));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("SUCCESS", "PAID"));

        VnpayReturnResponse response = service.verifyReturn(signedIpn("00", "00", "35000000"));

        assertThat(response.success()).isTrue();
        assertThat(response.bookingStatus()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("Return mã lỗi (24 huỷ): gửi success=false để ghi FAILED, đơn vẫn PENDING")
    void returnRecordsFailure() {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.FAILED_RECORDED, 7, "PENDING", "FAILED"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("FAILED", "PENDING"));

        VnpayReturnResponse response = service.verifyReturn(signedIpn("24", "02", "35000000"));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isFalse();
        assertThat(response.success()).isFalse();
        assertThat(response.bookingStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("Return sai số tiền: không chốt, success=false")
    void returnRejectsWrongAmount() {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.INVALID_AMOUNT, 7, "PENDING", "PENDING"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("PENDING", "PENDING"));

        VnpayReturnResponse response = service.verifyReturn(signedIpn("00", "00", "100"));

        assertThat(response.validSignature()).isTrue();
        assertThat(response.success()).isFalse();
        assertThat(response.message()).contains("Số tiền");
        assertThat(response.bookingStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("Return: booking-service lỗi khi chốt -> không ném, trả trạng thái đọc lại")
    void returnSurvivesSettleError() {
        when(bookingClient.settlePayment(any())).thenThrow(new RuntimeException("timeout"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(paymentView("PENDING", "PENDING"));

        VnpayReturnResponse response = service.verifyReturn(signedIpn("00", "00", "35000000"));

        assertThat(response.validSignature()).isTrue();
        assertThat(response.bookingStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("Return cho giao dịch không tồn tại -> 404")
    void returnUnknownTxn() {
        when(bookingClient.settlePayment(any())).thenThrow(new ResourceNotFoundException("x"));

        assertThatThrownBy(() -> service.verifyReturn(signedIpn("00", "00", "35000000")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Return sai chữ ký -> validSignature=false, không tra cứu gì")
    void returnRejectsBadSignature() {
        Map<String, String> params = signedIpn("00", "00", "35000000");
        params.put("vnp_ResponseCode", "24");

        VnpayReturnResponse response = service.verifyReturn(params);

        assertThat(response.validSignature()).isFalse();
        assertThat(response.success()).isFalse();
        verify(bookingClient, never()).findPayment(any(), any());
        verify(bookingClient, never()).settlePayment(any());
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, String> signedIpn(String responseCode, String transactionStatus, String amount) {
        Map<String, String> p = new HashMap<>();
        p.put("vnp_TmnCode", "TESTTMN1");
        p.put("vnp_Amount", amount);
        p.put("vnp_BankCode", "NCB");
        p.put("vnp_BankTranNo", "VNP14000001");
        p.put("vnp_CardType", "ATM");
        p.put("vnp_PayDate", "20261209100315");
        p.put("vnp_OrderInfo", "Thanh toan ve XeGo XG7K2M9P");
        p.put("vnp_TransactionNo", "14000001");
        p.put("vnp_ResponseCode", responseCode);
        p.put("vnp_TransactionStatus", transactionStatus);
        p.put("vnp_TxnRef", TXN);
        p.put("vnp_SecureHashType", "HmacSHA512");
        p.put("vnp_SecureHash", VnpaySigner.sign(p, SECRET));
        return p;
    }

    private static Map<String, String> parseQuery(String url) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            result.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.US_ASCII));
        }
        return result;
    }

    private static SettlePaymentResult result(String outcome) {
        return new SettlePaymentResult(outcome, 7, "PAID", "SUCCESS");
    }

    private static GatewayPaymentView paymentView(String paymentStatus, String bookingStatus) {
        return new GatewayPaymentView(1, 7, "XG7K2M9P", "VNPAY", TXN, new BigDecimal("350000"),
                paymentStatus, bookingStatus);
    }

    private static BookingPaymentView booking(int id, Integer userId, String status, boolean payable,
                                              LocalDateTime expiresAt) {
        return new BookingPaymentView(id, userId, new BigDecimal("350000"), "VND", status, expiresAt,
                payable, false, "XG7K2M9P");
    }

    private static AuthenticatedUser user(int id) {
        return new AuthenticatedUser(id, "user" + id + "@test.local", "User " + id, Role.USER);
    }
}
