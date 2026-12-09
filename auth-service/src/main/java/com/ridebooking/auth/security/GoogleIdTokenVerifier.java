package com.ridebooking.auth.security;

import com.ridebooking.auth.config.GoogleAuthProperties;
import com.ridebooking.auth.exception.BadCredentialsException;
import com.ridebooking.auth.exception.RemoteServiceException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.ProtectedHeader;
import io.jsonwebtoken.security.Jwk;
import io.jsonwebtoken.security.JwkSet;
import io.jsonwebtoken.security.Jwks;
import java.security.Key;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Kiểm ID token Google trả cho frontend (Google Identity Services).
 *
 * <p>Theo hướng dẫn của Google: chữ ký RS256 bằng khoá trong JWKS của Google, {@code iss}
 * là {@code accounts.google.com} hoặc {@code https://accounts.google.com}, {@code aud}
 * đúng Client ID của mình, {@code exp} chưa qua. Không cần thư viện Google: dùng jjwt
 * sẵn có để đọc JWKS và kiểm chữ ký.
 */
@Component
public class GoogleIdTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleIdTokenVerifier.class);
    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");
    /** kid lạ chỉ được kích hoạt tải lại JWKS tối đa một lần trong khoảng này, chống spam gọi ra Google. */
    private static final Duration MIN_REFRESH_INTERVAL = Duration.ofSeconds(30);

    private final GoogleAuthProperties properties;
    private final GoogleJwksProvider jwksProvider;
    private final Clock clock;

    private volatile Map<String, Key> keys = Map.of();
    private volatile Instant keysFetchedAt = Instant.EPOCH;
    private volatile Instant lastRefreshAttempt = Instant.EPOCH;

    @Autowired
    public GoogleIdTokenVerifier(GoogleAuthProperties properties, GoogleJwksProvider jwksProvider) {
        this(properties, jwksProvider, Clock.systemUTC());
    }

    GoogleIdTokenVerifier(GoogleAuthProperties properties, GoogleJwksProvider jwksProvider, Clock clock) {
        this.properties = properties;
        this.jwksProvider = jwksProvider;
        this.clock = clock;
    }

    /** Thông tin tài khoản Google lấy từ ID token đã kiểm. */
    public record GoogleIdentity(String subject, String email, boolean emailVerified, String name,
                                 String hostedDomain) {

        /**
         * Google là nơi có thẩm quyền về email này: địa chỉ @gmail.com, hoặc tài khoản
         * Google Workspace (có claim {@code hd}). Email bên thứ ba gắn vào tài khoản Google
         * thì Google chỉ xác minh lúc đăng ký, không đủ để liên kết vào tài khoản có sẵn.
         */
        public boolean emailAuthoritative() {
            String lower = email == null ? "" : email.toLowerCase();
            return lower.endsWith("@gmail.com") || (hostedDomain != null && !hostedDomain.isBlank());
        }
    }

    public GoogleIdentity verify(String idToken) {
        if (idToken == null || idToken.isBlank()) {
            throw new BadCredentialsException("Thiếu thông tin đăng nhập Google");
        }
        Claims claims;
        try {
            claims = Jwts.parser()
                    .keyLocator(new LocatorAdapter<Key>() {
                        @Override
                        protected Key locate(ProtectedHeader header) {
                            return keyFor(header.getKeyId());
                        }
                    })
                    .clock(() -> java.util.Date.from(clock.instant()))
                    .clockSkewSeconds(60)
                    .requireAudience(properties.getClientId())
                    .build()
                    .parseSignedClaims(idToken)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            log.warn("ID token Google không hợp lệ: {}", ex.getMessage());
            throw new BadCredentialsException("Đăng nhập Google không hợp lệ hoặc đã hết hạn, vui lòng thử lại");
        }
        if (!ISSUERS.contains(claims.getIssuer())) {
            throw new BadCredentialsException("Đăng nhập Google không hợp lệ (sai nơi cấp token)");
        }
        String email = claims.get("email", String.class);
        if (email == null || email.isBlank()) {
            throw new BadCredentialsException("Tài khoản Google không cung cấp email");
        }
        return new GoogleIdentity(
                claims.getSubject(),
                email,
                Boolean.TRUE.equals(claims.get("email_verified", Boolean.class)),
                claims.get("name", String.class),
                claims.get("hd", String.class));
    }

    /** Lấy khoá theo {@code kid}; khoá lạ thì tải lại JWKS một lần (Google vừa xoay khoá). */
    private Key keyFor(String kid) {
        if (kid == null) {
            throw new BadCredentialsException("ID token Google thiếu kid");
        }
        boolean expired = Duration.between(keysFetchedAt, clock.instant())
                .compareTo(Duration.ofMinutes(properties.getJwksCacheMinutes())) > 0;
        boolean unknownKid = !keys.containsKey(kid);
        boolean mayRefresh = Duration.between(lastRefreshAttempt, clock.instant()).compareTo(MIN_REFRESH_INTERVAL) >= 0;
        if ((expired || unknownKid) && mayRefresh) {
            refreshKeys();
        }
        Key key = keys.get(kid);
        if (key == null) {
            throw new BadCredentialsException("Không tìm thấy khoá Google cho token này");
        }
        return key;
    }

    private synchronized void refreshKeys() {
        lastRefreshAttempt = clock.instant();
        try {
            JwkSet set = Jwks.setParser().build().parse(jwksProvider.fetchJwksJson());
            keys = set.getKeys().stream()
                    .filter(jwk -> jwk.getId() != null)
                    .collect(Collectors.toUnmodifiableMap(Jwk::getId, jwk -> (Key) jwk.toKey(), (a, b) -> a));
            keysFetchedAt = clock.instant();
        } catch (RuntimeException ex) {
            if (keys.isEmpty()) {
                throw new RemoteServiceException("Không tải được khoá công khai của Google", ex);
            }
            log.warn("Không tải lại được JWKS Google, dùng khoá cũ: {}", ex.getMessage());
        }
    }
}
