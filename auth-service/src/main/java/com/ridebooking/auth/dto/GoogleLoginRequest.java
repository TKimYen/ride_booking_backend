package com.ridebooking.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Body cho POST /api/auth/google")
public record GoogleLoginRequest(
        @NotBlank(message = "Thiếu thông tin đăng nhập Google")
        @Size(max = 4096, message = "Thông tin đăng nhập Google không hợp lệ")
        @Schema(description = "ID token (credential) Google Identity Services trả cho frontend",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String credential) {
}
