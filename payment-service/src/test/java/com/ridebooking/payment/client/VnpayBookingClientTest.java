package com.ridebooking.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.ridebooking.payment.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Các API nội bộ booking-service mà luồng VNPay dùng. */
class VnpayBookingClientTest {

    private MockRestServiceServer server;
    private BookingClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://booking-service.test")
                .defaultHeader("X-Internal-Key", "test-key");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new BookingClient(builder.build(), new ObjectMapper().registerModule(new JavaTimeModule()));
    }

    @Test
    @DisplayName("Đọc được bookingCode trong dữ liệu đơn (record có thêm constructor cũ)")
    void readsBookingCode() {
        server.expect(requestTo("http://booking-service.test/api/internal/bookings/5"))
                .andRespond(withSuccess("""
                        {"id":5,"bookingCode":"XG7K2M9P","userId":9,"totalPrice":500000,"currency":"VND",
                         "status":"PENDING","expiresAt":"2026-10-02T10:10:00","payable":true,"guestAccess":false}
                        """, MediaType.APPLICATION_JSON));

        BookingPaymentView view = client.getForPayment(5);

        assertThat(view.bookingCode()).isEqualTo("XG7K2M9P");
        assertThat(view.totalPrice()).isEqualByComparingTo("500000");
        server.verify();
    }

    @Test
    @DisplayName("Tạo giao dịch PENDING: POST đúng đường dẫn, kèm X-Internal-Key")
    void createsPendingPayment() {
        server.expect(requestTo("http://booking-service.test/api/internal/bookings/5/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Key", "test-key"))
                .andExpect(content().json("{\"gateway\":\"VNPAY\",\"transactionNo\":\"XG_1\"}"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"paymentId":3,"bookingId":5,"bookingCode":"XG","gateway":"VNPAY","transactionNo":"XG_1",
                         "amount":500000.00,"status":"PENDING","bookingStatus":"PENDING"}
                        """));

        GatewayPaymentView view = client.createPendingPayment(5, new PendingPaymentCommand("VNPAY", "XG_1"));

        assertThat(view.amount()).isEqualByComparingTo(new BigDecimal("500000"));
        assertThat(view.status()).isEqualTo("PENDING");
        server.verify();
    }

    @Test
    @DisplayName("Chốt giao dịch: đọc outcome")
    void settlesPayment() {
        server.expect(requestTo("http://booking-service.test/api/internal/bookings/payments/settle"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"outcome":"CONFIRMED","bookingId":5,"bookingStatus":"PAID","paymentStatus":"SUCCESS"}
                        """, MediaType.APPLICATION_JSON));

        SettlePaymentResult result = client.settlePayment(new SettlePaymentCommand(
                "VNPAY", "XG_1", true, new BigDecimal("500000"), "NCB", "00", "14000001", null));

        assertThat(result.outcome()).isEqualTo(SettlePaymentResult.CONFIRMED);
        server.verify();
    }

    @Test
    @DisplayName("Tra giao dịch không có -> ResourceNotFoundException (để IPN trả 01)")
    void findPaymentMapsNotFound() {
        server.expect(requestTo("http://booking-service.test/api/internal/bookings/payments/by-transaction"
                        + "?gateway=VNPAY&transactionNo=NOPE_1"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Không tìm thấy giao dịch NOPE_1\"}"));

        assertThatThrownBy(() -> client.findPayment("VNPAY", "NOPE_1"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("NOPE_1");
        server.verify();
    }
}
