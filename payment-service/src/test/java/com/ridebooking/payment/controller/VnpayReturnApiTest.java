package com.ridebooking.payment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ridebooking.payment.client.BookingClient;
import com.ridebooking.payment.client.GatewayPaymentView;
import com.ridebooking.payment.client.SettlePaymentCommand;
import com.ridebooking.payment.client.SettlePaymentResult;
import com.ridebooking.payment.exception.ResourceNotFoundException;
import com.ridebooking.payment.service.VnpaySigner;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * {@code GET /api/payments/vnpay/return} qua tầng HTTP: frontend chuyển nguyên query
 * VNPay trả về, không có JWT. booking-service được mock.
 */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "app.stripe.webhook-secret=whsec_test",
        "app.clients.booking-service.base-url=http://localhost:9",
        "vnpay.tmn-code=TESTTMN1",
        "vnpay.hash-secret=" + VnpayReturnApiTest.SECRET
})
@AutoConfigureMockMvc
@DisplayName("API return VNPay")
class VnpayReturnApiTest {

    static final String SECRET = "TESTSECRETKEY0123456789ABCDEFGHIJ";
    private static final String TXN = "XG7K2M9P_1765249200000";
    private static final String URL = "/api/payments/vnpay/return";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BookingClient bookingClient;

    @BeforeEach
    void resetMock() {
        reset(bookingClient);
    }

    @Test
    @DisplayName("Thành công: không cần JWT, chốt đơn với số tiền ÷ 100 và trả PAID ngay")
    void successSettlesAndReturnsPaid() throws Exception {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.CONFIRMED, 7, "PAID", "SUCCESS"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(view("SUCCESS", "PAID"));

        mockMvc.perform(withParams(signed("00", "00", "35000000")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validSignature").value(true))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.bookingId").value(7))
                .andExpect(jsonPath("$.bookingCode").value("XG7K2M9P"))
                .andExpect(jsonPath("$.bookingStatus").value("PAID"))
                .andExpect(jsonPath("$.paymentStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.message").value("Giao dịch thành công"));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().gateway()).isEqualTo("VNPAY");
        assertThat(cmd.getValue().transactionNo()).isEqualTo(TXN);
        assertThat(cmd.getValue().success()).isTrue();
        assertThat(cmd.getValue().amount()).isEqualByComparingTo("350000");
        assertThat(cmd.getValue().gatewayTransactionNo()).isEqualTo("14000001");
    }

    @Test
    @DisplayName("Gọi lại (F5 / IPN tới trước): booking-service báo ALREADY_PROCESSED, vẫn trả PAID")
    void repeatedCallIsIdempotent() throws Exception {
        when(bookingClient.settlePayment(any()))
                .thenReturn(new SettlePaymentResult(SettlePaymentResult.CONFIRMED, 7, "PAID", "SUCCESS"))
                .thenReturn(new SettlePaymentResult(SettlePaymentResult.ALREADY_PROCESSED, 7, "PAID", "SUCCESS"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(view("SUCCESS", "PAID"));
        Map<String, String> params = signed("00", "00", "35000000");

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(withParams(params))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.bookingStatus").value("PAID"));
        }
        verify(bookingClient, times(2)).settlePayment(any());
    }

    @Test
    @DisplayName("Khách huỷ (24/02): ghi FAILED, trả success=false để hiện thất bại")
    void failedCodeReturnsFailure() throws Exception {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.FAILED_RECORDED, 7, "PENDING", "FAILED"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(view("FAILED", "PENDING"));

        mockMvc.perform(withParams(signed("24", "02", "35000000")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validSignature").value(true))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.bookingStatus").value("PENDING"))
                .andExpect(jsonPath("$.message").value("Bạn đã huỷ giao dịch"));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isFalse();
    }

    @Test
    @DisplayName("ResponseCode 00 nhưng TransactionStatus khác 00: không coi là thành công")
    void requiresBothSuccessCodes() throws Exception {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.FAILED_RECORDED, 7, "PENDING", "FAILED"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(view("FAILED", "PENDING"));

        mockMvc.perform(withParams(signed("00", "01", "35000000")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false));

        ArgumentCaptor<SettlePaymentCommand> cmd = ArgumentCaptor.forClass(SettlePaymentCommand.class);
        verify(bookingClient).settlePayment(cmd.capture());
        assertThat(cmd.getValue().success()).isFalse();
    }

    @Test
    @DisplayName("Sai số tiền: không chốt, success=false")
    void wrongAmountIsRejected() throws Exception {
        when(bookingClient.settlePayment(any())).thenReturn(
                new SettlePaymentResult(SettlePaymentResult.INVALID_AMOUNT, 7, "PENDING", "PENDING"));
        when(bookingClient.findPayment("VNPAY", TXN)).thenReturn(view("PENDING", "PENDING"));

        mockMvc.perform(withParams(signed("00", "00", "100")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validSignature").value(true))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.bookingStatus").value("PENDING"));
    }

    @Test
    @DisplayName("Sửa query sau khi ký: validSignature=false, không đụng booking-service")
    void tamperedQueryIsRejected() throws Exception {
        Map<String, String> params = signed("24", "02", "35000000");
        params.put("vnp_ResponseCode", "00");
        params.put("vnp_TransactionStatus", "00");

        mockMvc.perform(withParams(params))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validSignature").value(false))
                .andExpect(jsonPath("$.success").value(false));

        verify(bookingClient, never()).settlePayment(any());
        verify(bookingClient, never()).findPayment(any(), any());
    }

    @Test
    @DisplayName("vnp_TxnRef không tồn tại -> 404")
    void unknownTxnRefIs404() throws Exception {
        when(bookingClient.settlePayment(any())).thenThrow(new ResourceNotFoundException("Không có giao dịch"));

        mockMvc.perform(withParams(signed("00", "00", "35000000")))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private static MockHttpServletRequestBuilder withParams(Map<String, String> params) {
        MockHttpServletRequestBuilder request = get(URL);
        params.forEach(request::param);
        return request;
    }

    private static Map<String, String> signed(String responseCode, String transactionStatus, String amount) {
        Map<String, String> p = new LinkedHashMap<>();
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

    private static GatewayPaymentView view(String paymentStatus, String bookingStatus) {
        return new GatewayPaymentView(1, 7, "XG7K2M9P", "VNPAY", TXN, new BigDecimal("350000"),
                paymentStatus, bookingStatus);
    }
}
