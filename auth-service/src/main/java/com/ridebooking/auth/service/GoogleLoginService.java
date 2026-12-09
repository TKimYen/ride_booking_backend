package com.ridebooking.auth.service;

import com.ridebooking.auth.config.GoogleAuthProperties;
import com.ridebooking.auth.dto.AuthResponse;
import com.ridebooking.auth.entity.User;
import com.ridebooking.auth.enums.Role;
import com.ridebooking.auth.exception.BadCredentialsException;
import com.ridebooking.auth.exception.BadRequestException;
import com.ridebooking.auth.repository.UserRepository;
import com.ridebooking.auth.security.GoogleIdTokenVerifier;
import com.ridebooking.auth.security.GoogleIdTokenVerifier.GoogleIdentity;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Đăng nhập bằng Google: kiểm ID token, rồi đăng nhập tài khoản có cùng email (tự
 * liên kết) hoặc tạo tài khoản mới đã xác minh email.
 *
 * <p>Tài khoản tạo qua Google có mật khẩu ngẫu nhiên không ai biết; muốn đăng nhập bằng
 * mật khẩu thì dùng "Quên mật khẩu" để đặt.
 */
@Service
public class GoogleLoginService {

    private static final Logger log = LoggerFactory.getLogger(GoogleLoginService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GoogleAuthProperties properties;
    private final GoogleIdTokenVerifier verifier;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;

    public GoogleLoginService(GoogleAuthProperties properties, GoogleIdTokenVerifier verifier,
                              UserRepository userRepository, PasswordEncoder passwordEncoder,
                              AuthService authService) {
        this.properties = properties;
        this.verifier = verifier;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
    }

    public AuthResponse login(String credential, String userAgent, String ipAddress) {
        if (!properties.isEnabled()) {
            throw new BadRequestException("Đăng nhập Google chưa được bật (thiếu GOOGLE_CLIENT_ID)");
        }
        GoogleIdentity identity = verifier.verify(credential);
        if (!identity.emailVerified()) {
            throw new BadCredentialsException("Email của tài khoản Google chưa được xác minh");
        }
        String email = EmailNormalizer.normalize(identity.email());

        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (user != null) {
            link(user, identity);
        } else {
            user = create(email, identity);
        }
        log.info("Đăng nhập Google thành công: {}", user.getEmail());
        return authService.issueSession(user, userAgent, ipAddress);
    }

    /** Email trùng tài khoản có sẵn: tự liên kết, chỉ khi Google có thẩm quyền về email đó. */
    private void link(User user, GoogleIdentity identity) {
        if (!identity.emailAuthoritative()) {
            throw new BadCredentialsException(
                    "Email này đã có tài khoản. Vui lòng đăng nhập bằng mật khẩu");
        }
        if (!user.isEmailVerified()) {
            // Google vừa chứng minh người này sở hữu email: coi như đã xác minh.
            user.setEmailVerified(true);
            user.setEmailVerifiedAt(LocalDateTime.now());
        }
    }

    private User create(String email, GoogleIdentity identity) {
        User user = new User();
        user.setEmail(email);
        user.setFullName(displayName(identity, email));
        user.setPassword(passwordEncoder.encode(randomPassword()));
        user.setRole(Role.USER);
        user.setEmailVerified(true);
        user.setEmailVerifiedAt(LocalDateTime.now());
        try {
            User saved = userRepository.save(user);
            log.info("Tạo tài khoản mới qua Google: {}", saved.getEmail());
            return saved;
        } catch (DataIntegrityViolationException ex) {
            // Hai lần bấm cùng lúc: lần kia đã tạo xong, dùng lại tài khoản đó.
            return userRepository.findByEmailIgnoreCase(email).orElseThrow(() -> ex);
        }
    }

    private static String displayName(GoogleIdentity identity, String email) {
        if (identity.name() != null && !identity.name().isBlank()) {
            return identity.name().trim();
        }
        return email.substring(0, email.indexOf('@'));
    }

    private static String randomPassword() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
