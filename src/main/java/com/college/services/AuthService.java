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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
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
    /** Same rule as the client: a dot is never first, last or doubled, and the domain ends with a TLD. */
    private static final Pattern EMAIL_PATTERN = Pattern.compile("[a-z0-9_%+'-]+(\\.[a-z0-9_%+'-]+)*"
            + "@([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]");
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final int MAX_NAME_LENGTH = 120;
    private static final int MAX_DEPARTMENT_LENGTH = 100;
    private static final int TOKEN_BYTES = 32;
    private static final int BCRYPT_COST = 10; // 2^10 rounds; the minimum OWASP recommends
    private static final long MAX_SESSION_SECONDS = 7 * 24 * 60 * 60;
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthService.class);
    /** Format characters are invisible or change the text direction, so a name could look like another one. */
    private static final Pattern INVISIBLE_CHARACTERS = Pattern.compile("\\p{Cf}");

    private final UserRepository userRepository;
    private final TokenRepository tokenRepository;
    private final CaptchaVerifier captchaVerifier;
    private final LoginAttemptService loginAttemptService;
    private final IpRateLimiter ipRateLimiter;
    private final TransactionTemplate transactionTemplate;
    private final long sessionSeconds;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(BCRYPT_COST);
    private final SecureRandom secureRandom = new SecureRandom();
    private final String unknownUserHash = passwordEncoder.encode("no such user");

    public AuthService(UserRepository userRepository, TokenRepository tokenRepository,
                       CaptchaVerifier captchaVerifier, LoginAttemptService loginAttemptService,
                       IpRateLimiter ipRateLimiter, TransactionTemplate transactionTemplate,
                       @Value("${auth.cookie.max-age-seconds}") long sessionSeconds) {
        if (sessionSeconds < 1 || sessionSeconds > MAX_SESSION_SECONDS) {
            throw new IllegalArgumentException("AUTH_COOKIE_MAX_AGE_SECONDS must be between 1 second and 7 days");
        }
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.captchaVerifier = captchaVerifier;
        this.loginAttemptService = loginAttemptService;
        this.ipRateLimiter = ipRateLimiter;
        this.transactionTemplate = transactionTemplate;
        this.sessionSeconds = sessionSeconds;
    }

    public AuthSession register(RegisterRequest request, String clientIp) {
        String email = validEmail(request.email());
        String passwordError = PasswordPolicy.registrationError(request.password());
        if (passwordError != null) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, passwordError);
        }
        String fullName = validText(request.fullName(), MAX_NAME_LENGTH);
        if (fullName == null) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        String department = validText(request.department(), MAX_DEPARTMENT_LENGTH);
        if (!ipRateLimiter.allowRegistration(clientIp)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        }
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
        if (!PasswordPolicy.isAllowedForLogin(request.password())) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        if (!ipRateLimiter.allowLogin(clientIp) || loginAttemptService.isBlocked(email, clientIp)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        }
        requireCaptcha(request.captchaToken(), ACTION_LOGIN);
        if (!loginAttemptService.tryStartAttempt(email, clientIp)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        }

        UserCredentials credentials = userRepository.findCredentialsByEmail(email).orElse(null);
        // BCrypt runs for unknown emails too, so response time does not reveal which emails exist.
        String hash = credentials == null ? unknownUserHash : credentials.passwordHash();
        boolean passwordMatches = passwordEncoder.matches(bcryptInput(request.password()), hash);
        if (credentials == null || !passwordMatches) {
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

    /** The first run waits a minute, because scheduled jobs may start before the tables exist. */
    @Scheduled(initialDelay = 60_000, fixedRate = 3_600_000)
    public void deleteExpiredTokens() {
        try {
            tokenRepository.deleteExpired();
        } catch (DataAccessException e) {
            LOGGER.warn("Could not delete expired tokens ({})", e.getClass().getSimpleName());
        }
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

    /** Returns trimmed text, or null when empty. */
    private static String validText(String value, int maxLength) {
        String text = value == null ? "" : INVISIBLE_CHARACTERS.matcher(value).replaceAll("").strip();
        if (text.isEmpty()) {
            return null;
        }
        // PostgreSQL cannot store \0, and no control character or half of a Unicode pair belongs in a name.
        if (text.length() > maxLength || text.codePoints().anyMatch(character -> Character.isISOControl(character)
                || Character.getType(character) == Character.SURROGATE)) {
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
