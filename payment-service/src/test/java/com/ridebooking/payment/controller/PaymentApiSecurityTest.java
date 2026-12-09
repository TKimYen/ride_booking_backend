package com.ridebooking.payment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Bảo mật ở tầng HTTP.
 *
 * <p>Điều quan trọng: webhook Stripe KHÔNG được đòi JWT (Stripe không có token),
 * nhưng cũng KHÔNG được để lọt nếu thiếu chữ ký. Ngược lại checkout-session phải
 * đòi JWT.
 */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "app.stripe.webhook-secret=whsec_test",
        "app.clients.booking-service.base-url=http://localhost:9",
        "vnpay.tmn-code=TESTTMN1",
        "vnpay.hash-secret=TESTSECRETKEY0123456789ABCDEFGHIJ"
})
@AutoConfigureMockMvc
@DisplayName("Bảo mật API payment-service")
class PaymentApiSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Tạo phiên thanh toán mà không có token -> 401")
    void checkoutSessionRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/payments/checkout-session")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":1}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Khách vãng lai gửi X-Guest-Token thì qua được tầng bảo mật (không 401)")
    void checkoutSessionAcceptsGuestTokenHeader() throws Exception {
        // booking-service ở cổng 9 không tồn tại nên request lỗi ở bước sau; điều cần
        // kiểm là Spring Security không chặn với 401 như khi thiếu cả JWT lẫn token.
        mockMvc.perform(post("/api/payments/checkout-session")
                        .header("X-Guest-Token", "some-guest-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":1}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(401));
    }

    @Test
    @DisplayName("Webhook không cần JWT nhưng thiếu chữ ký -> 400, không phải 401")
    void webhookIsPublicButNeedsSignature() throws Exception {
        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"evt_test\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Webhook với chữ ký sai -> 400")
    void webhookRejectsBadSignature() throws Exception {
        mockMvc.perform(post("/api/payments/webhook")
                        .header("Stripe-Signature", "t=1,v1=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"evt_test\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("IPN VNPay không cần JWT; sai chữ ký -> 200 RspCode 97")
    void vnpayIpnIsPublicButChecksSignature() throws Exception {
        mockMvc.perform(get("/api/payments/vnpay/ipn")
                        .param("vnp_TxnRef", "ABC_1")
                        .param("vnp_Amount", "100")
                        .param("vnp_SecureHash", "deadbeef"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("97"))
                .andExpect(jsonPath("$.Message").value("Invalid Checksum"));
    }

    @Test
    @DisplayName("Tạo thanh toán VNPay mà không có token -> 401")
    void vnpayCreateRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/payments/vnpay/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":1}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Tạo thanh toán VNPay: khách vãng lai có X-Guest-Token qua được tầng bảo mật")
    void vnpayCreateAcceptsGuestTokenHeader() throws Exception {
        mockMvc.perform(post("/api/payments/vnpay/create")
                        .header("X-Guest-Token", "some-guest-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":1}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(401));
    }
}
