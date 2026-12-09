package com.ridebooking.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ridebooking.auth.client.UserServiceClient;
import com.ridebooking.auth.entity.User;
import com.ridebooking.auth.enums.Role;
import com.ridebooking.auth.repository.RefreshTokenRepository;
import com.ridebooking.auth.repository.UserRepository;
import com.ridebooking.auth.security.GoogleJwksProvider;
import com.ridebooking.auth.security.GoogleTestTokens;
import java.security.KeyPair;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** POST /api/auth/google chạy thật trên H2: kiểm token, tạo tài khoản, tự liên kết theo email. */
@SpringBootTest(properties = "app.google.client-id=" + GoogleTestTokens.CLIENT_ID)
@AutoConfigureMockMvc
@DisplayName("Đăng nhập Google")
class GoogleLoginFlowTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockitoBean private GoogleJwksProvider jwksProvider;
    @MockitoBean private UserServiceClient userServiceClient;

    /** Dùng chung cho cả lớp: verifier là bean singleton, nhớ khoá theo kid giữa các test. */
    private static final KeyPair key = GoogleTestTokens.newKeyPair();

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        when(jwksProvider.fetchJwksJson()).thenReturn(GoogleTestTokens.jwksJson(Map.of("g1", key)));
    }

    @Test
    @DisplayName("Email chưa có tài khoản: tạo USER đã xác minh, trả cặp token")
    void createsVerifiedAccount() throws Exception {
        google(GoogleTestTokens.token(key, "g1").email("Moi.Khach@Gmail.com").name("Khách Mới").build())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value("moi.khach@gmail.com"))
                .andExpect(jsonPath("$.user.role").value("USER"));

        User user = userRepository.findByEmailIgnoreCase("moi.khach@gmail.com").orElseThrow();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getFullName()).isEqualTo("Khách Mới");
        assertThat(user.getPassword()).isNotBlank();
    }

    @Test
    @DisplayName("Email trùng tài khoản mật khẩu (chưa xác minh): tự liên kết, đánh dấu đã xác minh, giữ mật khẩu cũ")
    void linksExistingAccount() throws Exception {
        User existing = new User();
        existing.setEmail("cu@gmail.com");
        existing.setFullName("Người Cũ");
        existing.setPassword(passwordEncoder.encode("MatKhau@123"));
        existing.setRole(Role.USER);
        existing = userRepository.save(existing);

        google(GoogleTestTokens.token(key, "g1").email("cu@gmail.com").build())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(existing.getId()));

        User after = userRepository.findById(existing.getId()).orElseThrow();
        assertThat(after.isEmailVerified()).isTrue();
        assertThat(passwordEncoder.matches("MatKhau@123", after.getPassword())).isTrue();
        assertThat(userRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Email ngoài Gmail trùng tài khoản có sẵn: không tự liên kết -> 401")
    void refusesLinkForThirdPartyEmail() throws Exception {
        User existing = new User();
        existing.setEmail("a@yahoo.com");
        existing.setFullName("A");
        existing.setPassword(passwordEncoder.encode("MatKhau@123"));
        existing.setRole(Role.USER);
        userRepository.save(existing);

        google(GoogleTestTokens.token(key, "g1").email("a@yahoo.com").build())
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Google báo email chưa xác minh -> 401, không tạo tài khoản")
    void rejectsUnverifiedGoogleEmail() throws Exception {
        google(GoogleTestTokens.token(key, "g1").emailVerified(false).build())
                .andExpect(status().isUnauthorized());
        assertThat(userRepository.count()).isZero();
    }

    @Test
    @DisplayName("Token sai aud -> 401")
    void rejectsWrongAudience() throws Exception {
        google(GoogleTestTokens.token(key, "g1").audience("khac.apps.googleusercontent.com").build())
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Thiếu credential -> 400")
    void requiresCredential() throws Exception {
        mockMvc.perform(post("/api/auth/google").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions google(String credential) throws Exception {
        return mockMvc.perform(post("/api/auth/google")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"credential\":\"" + credential + "\"}"));
    }
}
