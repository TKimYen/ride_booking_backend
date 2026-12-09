package com.ridebooking.payment.controller;

import com.ridebooking.payment.dto.VnpayCreateRequest;
import com.ridebooking.payment.dto.VnpayCreateResponse;
import com.ridebooking.payment.dto.VnpayReturnResponse;
import com.ridebooking.payment.security.AuthenticatedUser;
import com.ridebooking.payment.security.SecurityUtils;
import com.ridebooking.payment.service.VnpayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments/vnpay")
@Tag(name = "3. Thanh toán (VNPay)",
        description = "VNPay sandbox API 2.1.0: tạo URL thanh toán, IPN (VNPay gọi), kiểm tra trang return")
public class VnpayController {

    private static final Pattern IP = Pattern.compile("[0-9A-Fa-f:.]{3,45}");

    private final VnpayService vnpayService;

    public VnpayController(VnpayService vnpayService) {
        this.vnpayService = vnpayService;
    }

    @Operation(summary = "Tạo URL thanh toán VNPay",
            description = """
                    Tạo giao dịch PENDING (method VNPAY) và trả `paymentUrl` đã ký để frontend chuyển
                    hướng khách. Số tiền lấy từ đơn ở booking-service, KHÔNG lấy từ request.

                    Quyền giống Stripe: chủ đơn, ADMIN, hoặc khách vãng lai gửi `X-Guest-Token`.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Đã tạo, trả paymentUrl"),
            @ApiResponse(responseCode = "400", description = "Thiếu bookingId"),
            @ApiResponse(responseCode = "401", description = "Không có JWT và không có X-Guest-Token"),
            @ApiResponse(responseCode = "403", description = "Đơn của người khác / token khách sai"),
            @ApiResponse(responseCode = "404", description = "Không có đơn"),
            @ApiResponse(responseCode = "409", description = "Đơn đã thanh toán / đã hết hạn giữ ghế"),
            @ApiResponse(responseCode = "502", description = "Chưa cấu hình VNPay hoặc booking-service lỗi")})
    @PostMapping("/create")
    public ResponseEntity<VnpayCreateResponse> create(
            @RequestHeader(value = PaymentController.GUEST_TOKEN_HEADER, required = false) String guestToken,
            @Valid @RequestBody VnpayCreateRequest request,
            HttpServletRequest httpRequest) {
        AuthenticatedUser user = SecurityUtils.currentUser().orElse(null);
        if (user == null && (guestToken == null || guestToken.isBlank())) {
            throw new AccessDeniedException("Chưa xác thực");
        }
        VnpayCreateResponse response = vnpayService.createPayment(
                request.bookingId(), user, guestToken, clientIp(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(summary = "IPN: VNPay báo kết quả giao dịch (server-to-server)",
            description = """
                    Không cần JWT; xác thực bằng `vnp_SecureHash`. Luôn trả HTTP 200 với
                    `{"RspCode","Message"}`: 00 đã ghi nhận, 01 không có giao dịch, 02 đã xử lý,
                    04 sai số tiền, 97 sai chữ ký, 99 lỗi khác. Gọi lặp lại an toàn (idempotent).

                    URL khai với VNPay: `https://<tunnel>/api/payments/vnpay/ipn`. Sandbox hiện không
                    sửa được IPN URL nên đơn được chốt ở `/return`; endpoint này giữ cho môi trường thật.
                    """)
    @SecurityRequirements
    @GetMapping("/ipn")
    public ResponseEntity<Map<String, String>> ipn(@RequestParam Map<String, String> params) {
        return ResponseEntity.ok(vnpayService.handleIpn(params).toBody());
    }

    @Operation(summary = "Xác nhận kết quả VNPay ở trang return và chốt đơn",
            description = """
                    Frontend chuyển nguyên query `vnp_*` sang đây. Kiểm `vnp_SecureHash`, so số tiền
                    với giao dịch đã lưu, và nếu `vnp_ResponseCode` = `vnp_TransactionStatus` = 00 thì
                    chốt đơn thành PAID bằng cùng hàm idempotent với IPN (chỉ chốt khi giao dịch còn
                    PENDING, gọi lại / IPN tới sau không cập nhật lần hai). Trả trạng thái hiện tại.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Đã kiểm tra, xem validSignature/success"),
            @ApiResponse(responseCode = "404", description = "Không có giao dịch với vnp_TxnRef này"),
            @ApiResponse(responseCode = "502", description = "Chưa cấu hình VNPay")})
    @SecurityRequirements
    @GetMapping("/return")
    public ResponseEntity<VnpayReturnResponse> verifyReturn(@RequestParam Map<String, String> params) {
        return ResponseEntity.ok(vnpayService.verifyReturn(params));
    }

    /**
     * IP thật của khách cho {@code vnp_IpAddr}: Cloudflare Tunnel gửi {@code CF-Connecting-IP},
     * gateway nối {@code X-Forwarded-For}; không có thì dùng địa chỉ kết nối, cuối cùng 127.0.0.1.
     */
    static String clientIp(HttpServletRequest request) {
        String cf = request.getHeader("CF-Connecting-IP");
        if (cf != null && IP.matcher(cf.trim()).matches()) {
            return cf.trim();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (IP.matcher(first).matches()) {
                return first;
            }
        }
        String remote = request.getRemoteAddr();
        return remote != null && IP.matcher(remote).matches() ? remote : "127.0.0.1";
    }
}
