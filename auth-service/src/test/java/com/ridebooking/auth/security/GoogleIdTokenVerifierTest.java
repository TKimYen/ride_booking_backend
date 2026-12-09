package com.ridebooking.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ridebooking.auth.config.GoogleAuthProperties;
import com.ridebooking.auth.exception.BadCredentialsException;
import com.ridebooking.auth.security.GoogleIdTokenVerifier.GoogleIdentity;
import java.security.KeyPair;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Kiểm ID token Google: chữ ký thật bằng RSA, aud, iss, hạn, xoay khoá. */
class GoogleIdTokenVerifierTest {

    private KeyPair key1;
    private GoogleJwksProvider jwks;
    private GoogleIdTokenVerifier verifier;
    private Instant now = Instant.now();

    @BeforeEach
    void setUp() {
        key1 = GoogleTestTokens.newKeyPair();
        jwks = mock(GoogleJwksProvider.class);
        when(jwks.fetchJwksJson()).thenReturn(GoogleTestTokens.jwksJson(Map.of("k1", key1)));
        GoogleAuthProperties props = new GoogleAuthProperties();
        props.setClientId(GoogleTestTokens.CLIENT_ID);
        verifier = new GoogleIdTokenVerifier(props, jwks, new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        });
    }

    @Test
    @DisplayName("Token hợp lệ: đọc được email, trạng thái xác minh, tên")
    void acceptsValidToken() {
        GoogleIdentity id = verifier.verify(GoogleTestTokens.token(key1, "k1").build());

        assertThat(id.email()).isEqualTo("khach@gmail.com");
        assertThat(id.emailVerified()).isTrue();
        assertThat(id.name()).isEqualTo("Khách Google");
        assertThat(id.emailAuthoritative()).isTrue();
    }

    @Test
    @DisplayName("Chấp nhận cả iss không có https")
    void acceptsBareIssuer() {
        assertThat(verifier.verify(GoogleTestTokens.token(key1, "k1").issuer("accounts.google.com").build()).email())
                .isEqualTo("khach@gmail.com");
    }

    @Test
    @DisplayName("aud là Client ID của ứng dụng khác -> từ chối")
    void rejectsWrongAudience() {
        String token = GoogleTestTokens.token(key1, "k1").audience("other-app.apps.googleusercontent.com").build();
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("iss không phải Google -> từ chối")
    void rejectsWrongIssuer() {
        String token = GoogleTestTokens.token(key1, "k1").issuer("https://evil.example.com").build();
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("Token hết hạn -> từ chối")
    void rejectsExpired() {
        String token = GoogleTestTokens.token(key1, "k1").expiresAt(Instant.now().minusSeconds(600)).build();
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("Ký bằng khoá không phải của Google (cùng kid) -> từ chối")
    void rejectsForeignSignature() {
        String token = GoogleTestTokens.token(GoogleTestTokens.newKeyPair(), "k1").build();
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("Chuỗi rác / rỗng -> từ chối")
    void rejectsGarbage() {
        assertThatThrownBy(() -> verifier.verify("abc.def.ghi")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> verifier.verify(" ")).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("Google xoay khoá (kid mới): tải lại JWKS một lần rồi chấp nhận")
    void reloadsKeysOnUnknownKid() {
        verifier.verify(GoogleTestTokens.token(key1, "k1").build());
        KeyPair key2 = GoogleTestTokens.newKeyPair();
        when(jwks.fetchJwksJson()).thenReturn(GoogleTestTokens.jwksJson(Map.of("k1", key1, "k2", key2)));
        now = now.plusSeconds(31);

        assertThat(verifier.verify(GoogleTestTokens.token(key2, "k2").build()).email()).isEqualTo("khach@gmail.com");
        verify(jwks, times(2)).fetchJwksJson();
    }

    @Test
    @DisplayName("Email ngoài Gmail và không có hd: không có thẩm quyền để liên kết")
    void thirdPartyEmailNotAuthoritative() {
        GoogleIdentity other = verifier.verify(GoogleTestTokens.token(key1, "k1").email("a@yahoo.com").build());
        GoogleIdentity workspace = verifier.verify(GoogleTestTokens.token(key1, "k1")
                .email("a@truong.edu.vn").hostedDomain("truong.edu.vn").build());

        assertThat(other.emailAuthoritative()).isFalse();
        assertThat(workspace.emailAuthoritative()).isTrue();
    }

    @Test
    @DisplayName("Spam token có kid lạ: chỉ gọi Google một lần trong 30 giây")
    void throttlesRefreshOnUnknownKid() {
        verifier.verify(GoogleTestTokens.token(key1, "k1").build());
        KeyPair stranger = GoogleTestTokens.newKeyPair();
        for (int i = 0; i < 5; i++) {
            String token = GoogleTestTokens.token(stranger, "la-" + i).build();
            assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(BadCredentialsException.class);
        }
        verify(jwks, times(1)).fetchJwksJson();
    }
}
