package com.ridebooking.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Đăng nhập bằng Google (Google Identity Services).
 *
 * <p>{@code clientId} phải trùng Client ID frontend dùng ({@code VITE_GOOGLE_CLIENT_ID}):
 * ID token chỉ được chấp nhận khi claim {@code aud} đúng giá trị này. Để trống thì
 * tính năng tắt, các luồng đăng nhập khác không ảnh hưởng.
 */
@ConfigurationProperties(prefix = "app.google")
public class GoogleAuthProperties {

    /** OAuth Client ID. Biến GOOGLE_CLIENT_ID. */
    private String clientId;

    /** Bộ khoá công khai của Google để kiểm chữ ký ID token. */
    private String jwksUri = "https://www.googleapis.com/oauth2/v3/certs";

    /** Giữ bộ khoá trong bộ nhớ bao lâu (phút). Google xoay khoá vài ngày một lần. */
    private long jwksCacheMinutes = 60;

    public boolean isEnabled() {
        return clientId != null && !clientId.isBlank();
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getJwksUri() {
        return jwksUri;
    }

    public void setJwksUri(String jwksUri) {
        this.jwksUri = jwksUri;
    }

    public long getJwksCacheMinutes() {
        return jwksCacheMinutes;
    }

    public void setJwksCacheMinutes(long jwksCacheMinutes) {
        this.jwksCacheMinutes = jwksCacheMinutes;
    }
}
