package com.college.services;

import com.college.exceptions.ApiException;
import com.college.models.AuthSession;
import com.college.models.User;
import com.college.models.UserCredentials;
import com.college.repositories.TokenRepository;
import com.college.repositories.UserRepository;
import com.college.requests.LoginRequest;
import com.college.requests.RegisterRequest;
import com.college.utils.ErrorCodes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final String DATASET_REAL = "REAL";
    private static final String ACTION_REGISTER = "register";
    private static final String ACTION_LOGIN = "login";
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[a-z0-9._%+'-]+@[a-z0-9-]+(\\.[a-z0-9-]+)+");
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int MAX_NAME_LENGTH = 120;
    private static final int MAX_DEPARTMENT_LENGTH = 100;
    private static final int TOKEN_BYTES = 32;

    private final UserRepository userRepository;
    private final TokenRepository tokenRepository;
    private final CaptchaVerifier captchaVerifier;
    private final LoginAttemptService loginAttemptService;
    private final TransactionTemplate transactionTemplate;
    private final long sessionSeconds;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom secureRandom = new SecureRandom();
    private final String unknownUserHash = passwordEncoder.encode("no such user");

    public AuthService(UserRepository userRepository, TokenRepository tokenRepository,
                       CaptchaVerifier captchaVerifier, LoginAttemptService loginAttemptService,
                       TransactionTemplate transactionTemplate,
                       @Value("${auth.cookie.max-age-seconds}") long sessionSeconds) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.captchaVerifier = captchaVerifier;
        this.loginAttemptService = loginAttemptService;
        this.transactionTemplate = transactionTemplate;
        this.sessionSeconds = sessionSeconds;
    }

    public AuthSession register(RegisterRequest request) {
        String email = validEmail(request.email());
        requireValidPassword(request.password());
        String fullName = validText(request.fullName(), MAX_NAME_LENGTH);
        if (fullName == null) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        String department = validText(request.department(), MAX_DEPARTMENT_LENGTH);
        requireCaptcha(request.captchaToken(), ACTION_REGISTER);

        String passwordHash = passwordEncoder.encode(bcryptInput(request.password()));
        try {
            // Not @Transactional on the method: that would hold a DB connection during the
            // CAPTCHA call and BCrypt. Only the two inserts need to succeed or fail together.
            return transactionTemplate.execute(status -> openSession(
                    userRepository.create(email, passwordHash, fullName, department, DATASET_REAL)));
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCodes.ERROR_CODE_EMAIL_TAKEN);
        }
    }

    public AuthSession login(LoginRequest request, String clientIp) {
        String email = validEmail(request.email());
        requireValidPassword(request.password());
        if (loginAttemptService.isBlocked(email, clientIp)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        }
        requireCaptcha(request.captchaToken(), ACTION_LOGIN);

        UserCredentials credentials = userRepository.findCredentialsByEmail(email).orElse(null);
        // BCrypt runs for unknown emails too, so response time does not reveal which emails exist.
        String hash = credentials == null ? unknownUserHash : credentials.passwordHash();
        boolean passwordMatches = passwordEncoder.matches(bcryptInput(request.password()), hash);
        if (credentials == null || !passwordMatches) {
            loginAttemptService.recordFailure(email, clientIp);
            throw new ApiException(ErrorCodes.ERROR_CODE_INVALID_CREDENTIALS);
        }
        loginAttemptService.recordSuccess(email, clientIp);
        return openSession(credentials.user());
    }

    public void logout(String rawCookieToken) {
        if (rawCookieToken != null && !rawCookieToken.isBlank()) {
            tokenRepository.revoke(hashToken(rawCookieToken));
        }
    }

    /**
     * The only way to identify the acting user. Every protected endpoint must use it
     * instead of accepting a user ID from the client.
     */
    public User resolveAuthenticatedUser(String rawCookieToken) {
        if (rawCookieToken == null || rawCookieToken.isBlank()) {
            throw new ApiException(ErrorCodes.ERROR_CODE_INVALID_TOKEN);
        }
        return tokenRepository.findUserByValidToken(hashToken(rawCookieToken))
                .orElseThrow(() -> new ApiException(ErrorCodes.ERROR_CODE_INVALID_TOKEN));
    }

    private AuthSession openSession(User user) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokenRepository.create(hashToken(rawToken), user.id(), sessionSeconds);
        return new AuthSession(user, rawToken, sessionSeconds);
    }

    private void requireCaptcha(String captchaToken, String action) {
        if (!captchaVerifier.verify(captchaToken, action)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_CAPTCHA_FAILED);
        }
    }

    private static String validEmail(String value) {
        String email = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (email.length() > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        return email;
    }

    private static void requireValidPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.length() > MAX_PASSWORD_LENGTH) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
    }

    /** Returns trimmed text, or null when empty. */
    private static String validText(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        // PostgreSQL cannot store \0, and no control character belongs in a name.
        if (text.length() > maxLength || text.chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        return text;
    }

    /** BCrypt accepts at most 72 bytes; SHA-256 first lets every allowed password count in full. */
    private static String bcryptInput(String password) {
        return Base64.getEncoder().encodeToString(sha256(password));
    }

    private static String hashToken(String rawToken) {
        return HexFormat.of().formatHex(sha256(rawToken));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
