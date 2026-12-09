package com.ridebooking.auth.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Jwks;
import io.jsonwebtoken.security.RsaPublicJwk;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Sinh khoá RSA và ID token giả lập Google để test kiểm chữ ký thật, không gọi mạng. */
public final class GoogleTestTokens {

    public static final String CLIENT_ID = "test-client.apps.googleusercontent.com";

    private GoogleTestTokens() {
    }

    public static KeyPair newKeyPair() {
        return Jwts.SIG.RS256.keyPair().build();
    }

    /** JWKS dạng JSON như https://www.googleapis.com/oauth2/v3/certs trả về. */
    public static String jwksJson(Map<String, KeyPair> keysByKid) {
        StringBuilder sb = new StringBuilder("{\"keys\":[");
        boolean first = true;
        for (Map.Entry<String, KeyPair> e : keysByKid.entrySet()) {
            RsaPublicJwk jwk = Jwks.builder().key((RSAPublicKey) e.getValue().getPublic()).id(e.getKey()).build();
            Map<String, Object> m = new LinkedHashMap<>(jwk);
            m.put("alg", "RS256");
            m.put("use", "sig");
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('{');
            boolean firstField = true;
            for (Map.Entry<String, Object> f : m.entrySet()) {
                if (!firstField) {
                    sb.append(',');
                }
                firstField = false;
                sb.append('"').append(f.getKey()).append("\":\"").append(f.getValue()).append('"');
            }
            sb.append('}');
        }
        return sb.append("]}").toString();
    }

    public static Builder token(KeyPair keyPair, String kid) {
        return new Builder(keyPair, kid);
    }

    public static final class Builder {
        private final KeyPair keyPair;
        private final String kid;
        private String issuer = "https://accounts.google.com";
        private String audience = CLIENT_ID;
        private String email = "khach@gmail.com";
        private Boolean emailVerified = true;
        private String name = "Khách Google";
        private String hd;
        private Instant expiresAt = Instant.now().plusSeconds(3600);

        private Builder(KeyPair keyPair, String kid) {
            this.keyPair = keyPair;
            this.kid = kid;
        }

        public Builder issuer(String v) { issuer = v; return this; }
        public Builder audience(String v) { audience = v; return this; }
        public Builder email(String v) { email = v; return this; }
        public Builder emailVerified(Boolean v) { emailVerified = v; return this; }
        public Builder name(String v) { name = v; return this; }
        public Builder hostedDomain(String v) { hd = v; return this; }
        public Builder expiresAt(Instant v) { expiresAt = v; return this; }

        public String build() {
            var b = Jwts.builder()
                    .header().keyId(kid).and()
                    .issuer(issuer)
                    .audience().add(List.of(audience)).and()
                    .subject("1234567890")
                    .issuedAt(Date.from(expiresAt.minusSeconds(3600)))
                    .expiration(Date.from(expiresAt))
                    .claim("email", email)
                    .claim("email_verified", emailVerified)
                    .claim("name", name);
            if (hd != null) {
                b.claim("hd", hd);
            }
            return b.signWith(keyPair.getPrivate(), Jwts.SIG.RS256).compact();
        }
    }
}
