package com.ridebooking.auth.security;

import com.ridebooking.auth.config.GoogleAuthProperties;
import java.time.Duration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Tải bộ khoá công khai (JWKS) của Google dạng JSON. Tách riêng để test thay bằng khoá giả. */
@Component
public class GoogleJwksProvider {

    private final RestClient restClient;
    private final GoogleAuthProperties properties;

    public GoogleJwksProvider(RestClient.Builder builder, GoogleAuthProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = builder.requestFactory(factory).build();
        this.properties = properties;
    }

    public String fetchJwksJson() {
        return restClient.get().uri(properties.getJwksUri()).retrieve().body(String.class);
    }
}
